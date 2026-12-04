sub init()
    m.menu=m.top.FindNode("menu")
    m.grid=m.top.FindNode("grid")
    m.poster=m.top.FindNode("poster")
    m.description=m.top.FindNode("description")
    m.heading=m.top.FindNode("heading")
    m.status=m.top.FindNode("status")
    m.video=m.top.FindNode("video")
    m.menu.ObserveField("itemSelected","onSelect")
    m.grid.ObserveField("itemSelected","onGridSelect")
    m.video.ObserveField("position","onPosition")
    m.video.ObserveField("state","onVideoState")
    m.video.notificationInterval=20
    m.origin=""
    m.token=""
    m.provider=""
    m.page="connect"
    m.busy=false
    m.actions=[]
    m.cards=[]
    m.detail=invalid
    m.episode=invalid
    m.sources=[]
    m.subs=[]
    m.syncJob=invalid
    m.pending=invalid
    m.lastPosition=-1
    m.testMode=false
    m.query=""
    m.resultPage=1
    m.searchNext=false
    m.backPage="provider"
    showConnect()
end sub

sub render(title as String, actions as Object, cards as Object)
    m.heading.text=title
    m.actions=actions
    m.cards=cards
    m.poster.uri=""
    m.description.text=""
    root=CreateObject("roSGNode","ContentNode")
    for each item in actions
        node=root.CreateChild("ContentNode")
        node.title=item.title
    end for
    m.menu.content=root
    m.menu.visible=true
    gridRoot=CreateObject("roSGNode","ContentNode")
    for each item in cards
        node=gridRoot.CreateChild("ContentNode")
        node.title=item.title
        if item.poster<>invalid then node.HDPosterUrl=item.poster
    end for
    m.grid.content=gridRoot
    m.grid.visible=cards.Count()>0
    m.poster.visible=not m.grid.visible
    m.description.visible=not m.grid.visible
    m.menu.SetFocus(true)
end sub

sub showConnect()
    m.page="connect"
    m.status.text="Ative CloudStream Roku nas configurações do Android. Os dispositivos devem estar no mesmo Wi-Fi."
    render("Conectar celular",[{title:"Procurar celular",op:"discover"},{title:"Conectar por endereço",op:"manual"},{title:"Testar player (MP4)",op:"testMp4"},{title:"Testar player (HLS)",op:"testHls"}],[])
end sub

sub startJob(op as String, body as Object)
    if m.busy then return
    m.busy=true
    m.status.text="Carregando..."
    m.job=CreateObject("roSGNode","BridgeTask")
    m.job.operation=op
    if op="discover" or op="pair" or op="hello"
        m.job.input=body
    else
        m.job.input={origin:m.origin,token:m.token,body:body}
    end if
    m.job.ObserveField("result","onJob")
    m.job.control="RUN"
end sub

sub showProviders()
    startJob("providers",{})
end sub

sub showProvider()
    m.page="provider"
    m.status.text="Escolha uma opção ou navegue pelo catálogo."
    render(m.provider,[{title:"Catálogo",op:"home"},{title:"Pesquisar",op:"search"},{title:"Minha lista",op:"favorites"},{title:"Trocar extensão",op:"providers"},{title:"Desconectar",op:"disconnect"},{title:"Testar player (MP4)",op:"testMp4"},{title:"Testar player (HLS)",op:"testHls"}],[])
end sub

sub showCards(title as String, cards as Object, extra as Object)
    buttons=[{title:"Voltar",op:"providerMenu"}]
    buttons.Append(extra)
    for each item in cards
        buttons.Push({title:item.title,op:"detail",id:item.id})
    end for
    render(title,buttons,cards)
end sub

