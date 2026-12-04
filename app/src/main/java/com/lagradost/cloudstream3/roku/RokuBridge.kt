package com.lagradost.cloudstream3.roku

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.lagradost.cloudstream3.*
import com.lagradost.cloudstream3.ui.APIRepository
import com.lagradost.cloudstream3.ui.WatchType
import com.lagradost.cloudstream3.ui.result.getId
import com.lagradost.cloudstream3.ui.result.VideoWatchState
import com.lagradost.cloudstream3.utils.DataStoreHelper
import com.lagradost.cloudstream3.utils.DrmExtractorLink
import com.lagradost.cloudstream3.utils.ExtractorLinkPlayList
import com.lagradost.cloudstream3.mvvm.Resource
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.net.*
import java.io.*
import java.security.SecureRandom
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.Semaphore
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread

internal data class RokuPeer(val ip: String, val name: String)
internal data class RokuState(val running: Boolean = false, val peers: List<RokuPeer> = emptyList(), val pin: String? = null, val connected: String? = null, val error: String? = null, val origin: String? = null)
internal object RokuSession {
    const val VERSION = "0.4"
    const val PROTOCOL = 4
    val state = MutableStateFlow(RokuState())
    val diagnostic = MutableStateFlow<String?>(null)
    fun providers(): List<MainAPI> = APIHolder.apis.withLock { APIHolder.apis.toList() }.distinctBy { it.name }.sortedBy { it.name }
}

/** Only explicitly selected, authorized providers are visible. Direct native playback;
 * no credential forwarding, DRM or access-control bypass. */
internal class RokuBridge(context: Context, private val allowed: Set<String>, private val onClosed: () -> Unit) : Closeable {
    private val account = DataStoreHelper.currentAccount
    private val cm = requireNotNull(context.getSystemService(ConnectivityManager::class.java))
    private val net = cm.allNetworks.firstOrNull { n ->
        val caps = cm.getNetworkCapabilities(n)
        (caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true || caps?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true) &&
            cm.getLinkProperties(n)?.linkAddresses.orEmpty().any { it.address is Inet4Address && it.address.isSiteLocalAddress }
    } ?: error("Conecte-se ao Wi-Fi.")
    private val local = cm.getLinkProperties(net)?.linkAddresses.orEmpty().first { it.address is Inet4Address && it.address.isSiteLocalAddress }
    private val server = ServerSocket(0, 8, local.address)
    private val udp = try { DatagramSocket(45874).apply { soTimeout = 1000 } } catch(e: Exception) { server.close(); throw e }
    private val sockets = ConcurrentHashMap.newKeySet<Socket>()
    private val slots = Semaphore(3)
    private val peers = linkedMapOf<String, Pair<String,Long>>()
    private val random = SecureRandom()
    @Volatile private var closed = false
    private var approved: String? = null
    private var connected: String? = null
    private var pin: String? = null
    private var token = ""
    private var expiry = 0L
    private var attempts = 0
    private data class Item(val provider: String,val url: String)
    private data class EpisodeRef(val parent: LoadResponse,val data: String,val id: Int,val episode: Int,val season: Int?)
    private val items = LinkedHashMap<String,Item>()
    private val episodes = LinkedHashMap<String,EpisodeRef>()
    private val shows = LinkedHashMap<String,LoadResponse>()
    private val apiLock = Any()

