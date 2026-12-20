package io.github.charlesmmorais.ronco.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.charlesmmorais.ronco.RoncoApp
import io.github.charlesmmorais.ronco.ai.MechanicSession
import io.github.charlesmmorais.ronco.ui.theme.Laranja
import kotlinx.coroutines.launch

private val suggestions = listOf(
    "Por que a luz de injeção acendeu?",
    "O motor está saudável?",
    "Meu consumo está normal?",
    "Posso viajar com o carro assim?",
    "A bateria está boa?",
)

@Composable
fun MechanicScreen(app: RoncoApp) {
    val m = app.mechanic
    val messages by m.messages.collectAsStateWithLifecycle()
    val busy by m.busy.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var input by remember { mutableStateOf("") }
    val list = rememberLazyListState()

    fun send(q: String) { if (q.isNotBlank()) scope.launch { m.ask(q.trim()) } }

    LaunchedEffect(Unit) { app.mechanicQuestion?.let { app.mechanicQuestion = null; send(it) } }
    LaunchedEffect(messages.size, busy) { if (messages.isNotEmpty()) list.animateScrollToItem(messages.size - 1 + if (busy != null) 1 else 0) }

    Column(Modifier.fillMaxSize().imePadding()) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.AutoAwesome, null, tint = Laranja)
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text("Mecânico", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Text(if (m.hasApiKey) "IA conectada ao seu carro" else "Modo offline — cadastre a chave da API em Ajustes",
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            IconButton(onClick = { m.reset() }) { Icon(Icons.Filled.RestartAlt, "Nova conversa") }
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list, contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(messages) { Bubble(it) }
            if (busy != null) item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(10.dp))
                    Text("$busy…", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            suggestions.forEach { AssistChip(onClick = { send(it) }, label = { Text(it) }, enabled = busy == null) }
        }
        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(input, { input = it }, Modifier.weight(1f), placeholder = { Text("Pergunte sobre o carro") }, maxLines = 4)
            Spacer(Modifier.width(8.dp))
            FilledIconButton(onClick = { send(input); input = "" }, enabled = busy == null && input.isNotBlank()) {
                Icon(Icons.AutoMirrored.Filled.Send, "Enviar")
            }
        }
    }
}

@Composable
private fun Bubble(msg: io.github.charlesmmorais.ronco.ai.ChatMessage) {
    val user = msg.fromUser
    Column(Modifier.fillMaxWidth(), horizontalAlignment = if (user) Alignment.End else Alignment.Start) {
        Box(
            Modifier.widthIn(max = 320.dp).clip(RoundedCornerShape(16.dp))
                .background(if (user) MaterialTheme.colorScheme.primary.copy(alpha = 0.18f) else MaterialTheme.colorScheme.surfaceContainer)
                .padding(12.dp)
        ) { Text(msg.text.replace("**", "")) }
        if (msg.toolsUsed.isNotEmpty()) Text(
            "Consultou: " + msg.toolsUsed.joinToString { (MechanicSession.TOOL_LABELS[it] ?: it).lowercase() },
            Modifier.padding(top = 4.dp, start = 4.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