sub showDetail()
    d=m.detail
    if d=invalid then return
    m.page="detail"
    fav="Adicionar à Minha lista"
    if d.favorite then fav="Remover da Minha lista"
    actions=[{title:"Voltar",op:"backCatalog"},{title:fav,op:"favorite"}]
    for each ep in d.episodes
        label=ep.title
        if ep.number>0 then label="T"+ep.season.ToStr()+" • E"+ep.number.ToStr()+" • "+label
        if ep.dub<>"" then label=label+" • "+ep.dub
        if ep.watched then label="✓ "+label
        if ep.position>0 and not ep.watched then label=label+" ▶"
        actions.Push({title:label,op:"links",episode:ep})
    end for
    render(d.title,actions,[])
    m.poster.uri=d.poster
    m.description.text=d.plot
    m.status.text=d.tags
end sub

sub onJob(event as Object)
    r=event.GetData()
    op=m.job.operation
    m.job.UnobserveField("result")
    m.busy=false
    if r.ok<>true
        m.status.text=r.error
        return
    end if
    m.status.text=""
    if op="discover"
        m.page="devices"
        buttons=[]
        for each device in r.items
            buttons.Push({title:device.title+" • "+device.origin,op:"pairDevice",origin:device.origin})
        end for
        buttons.Push({title:"Procurar novamente",op:"discover"})
        buttons.Push({title:"Conectar por endereço",op:"manual"})
        render("Celulares encontrados",buttons,[])
        m.status.text="No celular, selecione Conectar ao lado da sua Roku."
    else if op="hello"
        if r.protocol<>3
            m.status.text="APK Android antigo. Instale o APK CloudStream Roku 0.3, encerre o compartilhamento antigo e ative novamente."
            return
        end if
        m.status.text="No celular, aperte Conectar e depois digite o código."
        keyboard("pin","Código de seis números","")
    else if op="pair"
        if r.protocol<>3
            m.token=""
            m.status.text="APK Android antigo. Atualize para CloudStream Roku 0.3 e reinicie o compartilhamento."
            return
        end if
        m.token=r.token
        showProviders()
    else if op="providers"
        m.page="providers"
        actions=[]
        for each provider in r.items
            actions.Push({title:provider.title+" • "+provider.lang,op:"selectProvider",id:provider.id})
        end for
        actions.Push({title:"Minha lista",op:"favorites"})
        actions.Push({title:"Desconectar",op:"disconnect"})
        render("Extensões autorizadas",actions,[])
    else if op="home"
        m.page="categories"
        actions=[{title:"Voltar",op:"providerMenu"},{title:"Pesquisar",op:"search"}]
        for each group in r.groups
            actions.Push({title:group.title,op:"category",group:group})
        end for
        render(m.provider,actions,[])
    else if op="search" or op="favorites"
        m.page=op
        extra=[]
        if op="search" and r.next=true then extra.Push({title:"Próxima página",op:"nextSearch"})
        if op="search" and m.resultPage>1 then extra.Push({title:"Página anterior",op:"prevSearch"})
        m.backPage=op
        showCards("Resultados",r.items,extra)
    else if op="detail"
        m.detail=r
        showDetail()
    else if op="favorite"
        m.detail.favorite=not m.detail.favorite
        showDetail()
    else if op="links"
        m.sources=r.items
        m.subs=r.subs
        m.resumePosition=r.position
        m.page="sources"
        actions=[{title:"Voltar",op:"detailMenu"}]
        for i=0 to m.sources.Count()-1
            source=m.sources[i]
            actions.Push({title:source.title+" • "+source.quality.ToStr()+"p • "+source.format,op:"play",index:i})
        end for
        render("Fontes e qualidade",actions,[])
        m.status.text=m.sources.Count().ToStr()+" fonte(s) compatível(is). A reprodução depende da disponibilidade e dos codecs da TV."
    end if
end sub

sub onSelect(event as Object)
    index=event.GetData()
    if index<0 or index>=m.actions.Count() then return
    dispatch(m.actions[index])
end sub

sub onGridSelect(event as Object)
    index=event.GetData()
    if index<0 or index>=m.cards.Count() then return
    dispatch({op:"detail",id:m.cards[index].id})