    init {
        server.soTimeout = 1000
        thread(isDaemon=true,name="cloudstream-roku-discovery") { discover() }
        thread(isDaemon=true,name="cloudstream-roku-http") {
            while(!closed) {
                val socket = try { server.accept() } catch(_:SocketTimeoutException) { continue } catch(_:IOException) { break }
                if(!sameLan(socket.inetAddress) || !slots.tryAcquire()) { socket.close(); continue }
                sockets.add(socket)
                thread(isDaemon=true,name="cloudstream-roku-request") {
                    try { socket.use { serve(it) } } catch(_:Exception) {} finally { sockets.remove(socket); slots.release() }
                }
            }
        }
        RokuSession.diagnostic.value = null
        emit()
    }
    private fun active() = !closed && DataStoreHelper.currentAccount == account &&
        cm.getLinkProperties(net)?.linkAddresses.orEmpty().contains(local)
    private fun sameLan(a: InetAddress): Boolean {
        if(!active() || a !is Inet4Address || !a.isSiteLocalAddress) return false
        val x=a.address; val y=local.address.address
        return (0 until local.prefixLength).all { i -> val m=1 shl (7-i%8); (x[i/8].toInt() and m)==(y[i/8].toInt() and m) }
    }
    @Synchronized private fun emit() {
        val now=System.currentTimeMillis()
        peers.entries.removeAll { now-it.value.second>45000 && it.key!=connected && it.key!=approved }
        if(now>expiry) { pin=null; approved=null }
        RokuSession.state.value=RokuState(!closed,peers.map { RokuPeer(it.key,it.value.first) },pin,connected,origin="http://"+local.address.hostAddress+":"+server.localPort)
    }
    @Synchronized fun approve(ip:String) {
        if(!active() || ip !in peers) return
        RokuSession.diagnostic.value=null
        connected=null; token=""; approved=ip; pin=(100000+random.nextInt(900000)).toString()
        expiry=System.currentTimeMillis()+120000; attempts=0
        sockets.forEach { runCatching { it.close() } }
        emit()
    }
    private fun discover() {
        while(!closed) {
            try {
                val p=DatagramPacket(ByteArray(1024),1024); udp.receive(p)
                if(!sameLan(p.address)) continue
                val data=JSONObject(String(p.data,0,p.length,Charsets.UTF_8))
                if(data.optString("type")!="cloudstream-roku-v1") continue
                val ip=p.address.hostAddress ?: continue
                synchronized(this) {
                    if(peers.size>=20 && ip !in peers) return@synchronized
                    peers[ip]=data.optString("name","Roku TV").take(80) to System.currentTimeMillis()
                    emit()
                }
                val bytes=JSONObject().put("type","cloudstream-android-v1").put("protocol",RokuSession.PROTOCOL).put("version",RokuSession.VERSION).put("origin","http://"+local.address.hostAddress+":"+server.localPort).toString().toByteArray()
                udp.send(DatagramPacket(bytes,bytes.size,p.address,p.port))
            } catch(_:SocketTimeoutException) { if(!active()) { close(); return }; emit() }
            catch(_:Exception) { if(closed) return }
        }
    }
    @Synchronized private fun pair(ip:String,code:String):String? {
        if(!active() || approved!=ip || pin==null || System.currentTimeMillis()>expiry || attempts>=5) return null
        attempts++
        if(code!=pin) { if(attempts>=5) { pin=null; approved=null; emit() }; return null }
        connected=ip; pin=null; approved=null; token=UUID.randomUUID().toString().replace("-",""); emit(); return token
    }
    @Synchronized private fun authorized(ip:String,key:String)=active() && ip==connected && token.isNotEmpty() && MessageDigest.isEqual(token.toByteArray(),key.toByteArray())
    private fun api(name:String): MainAPI = APIHolder.getApiFromNameNull(name)?.takeIf { name in allowed } ?: error("Fonte indisponível")
    private fun <T> remember(map:LinkedHashMap<String,T>,value:T):String {
        while(map.size>=2500) map.remove(map.keys.first())
        return UUID.randomUUID().toString().replace("-","").also { map[it]=value }
    }
    private fun secureUrl(url:String?):String {
        val u=runCatching { URI(url.orEmpty()) }.getOrNull() ?: return ""
        val host=u.host ?: return ""
        if(u.scheme!="https" || u.userInfo!=null || host.equals("localhost",true) || !host.contains('.') || host.endsWith(".local",true)) return ""
        // Reject literal private addresses; direct URLs are not fetched by this bridge.
        if(host.matches(Regex("[0-9.]+")) || host.contains(':')) return ""
        return u.toString().takeIf { it.length<=4096 }.orEmpty()
    }
    private fun card(r:SearchResponse):JSONObject = JSONObject()
        .put("id",remember(items,Item(r.apiName,r.url))).put("title",r.name.take(200))
        .put("poster",if(r.posterHeaders.isNullOrEmpty()) secureUrl(r.posterUrl) else "")
        .put("type",r.type?.name.orEmpty()).put("provider",r.apiName)
    private fun cards(rows:List<SearchResponse>)=JSONArray().apply { rows.filter { it.apiName in allowed }.take(120).forEach { put(card(it)) } }
    private fun ok()=JSONObject().put("ok",true)
    private fun fail(message:String)=JSONObject().put("ok",false).put("error",message)
    private fun detail(r:LoadResponse):JSONObject {
        val key=remember(shows,r)
        val parent=r.getId()
        val list=JSONArray()
        val seen=HashSet<Int>()
        fun add(data:String,id:Int,number:Int,season:Int?,name:String,dub:String) {
            if(list.length()>=1200 || !seen.add(id)) return
            val pos=DataStoreHelper.getViewPos(id)
            list.put(JSONObject().put("id",remember(episodes,EpisodeRef(r,data,id,number,season)))
                .put("title",name.take(200)).put("season",season?:1).put("number",number).put("dub",dub)
                .put("position",(pos?.position?:0)/1000).put("watched",DataStoreHelper.getVideoWatchState(id)==VideoWatchState.Watched))
        }
        when(r) {
            is AnimeLoadResponse -> r.episodes.forEach { (dub,rows) -> rows.forEachIndexed { i,e ->
                val n=e.episode?:i+1
                add(e.data,parent+n+dub.id*1000000+(e.season?:0)*10000,n,e.season,e.name?:"Episódio "+n,dub.name)
            } }
            is TvSeriesLoadResponse -> r.episodes.sortedBy { (it.season?:0)*10000+(it.episode?:0) }.forEachIndexed { i,e ->
                val n=e.episode?:i+1
                add(e.data,parent+(e.season?:0)*100000+n+1,n,e.season,e.name?:"Episódio "+n,"")
            }
            is MovieLoadResponse -> add(r.dataUrl,parent,0,null,r.name,"")
            is LiveStreamLoadResponse -> add(r.dataUrl,parent,0,null,r.name,"")
        }
        return ok().put("id",key).put("title",r.name.take(200)).put("plot",r.plot.orEmpty().take(2500))
            .put("poster",if(r.posterHeaders.isNullOrEmpty()) secureUrl(r.posterUrl) else "")
            .put("year",r.year?:0).put("tags",r.tags.orEmpty().joinToString(", ").take(300))
            .put("favorite",DataStoreHelper.getResultWatchState(parent)!=WatchType.NONE).put("episodes",list)
    }
    private suspend fun operation(op:String,b:JSONObject):JSONObject {
        if(!active()) return fail("Sessão encerrada.")
        when(op) {
            "version" -> return ok().put("protocol",RokuSession.PROTOCOL).put("version",RokuSession.VERSION)
            "providers" -> return ok().put("items",JSONArray().apply { RokuSession.providers().filter { it.name in allowed }.forEach {
                put(JSONObject().put("title",it.name).put("id",it.name).put("lang",it.lang).put("home",it.hasMainPage))
            } })
            "home" -> {
                val a=api(b.getString("provider"))
                // Enumerate categories without fetching any remote page.
                val groups=JSONArray()
                a.mainPage.forEachIndexed { index, entry ->
                    groups.put(JSONObject().put("title",entry.name).put("index",index))
                }
                return ok().put("groups",groups)
            }
            "category" -> {
                val a=api(b.getString("provider"))
                val index=b.optInt("index",-1)
                if(index !in a.mainPage.indices) return fail("Categoria indisponível.")
                val repository=APIRepository(a)
                val page=b.optInt("page",1).coerceIn(1,50)
                if(page>1) repository.waitForHomeDelay()
                val result=repository.getMainPage(page,index)
                val data=(result as? Resource.Success)?.value?.filterNotNull() ?: return fail("Categoria indisponível.")
                val groups=JSONArray()
                data.flatMap { it.items }.take(16).forEach { group ->
                    groups.put(JSONObject().put("title",group.name).put("items",cards(group.list)))
                }
                return ok().put("groups",groups).put("next",data.any { it.hasNext })
            }
            "search" -> {
                val q=b.optString("query").trim().take(150)
                if(q.isBlank()) return fail("Digite uma pesquisa.")
                val result=APIRepository(api(b.getString("provider"))).search(q,b.optInt("page",1).coerceIn(1,50))
                val data=(result as? Resource.Success)?.value ?: return fail("Pesquisa indisponível.")
                return ok().put("items",cards(data.items)).put("next",data.hasNext)
            }
            "favorites" -> return ok().put("items",cards(DataStoreHelper.getAllBookmarkedData()))
            "detail" -> {
                val item=items[b.optString("id")] ?: return fail("Abra novamente o catálogo.")
                val result=APIRepository(api(item.provider)).load(item.url)
                val data=(result as? Resource.Success)?.value ?: return fail("Não foi possível abrir.")
                return detail(data)
            }
            "favorite" -> {
                val r=shows[b.optString("id")] ?: return fail("Abra novamente os detalhes.")
                val id=r.getId()
                if(b.getBoolean("value")) {
                    val old=DataStoreHelper.getBookmarkedData(id)
                    val now=System.currentTimeMillis()
                    if(DataStoreHelper.getResultWatchState(id)==WatchType.NONE) DataStoreHelper.setResultWatchState(id,WatchType.PLANTOWATCH.internalId)
                    DataStoreHelper.setBookmarkedData(id,DataStoreHelper.BookmarkedData(old?.bookmarkedTime?:now,id,now,r.name,r.url,r.apiName,r.type,r.posterUrl,r.year,r.syncData,posterHeaders=r.posterHeaders,plot=r.plot,tags=r.tags,score=r.score))
                } else DataStoreHelper.setResultWatchState(id,WatchType.NONE.internalId)
                android.os.Handler(android.os.Looper.getMainLooper()).post { MainActivity.bookmarksUpdatedEvent(true); MainActivity.reloadLibraryEvent(true) }
                return ok()
            }
            "links" -> {
                val ep=episodes[b.optString("id")] ?: return fail("Abra novamente os episódios.")
                val links=java.util.Collections.synchronizedList(mutableListOf<JSONObject>())
                val subs=java.util.Collections.synchronizedList(mutableListOf<JSONObject>())
                val counts=java.util.concurrent.ConcurrentHashMap<String,java.util.concurrent.atomic.AtomicInteger>()
                fun count(key:String) { counts.computeIfAbsent(key) { java.util.concurrent.atomic.AtomicInteger() }.incrementAndGet() }
                // Honor the extension's existing casting support; do not retry as a non-casting client.
                RokuSession.diagnostic.value="Extraindo fontes autorizadas…"
                val extractionOk=APIRepository(api(ep.parent.apiName)).loadLinks(ep.data,true,{ sub ->
                    val url=RokuMediaCompatibility.url(sub.url)
                    val path=runCatching { URI(url).path.orEmpty() }.getOrDefault("")
                    if(url.isNotEmpty() && sub.headers.isNullOrEmpty() && (path.endsWith(".srt",true)||path.endsWith(".vtt",true)))
                        subs.add(JSONObject().put("url",url).put("name",sub.lang.take(80)).put("language",sub.langTag ?: "und"))
                },{ link ->
                    count("received")
                    val url=RokuMediaCompatibility.url(link.url,allowHttp=true)
                    val format=RokuMediaCompatibility.format(url,link.type.name)
                    val headers=RokuMediaCompatibility.headers(link.getAllHeaders(),url)
                    when {
                        link is DrmExtractorLink || !link.extractorData.isNullOrBlank() -> count("protection")
                        link is ExtractorLinkPlayList || link.audioTracks.isNotEmpty() -> count("tracks")
                        url.isBlank() -> count("address")
                        format==null -> count("format")
                        headers==null -> count("headers")
                        else -> links.add(JSONObject().put("title",link.name.take(160)).put("quality",link.quality)
                            .put("format",format).put("url",url).put("headers",JSONArray(headers)))
                    }
                })
                val supported=synchronized(links) { links.distinctBy { it.optString("url")+"|"+it.optString("headers") }.sortedByDescending { it.optInt("quality") }.take(50) }
                val diagnostic=JSONObject().apply { counts.forEach { (key,value) -> put(key,value.get()) }; put("compatible",supported.size); put("extractionOk",extractionOk); put("version",RokuSession.VERSION) }
                RokuSession.diagnostic.value="Recebidas: "+(counts["received"]?.get()?:0)+" | Aceitas: "+supported.size+" | Formato: "+(counts["format"]?.get()?:0)+" | Endereço: "+(counts["address"]?.get()?:0)+" | Cabeçalhos: "+(counts["headers"]?.get()?:0)+" | Proteção/verificação: "+(counts["protection"]?.get()?:0)+" | Faixas separadas: "+(counts["tracks"]?.get()?:0)
                if(supported.isEmpty()) {
                    val total=counts["received"]?.get()?:0
                    val message=if(total==0) (if(extractionOk) "A extensão não retornou vídeos para reprodução externa." else "A extração de vídeos falhou ou não oferece reprodução externa.")+" Confira no Android."
                        else "Nenhuma das $total fontes é compatível. Formatos: "+(counts["format"]?.get()?:0)+
                            " • endereços: "+(counts["address"]?.get()?:0)+" • cabeçalhos não suportados: "+(counts["headers"]?.get()?:0)+
                            " • proteção/verificação: "+(counts["protection"]?.get()?:0)+" • faixas separadas: "+(counts["tracks"]?.get()?:0)+"."
                    return fail("[Android "+RokuSession.VERSION+"] "+message).put("diagnostic",diagnostic)
                }
                val pos=DataStoreHelper.getViewPos(ep.id)
                return ok().put("items",JSONArray(supported)).put("subs",JSONArray(synchronized(subs){subs.distinctBy { it.optString("url") }.take(20)})).put("position",(pos?.position?:0)/1000).put("diagnostic",diagnostic)
            }
            "progress" -> {
                val ep=episodes[b.optString("id")] ?: return fail("Episódio indisponível.")
                val position=b.optLong("position",-1); val duration=b.optLong("duration",0)
                if(position<0 || duration<0 || duration>86400 || position>86400) return fail("Posição inválida.")
                val done=b.optBoolean("completed")
                if(duration>0) DataStoreHelper.setViewPos(ep.id,(if(done) duration else position.coerceAtMost(duration))*1000,duration*1000)
                if(done) { DataStoreHelper.setVideoWatchState(ep.id,VideoWatchState.Watched); DataStoreHelper.removeLastWatched(ep.parent.getId()) }
                else {
                    DataStoreHelper.setVideoWatchState(ep.id,VideoWatchState.None)
                    DataStoreHelper.setLastWatched(ep.parent.getId(),ep.id,ep.episode,ep.season)
                }
                android.os.Handler(android.os.Looper.getMainLooper()).post { MainActivity.reloadLibraryEvent(true) }
                return ok()
            }
            else -> return fail("Operação desconhecida.")
        }
    }
    private fun line(input:InputStream):String? {
        val bytes=ByteArrayOutputStream()
        while(bytes.size()<8192) { val c=input.read(); if(c<0)return null; if(c==10)return bytes.toString("UTF-8").trimEnd('\r'); bytes.write(c) }
        return null
    }
    private fun serve(socket:Socket) {
        socket.soTimeout=10000
        val input=BufferedInputStream(socket.getInputStream())
        val req=line(input)?.split(' ')?:return
        if(req.size!=3 || req[0]!="POST")return
        var length=0;var end=false
        repeat(48) {
            if(!end) { val h=line(input)?:return; if(h.isEmpty())end=true else when(h.substringBefore(':').lowercase()) {
                "content-length" -> length=h.substringAfter(':').trim().toIntOrNull()?:return
                "transfer-encoding" -> return
            } }
        }
        if(!end || length !in 2..8192)return
        val body=ByteArray(length);DataInputStream(input).readFully(body)
        val b=JSONObject(String(body,Charsets.UTF_8));val ip=socket.inetAddress.hostAddress?:return
        val parts=req[1].split('/')
        val result=if(req[1]=="/hello") {
            synchronized(this) {
                if(peers.size<20 || ip in peers) peers[ip]=b.optString("name","Roku TV").take(80) to System.currentTimeMillis()
                emit()
            }
            ok().put("protocol",RokuSession.PROTOCOL).put("version",RokuSession.VERSION)
        } else if(req[1]=="/pair") {
            if(b.optInt("protocol")!=RokuSession.PROTOCOL) fail("Atualize o ZIP Roku para "+RokuSession.VERSION+".")
            else { val key=pair(ip,b.optString("code"));if(key==null)fail("Código inválido ou expirado.") else ok().put("token",key).put("protocol",RokuSession.PROTOCOL).put("version",RokuSession.VERSION) }
        } else if(parts.size==3 && authorized(ip,parts[1])) {
            try { synchronized(apiLock) { if(!authorized(ip,parts[1])) fail("Sessão encerrada.") else runBlocking { withTimeout(90000) { operation(parts[2],b) } } } }
            catch(_:Exception){fail("Não foi possível concluir a operação.")}
        } else fail("Sessão encerrada.")
        val data=result.toString().toByteArray(Charsets.UTF_8)
        socket.getOutputStream().apply { write(("HTTP/1.1 200 OK\r\nContent-Type: application/json; charset=utf-8\r\nContent-Length: "+data.size+"\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n").toByteArray());write(data);flush() }
    }
    override fun close() {
        if(closed)return
        closed=true;runCatching{server.close()};runCatching{udp.close()};sockets.forEach{runCatching{it.close()}}
        RokuSession.state.value=RokuState()
        onClosed()
    }
}
