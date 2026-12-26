package com.nitin.jarvis

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val Red = Color(0xFFD7193F)
private val Pale = Color(0xFFFFF5F6)
private val Ink = Color(0xFF271A1D)

data class ChatMessage(val text: String, val fromUser: Boolean)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                SarveshScreen()
            }
        }
    }
}

@Composable
private fun SarveshScreen() {
    var input by remember { mutableStateOf("") }
    val messages = remember {
        mutableStateListOf(
            ChatMessage("नमस्ते! मैं Sarvesh हूँ। Offline AI model जोड़ने की तैयारी चल रही है।", false)
        )
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = Pale
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column {
                    Text("SARVESH", color = Red, fontSize = 25.sp)
                    Text("PERSONAL AI • OFFLINE FIRST", color = Ink, fontSize = 11.sp)
                }
                Text("● READY", color = Red, fontSize = 12.sp)
            }

            Spacer(Modifier.height(18.dp))

            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(messages) { message ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = if (message.fromUser) Arrangement.End else Arrangement.Start
                    ) {
                        Surface(
                            color = if (message.fromUser) Red else Color.White,
                            shape = RoundedCornerShape(18.dp)
                        ) {
                            Text(
                                text = message.text,
                                color = if (message.fromUser) Color.White else Ink,
                                modifier = Modifier.padding(14.dp)
                            )
                        }
                    }
                }
            }

            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("Sarvesh से कुछ पूछें…") },
                shape = RoundedCornerShape(18.dp),
                maxLines = 4
            )
            Spacer(Modifier.height(8.dp))
            Button(
                onClick = {
                    val prompt = input.trim()
                    if (prompt.isNotEmpty()) {
                        messages.add(ChatMessage(prompt, true))
                        messages.add(
                            ChatMessage(
                                "अभी local language model install नहीं है। Model runtime जुड़ने के बाद मैं इस सवाल का offline जवाब दे सकूँगा।",
                                false
                            )
                        )
                        input = ""
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = Red),
                shape = RoundedCornerShape(16.dp)
            ) {
                Text("SEND")
            }
        }
    }
}
