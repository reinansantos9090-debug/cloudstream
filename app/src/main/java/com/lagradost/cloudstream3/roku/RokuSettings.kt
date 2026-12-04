package com.lagradost.cloudstream3.roku

import android.content.Intent
import androidx.core.content.ContextCompat
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

@Composable
fun RokuSettingsEntry() {
    val context=LocalContext.current
    val state by RokuSession.state.collectAsState()
    val diagnostic by RokuSession.diagnostic.collectAsState()
    var open by remember{mutableStateOf(false)}
    var selected by remember{mutableStateOf(emptySet<String>())}
    TextButton(onClick={open=true},modifier=Modifier.fillMaxWidth().padding(8.dp)){Text("CloudStream Roku "+RokuSession.VERSION)}
    if(open){
        val providers=remember(open){RokuSession.providers()}
        AlertDialog(onDismissRequest={open=false},title={Text("Conectar à Roku • "+RokuSession.VERSION)},text={
            Column(Modifier.heightIn(max=440.dp).verticalScroll(rememberScrollState())){
                Text("Selecione apenas fontes que você tem autorização para compartilhar. Use uma rede Wi-Fi privada. A TV reproduz fontes diretas autorizadas e compatíveis.")
                if(!state.running){
                    providers.forEach{p->
                        Row(verticalAlignment=Alignment.CenterVertically){
                            Checkbox(checked=p.name in selected,onCheckedChange={selected=if(it)selected+p.name else selected-p.name})
                            Text(p.name)
                        }
                    }
                }else{
                    Text("Na TV, escolha Procurar celular.")
                    state.origin?.let { Text("Endereço manual: "+it) }
                    state.peers.forEach{p->
                        Row(verticalAlignment=Alignment.CenterVertically){
                            Text(p.name,Modifier.weight(1f))
                            Button(enabled=state.connected!=p.ip,onClick={context.startService(Intent(context,RokuService::class.java).setAction("approve").putExtra("ip",p.ip))}){
                                Text(if(state.connected==p.ip)"Conectado" else "Conectar")
                            }
                        }
                    }
                    state.pin?.let{Text("Código: "+it,style=MaterialTheme.typography.headlineMedium)}
                }
                diagnostic?.let { Text("Última extração: "+it) }
                state.error?.let{Text(it,color=MaterialTheme.colorScheme.error)}
            }
        },confirmButton={
            TextButton(enabled=state.running||selected.isNotEmpty(),onClick={
                if(state.running)context.stopService(Intent(context,RokuService::class.java))
                else ContextCompat.startForegroundService(context,Intent(context,RokuService::class.java).putStringArrayListExtra("providers",ArrayList(selected)))
            }){Text(if(state.running)"Desativar" else "Ativar compartilhamento")}
        },dismissButton={TextButton(onClick={open=false}){Text("Fechar")}})
    }
}