end sub

sub dispatch(a as Object)
    if m.busy then return
    op=a.op
    if op="discover" then startJob("discover",{})
    if op="manual" then keyboard("address","Endereço HTTP do celular","")
    if op="pairDevice"
        m.origin=a.origin
        keyboard("pin","Código de seis números","")
    else if op="testMp4" or op="testHls"
        m.testMode=true
        m.episode={title:"Teste público de reprodução"}
        if op="testMp4"
            m.chosen={url:"https://developer.mozilla.org/shared-assets/videos/flower.mp4",format:"mp4",headers:[]}
        else
            m.chosen={url:"https://devstreaming-cdn.apple.com/videos/streaming/examples/bipbop_16x9/bipbop_16x9_variant.m3u8",format:"hls",headers:[]}
        end if
        m.subs=[]
        playVideo(0)
    else if op="selectProvider"
        m.provider=a.id
        showProvider()
    else if op="providerMenu"
        if m.provider="" then showProviders() else showProvider()
    else if op="home"
        startJob("home",{provider:m.provider,page:1})
    else if op="category"
        m.category=a.group
        m.page="category"
        showCards(a.group.title,a.group.items,[])
    else if op="search"
        keyboard("search","Pesquisar",m.query)
    else if op="nextSearch" or op="prevSearch"
        if op="nextSearch" then m.resultPage=m.resultPage+1 else m.resultPage=m.resultPage-1
        startJob("search",{provider:m.provider,query:m.query,page:m.resultPage})
    else if op="favorites" or op="providers"
        startJob(op,{})
    else if op="detail"
        m.catalogPage=m.page
        startJob("detail",{id:a.id})
    else if op="favorite"
        startJob("favorite",{id:m.detail.id,value:not m.detail.favorite})
    else if op="links"
        m.episode=a.episode
        startJob("links",{id:m.episode.id})
    else if op="play"
        m.testMode=false
        m.chosen=m.sources[a.index]
        if m.resumePosition>0
            dialog=CreateObject("roSGNode","Dialog")
            dialog.title="Continuar assistindo?"
            dialog.buttons=["Continuar","Reiniciar","Cancelar"]
            dialog.ObserveField("buttonSelected","onResumeChoice")
            m.top.dialog=dialog
        else
            playVideo(0)
        end if
    else if op="detailMenu"
        showDetail()
    else if op="backCatalog"
        backCatalog()
    else if op="disconnect"
        m.origin=""
        m.token=""
        m.provider=""
        m.pending=invalid
        showConnect()
    end if
end sub

sub backCatalog()
    if m.catalogPage="category" and m.category<>invalid
        m.page="category"
        showCards(m.category.title,m.category.items,[])
    else if m.catalogPage="search"
        startJob("search",{provider:m.provider,query:m.query,page:m.resultPage})
    else if m.catalogPage="favorites"
        startJob("favorites",{})
    else
        showProvider()
    end if
end sub

sub keyboard(kind as String,title as String,initial as String)
    m.keyboardKind=kind
    dialog=CreateObject("roSGNode","KeyboardDialog")
    dialog.title=title
    dialog.text=initial
    dialog.buttons=["Confirmar","Cancelar"]
    dialog.ObserveField("buttonSelected","onKeyboard")
    m.top.dialog=dialog
end sub

sub onKeyboard(event as Object)
    dialog=m.top.dialog
    value=dialog.text.Trim()
    dialog.close=true
    if event.GetData()<>0 then return
    if m.keyboardKind="pin"
        startJob("pair",{origin:m.origin,code:value})
    else if m.keyboardKind="address"
        m.origin=value
        startJob("hello",{origin:m.origin})
    else if m.keyboardKind="search"
        m.query=value
        m.resultPage=1
        startJob("search",{provider:m.provider,query:value,page:1})
    end if
end sub

