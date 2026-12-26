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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val Red = Color(0xFFD7193F)
private val Pale = Color(0xFFFFF5F6)
private val Ink = Color(0xFF271A1D)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme { SarveshScreen(this) } }
    }
}

@Composable
private fun SarveshScreen(context: ComponentActivity) {
    var input by remember { mutableStateOf("") }
    var reply by remember { mutableStateOf("नमस्ते! मॉडल डाउनलोड करके Load Local AI दबाएँ।") }
    var downloadId by remember { mutableLongStateOf(ModelDownloadManager.savedDownloadId(context)) }
    var state by remember { mutableStateOf<ModelDownloadState?>(null) }
    var ready by remember { mutableStateOf(ModelDownloadManager.existingValidModel(context) != null) }
    var engine by remember { mutableStateOf<LlamaCppEngine?>(null) }
    var busy by remember { mutableStateOf(false) }
    var status by remember {
        mutableStateOf(if (ready) "GGUF verified • Load model to start offline AI" else "Model not downloaded")
    }
    val scope = rememberCoroutineScope()

    LaunchedEffect(downloadId) {
        while (downloadId >= 0L && !ready) {
            state = ModelDownloadManager.query(context, downloadId)
            val current = state
            when (current?.status) {
                DownloadManager.STATUS_SUCCESSFUL -> {
                    ready = ModelDownloadManager.validateDownloadedModel(context) != null
                    status = if (ready) "GGUF verified • ready to load" else "GGUF validation failed"
                    break
                }
                DownloadManager.STATUS_FAILED -> {
                    status = "Download failed (code ${current.reason})"
                    break
                }
                DownloadManager.STATUS_RUNNING -> status = "Downloading model… ${current.progress}%"
            }
            delay(1000)
        }
    }

    Surface(Modifier.fillMaxSize(), color = Pale) {
        Column(
            Modifier.fillMaxSize().padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column {
                    Text("SARVESH", color = Red, fontSize = 26.sp)
                    Text("PERSONAL AI • OFFLINE FIRST", color = Ink, fontSize = 11.sp)
                }
                Text(if (engine?.isLoaded == true) "AI ONLINE (LOCAL)" else "SETUP", color = Red, fontSize = 10.sp)
            }

            Text("Qwen2.5 1.5B • Q4_K_M • लगभग 1.12 GB", color = Ink)
            Text(status, color = Red, fontSize = 13.sp)

            if (state?.status == DownloadManager.STATUS_RUNNING) {
                LinearProgressIndicator(
                    progress = { (state?.progress ?: 0) / 100f },
                    Modifier.fillMaxWidth(),
                    color = Red
                )
            }

            Button(
                onClick = {
                    downloadId = ModelDownloadManager.startDownload(context)
                    ready = false
                    status = "Download queued…"
                },
                enabled = !ready && state?.status != DownloadManager.STATUS_RUNNING && !busy,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = Red)
            ) { Text("DOWNLOAD MODEL") }

            Button(
                onClick = {
                    scope.launch {
                        busy = true
                        status = "Loading local model…"
                        try {
                            val file = withContext(Dispatchers.IO) {
                                ModelDownloadManager.existingValidModel(context)
                                    ?: error("Valid GGUF model file not found")
                            }
                            val candidate = LlamaCppEngine()
                            withContext(Dispatchers.IO) { candidate.load(file, 2048) }
                            engine = candidate
                            status = "Model loaded. Chat runs locally on this device."
                        } catch (e: Exception) {
                            status = "Model load failed: ${e.message ?: "unknown error"}"
                        } finally {
                            busy = false
                        }
                    }
                },
                enabled = ready && engine?.isLoaded != true && !busy,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = Red)
            ) { Text("LOAD LOCAL AI") }

            Text("पहली बार डाउनलोड के लिए इंटरनेट चाहिए। मॉडल लोड होने के बाद inference फोन पर होगा।", color = Ink, fontSize = 12.sp)
            Divider(color = Red.copy(alpha = 0.25f))
            Text("CHAT", color = Ink, fontSize = 18.sp)
            Text(reply, color = Ink)
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("Sarvesh से कुछ पूछें…") },
                maxLines = 4,
                enabled = engine?.isLoaded == true && !busy
            )
            Button(
                onClick = {
                    val prompt = input.trim()
                    if (prompt.isNotEmpty()) {
                        scope.launch {
                            busy = true
                            reply = "सोच रहा हूँ…"
                            try {
                                reply = withContext(Dispatchers.Default) {
                                    engine?.generate(prompt) ?: error("Load the local model first")
                                }
                            } catch (e: Exception) {
                                reply = "Generation error: ${e.message ?: "unknown error"}"
                            } finally {
                                busy = false
                                input = ""
                            }
                        }
                    }
                },
                enabled = engine?.isLoaded == true && input.isNotBlank() && !busy,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = Red)
            ) { Text(if (busy) "PLEASE WAIT…" else "SEND") }

            Spacer(Modifier.weight(1f))
            Text("Target: 6 GB RAM • 128 GB storage • context 2048 • local CPU inference", color = Ink, fontSize = 11.sp)
        }
    }
}
