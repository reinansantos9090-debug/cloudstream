package com.lagradost.cloudstream3.roku

import android.app.*
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.net.wifi.WifiManager
import com.lagradost.cloudstream3.R
import kotlin.concurrent.thread

class RokuService: Service() {
    @Volatile private var bridge:RokuBridge?=null
    @Volatile private var destroyed=false
    private var starting=false
    private var multicast:WifiManager.MulticastLock?=null
    override fun onBind(intent:Intent?):IBinder?=null
    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int {
        when(intent?.action) {
            "stop" -> { stopSelf();return START_NOT_STICKY }
            "approve" -> { bridge?.approve(intent.getStringExtra("ip").orEmpty());return START_NOT_STICKY }
        }
        if(starting || bridge!=null)return START_NOT_STICKY
        val allowed=intent?.getStringArrayListExtra("providers")?.toSet().orEmpty()
        if(allowed.isEmpty()){stopSelf();return START_NOT_STICKY}
        starting=true
        val manager=requireNotNull(getSystemService(NotificationManager::class.java))
        if(Build.VERSION.SDK_INT>=26)manager.createNotificationChannel(NotificationChannel("roku_bridge","CloudStream Roku",NotificationManager.IMPORTANCE_LOW))
        val stop=PendingIntent.getService(this,0,Intent(this,RokuService::class.java).setAction("stop"),PendingIntent.FLAG_IMMUTABLE)
        val builder=if(Build.VERSION.SDK_INT>=26)Notification.Builder(this,"roku_bridge") else Notification.Builder(this)
        val notification=builder.setSmallIcon(R.drawable.play_arrow_24px).setContentTitle("CloudStream Roku").setContentText("Conexão local ativa").setOngoing(true).addAction(0,"Parar",stop).build()
        try {
            if(Build.VERSION.SDK_INT>=34)startForeground(4784,notification,ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE) else startForeground(4784,notification)
            multicast=applicationContext.getSystemService(WifiManager::class.java)?.createMulticastLock("CloudStreamRoku")?.apply { setReferenceCounted(false);acquire() }
            thread(isDaemon=true,name="cloudstream-roku-start"){
                try {
                    val created=RokuBridge(applicationContext,allowed) { if(!destroyed) stopSelf() }
                    synchronized(this){if(destroyed)created.close() else bridge=created}
                }catch(_:Exception){if(!destroyed){RokuSession.state.value=RokuState(error="Não foi possível iniciar o servidor local.");stopSelf()}}
            }
        }catch(_:Exception){RokuSession.state.value=RokuState(error="Não foi possível iniciar.");stopSelf()}
        return START_NOT_STICKY
    }
    override fun onDestroy(){
        synchronized(this){destroyed=true;bridge?.close();bridge=null}
        multicast?.let{if(it.isHeld)it.release()};multicast=null
        if(RokuSession.state.value.running)RokuSession.state.value=RokuState()
        super.onDestroy()
    }
}