sub onResumeChoice(event as Object)
    m.top.dialog.close=true
    index=event.GetData()
    if index=0 then playVideo(m.resumePosition)
    if index=1 then playVideo(0)
end sub

sub playVideo(position as Integer)
    content=CreateObject("roSGNode","ContentNode")
    content.title=m.episode.title
    content.url=m.chosen.url
    content.streamFormat=m.chosen.format
    content.playStart=position
    content.httpCertificatesFile="common:/certs/ca-bundle.crt"
    content.httpSendClientCertificate=false
    content.httpCookies=[]
    content.httpHeaders=[]
    if m.chosen.headers<>invalid then content.httpHeaders=m.chosen.headers
    tracks=[]
    for each caption in m.subs
        tracks.Push({Language:caption.language,Description:caption.name,TrackName:caption.url})
    end for
    if tracks.Count()>0 then content.subtitleTracks=tracks
    m.lastPosition=-1
    m.video.content=content
    m.video.visible=true
    m.video.SetFocus(true)
    m.video.control="play"
end sub

sub onPosition()
    if not m.video.visible or m.episode=invalid then return
    positionSeconds=Int(m.video.position)
    if positionSeconds<0 or positionSeconds=m.lastPosition then return
    m.lastPosition=positionSeconds
    queueProgress(false)
end sub

sub queueProgress(completed as Boolean)
    if m.testMode or m.episode=invalid or m.token="" then return
    m.pending={id:m.episode.id,position:Int(m.video.position),duration:Int(m.video.duration),completed:completed}
    flushProgress()
end sub

sub flushProgress()
    if m.pending=invalid or m.syncJob<>invalid then return
    m.syncJob=CreateObject("roSGNode","BridgeTask")
    m.syncJob.operation="progress"
    m.syncJob.input={origin:m.origin,token:m.token,body:m.pending}
    m.pending=invalid
    m.syncJob.ObserveField("result","onProgress")
    m.syncJob.control="RUN"
end sub

sub onProgress(event as Object)
    result=event.GetData()
    m.syncJob.UnobserveField("result")
    m.syncJob=invalid
    if result.ok<>true then m.status.text="Progresso não sincronizado. Confira a conexão."
    flushProgress()
end sub

sub closeVideo()
    m.video.visible=false
    m.video.control="stop"
    m.menu.SetFocus(true)
end sub

sub onVideoState()
    if not m.video.visible then return
    if m.video.state="finished"
        queueProgress(true)
        closeVideo()
        if m.testMode then m.status.text="Teste concluído: o player reproduziu o vídeo público."
    else if m.video.state="error"
        closeVideo()
        if m.testMode
            m.status.text="Falha no teste público ("+m.video.errorCode.ToStr()+"). Confira internet, firmware e codecs da TV."
        else
            m.status.text="Falha ao reproduzir ("+m.video.errorCode.ToStr()+"). Teste MP4/HLS no menu e escolha outra fonte autorizada."
        end if
    else if m.video.state="paused"
        onPosition()
    end if
end sub

function onKeyEvent(key as String,press as Boolean) as Boolean
    if not press then return false
    if m.video.visible
        if key="back"
            onPosition()
            wasPlaying=m.video.state="playing" or m.video.state="paused"
            closeVideo()
            if m.testMode and wasPlaying then m.status.text="Teste público reproduzido com sucesso."
            return true
        end if
        return false
    end if
    if key="right" and m.grid.visible and m.menu.HasFocus()
        m.grid.SetFocus(true)
        return true
    end if
    if key="left" and m.grid.HasFocus()
        m.menu.SetFocus(true)
        return true
    end if
    if key="back"
        if m.busy then return true
        if m.page="sources"
            showDetail()
        else if m.page="detail"
            backCatalog()
        else if m.page="category"
            startJob("home",{provider:m.provider,page:1})
        else if m.page="providers" or m.page="devices"
            showConnect()
        else if m.page="connect"
            return false
        else
            showProvider()
        end if
        return true
    end if
    return false
end function
