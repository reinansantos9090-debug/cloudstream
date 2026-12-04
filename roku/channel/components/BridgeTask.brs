sub init()
    m.top.functionName = "runJob"
end sub

function validOrigin(origin as String) as Boolean
    pattern = CreateObject("roRegex", "^http://(192[.]168[.][0-9]{1,3}[.][0-9]{1,3}|10[.][0-9]{1,3}[.][0-9]{1,3}[.][0-9]{1,3}|172[.](1[6-9]|2[0-9]|3[01])[.][0-9]{1,3}[.][0-9]{1,3}):[0-9]{1,5}$", "")
    return pattern.IsMatch(origin)
end function

function discover() as Object
    udp = CreateObject("roDatagramSocket")
    port = CreateObject("roMessagePort")
    udp.SetMessagePort(port)
    udp.SetBroadcast(true)
    addr = CreateObject("roSocketAddress")
    addr.SetPort(0)
    if not udp.SetAddress(addr) then return {ok:false,error:"Rede indisponível."}
    target = CreateObject("roSocketAddress")
    target.SetHostName("255.255.255.255")
    target.SetPort(45874)
    udp.SetSendToAddress(target)
    udp.NotifyReadable(true)
    info = CreateObject("roDeviceInfo")
    payload = FormatJson({type:"cloudstream-roku-v1",name:info.GetModelDisplayName()})
    found = {}
    clock = CreateObject("roTimespan")
    clock.Mark()
    udp.SendStr(payload)
    while clock.TotalMilliseconds() < 4500
        event = wait(600,port)
        if type(event) = "roSocketEvent"
            if udp.IsReadable()
                response = ParseJson(udp.ReceiveStr(1024))
                if type(response) = "roAssociativeArray"
                    if response.type = "cloudstream-android-v1" and (type(response.origin) = "roString" or type(response.origin) = "String")
                        if validOrigin(response.origin)
                            sender = udp.GetReceivedFromAddress()
                            if sender <> invalid
                                host = response.origin.Split("/")[2].Split(":")[0]
                                if sender.GetHostName() = host
                                    version="antigo"
                                    if response.version<>invalid then version=response.version
                                    found[response.origin] = {title:"CloudStream Android "+version,origin:response.origin}
                                end if
                            end if
                        end if
                    end if
                end if
            end if
        else
            udp.SendStr(payload)
        end if
    end while
    udp.Close()
    rows = []
    for each key in found
        rows.Push(found[key])
    end for
    return {ok:true,items:rows}
end function

function request(url as String, body as Object) as Object
    transfer = CreateObject("roUrlTransfer")
    transfer.SetUrl(url)
    transfer.AddHeader("Content-Type","application/json")
    port = CreateObject("roMessagePort")
    transfer.SetMessagePort(port)
    if not transfer.AsyncPostFromString(FormatJson(body)) then return {ok:false,error:"Conexão indisponível."}
    event = wait(95000,port)
    if type(event) <> "roUrlEvent"
        transfer.AsyncCancel()
        return {ok:false,error:"O celular não respondeu."}
    end if
    if event.GetResponseCode() <> 200 then return {ok:false,error:"Conexão interrompida."}
    raw = event.GetString()
    if Len(raw)>2500000 then return {ok:false,error:"Resposta muito grande."}
    result = ParseJson(raw)
    if type(result)<>"roAssociativeArray" then return {ok:false,error:"Resposta inválida."}
    return result
end function

sub runJob()
    op = m.top.operation
    data = m.top.input
    result = {ok:false,error:"Sessão inválida."}
    if op = "discover"
        result = discover()
    else if op = "hello"
        if validOrigin(data.origin)
            info = CreateObject("roDeviceInfo")
            result = request(data.origin+"/hello",{name:info.GetModelDisplayName()})
        end if
    else if op = "pair"
        if validOrigin(data.origin)
            pattern = CreateObject("roRegex","^[0-9]{6}$","")
            if pattern.IsMatch(data.code) then result = request(data.origin+"/pair",{code:data.code,protocol:3})
        end if
    else
        if validOrigin(data.origin)
            pattern = CreateObject("roRegex","^[a-f0-9]{32}$","")
            if pattern.IsMatch(data.token) then result = request(data.origin+"/"+data.token+"/"+op,data.body)
        end if
    end if
    m.top.result = result
end sub
