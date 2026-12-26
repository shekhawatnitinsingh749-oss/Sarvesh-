package com.nitin.jarvis

import android.app.DownloadManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

private val Red=Color(0xFFD7193F)
private val Pale=Color(0xFFFFF5F6)
private val Ink=Color(0xFF271A1D)

class MainActivity:ComponentActivity(){
 override fun onCreate(savedInstanceState:Bundle?){super.onCreate(savedInstanceState);setContent{MaterialTheme{SarveshScreen(this)}}}
}

@Composable
private fun SarveshScreen(context:ComponentActivity){
 var input by remember{mutableStateOf("")}
 var downloadId by remember{mutableLongStateOf(ModelDownloadManager.savedDownloadId(context))}
 var state by remember{mutableStateOf<ModelDownloadState?>(null)}
 var ready by remember{mutableStateOf(ModelDownloadManager.existingValidModel(context)!=null)}
 var status by remember{mutableStateOf(if(ready)"GGUF verified • Native runtime pending" else "Model not downloaded")}
 LaunchedEffect(downloadId){
  while(downloadId>=0L && !ready){
   state=ModelDownloadManager.query(context,downloadId)
   val s=state
   when(s?.status){
    DownloadManager.STATUS_SUCCESSFUL->{ready=ModelDownloadManager.validateDownloadedModel(context)!=null;status=if(ready)"GGUF verified • llama.cpp runtime still required" else "GGUF validation failed";break}
    DownloadManager.STATUS_FAILED->{status="Download failed (code ${s.reason})";break}
    DownloadManager.STATUS_RUNNING->{status="Downloading model… ${s.progress}%"}
   }
   delay(1000)
  }
 }
 Surface(Modifier.fillMaxSize(),color=Pale){
  Column(Modifier.fillMaxSize().padding(18.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
   Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween){
    Column{Text("SARVESH",color=Red,fontSize=26.sp);Text("PERSONAL AI • OFFLINE FIRST",color=Ink,fontSize=11.sp)}
    Text(if(ready)"MODEL READY" else "SETUP",color=Red,fontSize=11.sp)
   }
   Text("Local AI model",color=Ink,fontSize=18.sp)
   Text("Qwen2.5 1.5B • Q4_K_M • लगभग 1.12 GB",color=Ink)
   Text(status,color=Red,fontSize=13.sp)
   if(state?.status==DownloadManager.STATUS_RUNNING) LinearProgressIndicator(progress={ (state?.progress?:0)/100f },modifier=Modifier.fillMaxWidth(),color=Red)
   Button(onClick={downloadId=ModelDownloadManager.startDownload(context);ready=false;status="Download queued…"},enabled=!ready&&state?.status!=DownloadManager.STATUS_RUNNING,modifier=Modifier.fillMaxWidth(),colors=ButtonDefaults.buttonColors(containerColor=Red)){
    Text(if(state?.status==DownloadManager.STATUS_RUNNING)"DOWNLOADING…" else "DOWNLOAD MODEL")
   }
   Text("पहली बार डाउनलोड के लिए इंटरनेट चाहिए। मॉडल फाइल फोन में सेव होगी। Native llama.cpp runtime अभी जोड़ना बाकी है, इसलिए offline chat अभी सक्रिय नहीं है।",color=Ink,fontSize=12.sp)
   Spacer(Modifier.height(8.dp))
   Text("Chat",color=Ink,fontSize=18.sp)
   OutlinedTextField(value=input,onValueChange={input=it},modifier=Modifier.fillMaxWidth(),placeholder={Text("Sarvesh से कुछ पूछें…")},maxLines=4)
   Button(onClick={status="Native inference runtime is not installed yet.";input=""},enabled=input.isNotBlank(),modifier=Modifier.fillMaxWidth(),colors=ButtonDefaults.buttonColors(containerColor=Red)){Text("SEND")}
   Spacer(Modifier.weight(1f))
   Text("Device: 6 GB RAM • 128 GB storage • Context target: 2048",color=Ink,fontSize=11.sp)
  }
 }
}