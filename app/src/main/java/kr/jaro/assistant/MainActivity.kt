package kr.jaro.assistant

import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val JaroGreen = Color(0xFF2F6844)
private val Ink = Color(0xFF17212B)
private val Muted = Color(0xFF66717D)
private const val MAX_ATTACHMENT_BYTES = 200 * 1024

private data class PendingAttachment(val name: String, val text: String)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                Surface(Modifier.fillMaxSize(), color = Color(0xFFF5F6F8)) { JaroScreen() }
            }
        }
    }
}

@Composable
private fun JaroScreen(vm: AssistantViewModel = viewModel()) {
    val state by vm.state.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val drawerState = androidx.compose.material3.rememberDrawerState(DrawerValue.Closed)
    var input by remember { mutableStateOf("") }
    var attachment by remember { mutableStateOf<PendingAttachment?>(null) }
    var showMemoryManager by remember { mutableStateOf(false) }
    var showClearConfirm by remember { mutableStateOf(false) }
    var showPrivacy by remember { mutableStateOf(false) }
    var menuExpanded by remember { mutableStateOf(false) }
    var showAttachmentError by remember { mutableStateOf<String?>(null) }
    val listState = rememberLazyListState()

    val modelPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val name = runCatching {
                context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                }
            }.getOrNull() ?: uri.lastPathSegment ?: "선택한 모델"
            vm.selectModel(uri, name)
        }
    }
    val attachmentPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                        if (cursor.moveToFirst()) cursor.getString(0) else null
                    } ?: uri.lastPathSegment ?: "첨부 파일"
                    val ext = name.substringAfterLast('.', "").lowercase()
                    require(ext in setOf("txt", "md", "csv", "json")) { "텍스트 파일만 첨부할 수 있습니다. 지원 형식: TXT, MD, CSV, JSON" }
                    val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
                        val output = java.io.ByteArrayOutputStream()
                        val buffer = ByteArray(8192)
                        var total = 0
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            total += count
                            require(total <= MAX_ATTACHMENT_BYTES) { "파일은 200KB 이하만 첨부할 수 있습니다." }
                            output.write(buffer, 0, count)
                        }
                        output.toByteArray()
                    }
                        ?: error("파일을 읽을 수 없습니다.")
                    require(bytes.size <= MAX_ATTACHMENT_BYTES) { "파일은 200KB 이하만 첨부할 수 있습니다." }
                    val text = bytes.toString(Charsets.UTF_8).removePrefix("\uFEFF")
                    require(text.isNotBlank()) { "빈 텍스트 파일은 첨부할 수 없습니다." }
                    PendingAttachment(name, text)
                }
            }.onSuccess { attachment = it; showAttachmentError = null }
                .onFailure { showAttachmentError = it.message ?: "파일을 불러오지 못했습니다." }
        }
    }

    LaunchedEffect(state.messages.size, state.activeConversationId) {
        if (state.messages.isNotEmpty()) listState.animateScrollToItem(state.messages.lastIndex)
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet(drawerContainerColor = Color(0xFFF8F9FB)) {
                Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("자로", style = MaterialTheme.typography.headlineSmall, color = JaroGreen, fontWeight = FontWeight.Bold)
                    Text("기기 안에 저장된 대화", style = MaterialTheme.typography.bodySmall, color = Muted)
                    Button(onClick = {
                        vm.newConversation(); input = ""; attachment = null
                        scope.launch { drawerState.close() }
                    }, modifier = Modifier.fillMaxWidth(), enabled = !state.busy) { Text("＋  새 대화") }
                    Spacer(Modifier.height(4.dp))
                    Text("대화 목록", style = MaterialTheme.typography.labelLarge, color = Muted)
                }
                LazyColumn(Modifier.fillMaxSize().padding(horizontal = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(state.conversations, key = { it.id }) { conversation ->
                        NavigationDrawerItem(
                            label = { Text(conversation.title, maxLines = 2) },
                            selected = conversation.id == state.activeConversationId,
                            onClick = {
                                vm.openConversation(conversation.id); input = ""; attachment = null
                                scope.launch { drawerState.close() }
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        }
    ) {
        Column(
            modifier = Modifier.fillMaxSize().navigationBarsPadding().imePadding().padding(horizontal = 14.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(Modifier.fillMaxWidth().heightIn(min = 54.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { scope.launch { drawerState.open() } }, modifier = Modifier.size(46.dp), enabled = !state.busy) {
                    Text("☰", color = Ink, style = MaterialTheme.typography.titleLarge)
                }
                Column(Modifier.weight(1f).padding(start = 6.dp)) {
                    Text("자로", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = JaroGreen)
                    Text(if (state.modelReady) "기기 안에서 실행 중" else state.status, style = MaterialTheme.typography.labelSmall, color = Muted, maxLines = 1)
                }
                TextButton(onClick = { vm.newConversation(); input = ""; attachment = null }, enabled = !state.busy, modifier = Modifier.size(44.dp)) {
                    Text("✎", color = Ink, style = MaterialTheme.typography.titleLarge)
                }
                Box {
                    TextButton(onClick = { menuExpanded = true }, modifier = Modifier.size(42.dp)) {
                        Text("⋮", color = Ink, style = MaterialTheme.typography.titleLarge)
                    }
                    DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                        DropdownMenuItem(text = { Text(if (state.modelReady) "모델 바꾸기" else "모델 파일 선택") }, onClick = {
                            menuExpanded = false; modelPicker.launch(arrayOf("*/*"))
                        }, enabled = !state.busy)
                        DropdownMenuItem(text = { Text("자로의 기억 · ${state.memories.size}") }, onClick = {
                            menuExpanded = false; showMemoryManager = true
                        })
                        DropdownMenuItem(text = { Text("현재 대화 기록 지우기") }, onClick = {
                            menuExpanded = false; showClearConfirm = true
                        }, enabled = !state.busy)
                        DropdownMenuItem(text = { Text("기기 저장 안내") }, onClick = {
                            menuExpanded = false; showPrivacy = true
                        })
                    }
                }
            }

            if (!state.modelReady && state.error == null) {
                Card(colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(18.dp)) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("오프라인 로컬 비서", fontWeight = FontWeight.SemiBold, color = Ink)
                        Text("호환되는 .litertlm 모델 파일을 선택하면 대화를 시작할 수 있습니다.", color = Muted, style = MaterialTheme.typography.bodySmall)
                        TextButton(onClick = { modelPicker.launch(arrayOf("*/*")) }, enabled = !state.busy) { Text("모델 파일 선택") }
                    }
                }
            }

            if (state.error != null) {
                Card(colors = CardDefaults.cardColors(containerColor = Color(0xFFFFEEEE)), shape = RoundedCornerShape(12.dp)) {
                    Text(state.error ?: "오류가 발생했습니다.", Modifier.padding(11.dp), color = Color(0xFF9B2C2C), style = MaterialTheme.typography.bodySmall)
                }
            }

            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                state = listState,
                verticalArrangement = Arrangement.spacedBy(9.dp)
            ) {
                if (state.messages.isEmpty() && state.modelReady) item {
                    Card(colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(18.dp)) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            Text("안녕하세요. 무엇을 도와드릴까요?", fontWeight = FontWeight.Medium, color = Ink)
                            Text("대화와 기억은 이 기기에만 저장됩니다.", style = MaterialTheme.typography.bodySmall, color = Muted)
                        }
                    }
                }
                items(state.messages) { message ->
                    val remembered = message.role == "user" && state.memories.any { it.text == message.text }
                    MessageCard(message, remembered, if (message.role == "user" && !remembered) ({ vm.remember(message.text) }) else null)
                }
            }

            if (attachment != null) {
                Surface(shape = RoundedCornerShape(12.dp), color = Color.White, border = BorderStroke(1.dp, Color(0xFFD2D7DD))) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("▤  ${attachment!!.name}", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = Ink, maxLines = 1)
                        TextButton(onClick = { attachment = null }) { Text("제거") }
                    }
                }
            }

            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(24.dp),
                color = Color.White,
                border = BorderStroke(1.dp, Color(0xFF858B92)),
                shadowElevation = 2.dp
            ) {
                Row(Modifier.padding(horizontal = 8.dp, vertical = 7.dp), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    TextButton(
                        onClick = { attachmentPicker.launch(arrayOf("text/*", "application/json", "application/*+json")) },
                        enabled = state.modelReady && !state.busy,
                        modifier = Modifier.size(42.dp)
                    ) { Text("＋", color = JaroGreen, style = MaterialTheme.typography.headlineSmall) }
                    BasicTextField(
                        value = input,
                        onValueChange = { input = it },
                        modifier = Modifier.weight(1f).padding(vertical = 10.dp),
                        enabled = state.modelReady && !state.busy,
                        singleLine = false,
                        maxLines = 5,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Default),
                        decorationBox = { inner ->
                            Box {
                                if (input.isEmpty()) Text("비서에게 말하기", color = Color(0xFF777F87), style = MaterialTheme.typography.bodyLarge)
                                inner()
                            }
                        }
                    )
                    TextButton(
                        onClick = {
                            vm.send(input, attachment?.name, attachment?.text)
                            input = ""; attachment = null
                        },
                        enabled = state.modelReady && !state.busy && (input.isNotBlank() || attachment != null),
                        modifier = Modifier.size(46.dp)
                    ) {
                        Text(if (state.busy) "…" else "↑", color = if (state.busy) Muted else Color.White,
                            modifier = Modifier.background(if (state.busy) Color(0xFFE4E7EA) else JaroGreen, CircleShape).padding(horizontal = 11.dp, vertical = 6.dp),
                            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    }
                }
            }
            Text("${state.modelName?.let { shortModelName(it) } ?: if (state.modelReady) "로컬 모델" else "모델 미선택"} · 인터넷 연결 없이 대화", Modifier.align(Alignment.CenterHorizontally), style = MaterialTheme.typography.labelSmall, color = Muted)
        }
    }

    if (showMemoryManager) MemoryManagerDialog(
        memories = state.memories, onDismiss = { showMemoryManager = false }, onAdd = vm::addMemory, onDelete = vm::deleteMemory
    )
    if (showClearConfirm) AlertDialog(
        onDismissRequest = { showClearConfirm = false },
        title = { Text("현재 대화 기록을 지울까요?") },
        text = { Text("이 대화만 이 기기에서 삭제됩니다. 다른 대화와 저장된 기억은 유지됩니다.") },
        confirmButton = { TextButton(onClick = { vm.clearHistory(); showClearConfirm = false }) { Text("삭제") } },
        dismissButton = { TextButton(onClick = { showClearConfirm = false }) { Text("취소") } }
    )
    if (showPrivacy) AlertDialog(
        onDismissRequest = { showPrivacy = false },
        title = { Text("자로의 기기 저장 안내") },
        text = { Text("자로는 선택한 모델로 이 휴대폰에서 답변을 생성합니다. 대화·기억·첨부한 텍스트는 앱 내부에 저장되며, 이 앱은 대화를 외부 AI API로 보내지 않습니다. TXT, MD, CSV, JSON 파일만 첨부할 수 있습니다.") },
        confirmButton = { TextButton(onClick = { showPrivacy = false }) { Text("확인") } }
    )
    if (showAttachmentError != null) AlertDialog(
        onDismissRequest = { showAttachmentError = null },
        title = { Text("파일을 첨부하지 못했습니다") },
        text = { Text(showAttachmentError ?: "파일을 읽을 수 없습니다.") },
        confirmButton = { TextButton(onClick = { showAttachmentError = null }) { Text("확인") } }
    )
}

private fun shortModelName(name: String): String {
    val lower = name.lowercase()
    return when {
        "qwen3_0.6b" in lower || "qwen3-0.6b" in lower -> "Qwen3 0.6B"
        else -> name.substringBeforeLast('.').take(28)
    }
}

@Composable
private fun MemoryManagerDialog(memories: List<PersonalMemory>, onDismiss: () -> Unit, onAdd: (String) -> Unit, onDelete: (String) -> Unit) {
    var draft by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("자로의 기억") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("저장한 내용은 이 기기에만 보관되고, 관련 있는 대화에서 참고합니다.", style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(value = draft, onValueChange = { if (it.length <= MemoryStore.MAX_LENGTH) draft = it }, modifier = Modifier.fillMaxWidth(), label = { Text("기억할 내용") }, minLines = 2, maxLines = 4)
                Button(onClick = { onAdd(draft); draft = "" }, enabled = draft.isNotBlank(), modifier = Modifier.fillMaxWidth()) { Text("이 기기에 저장") }
                Text("저장된 기억 ${memories.size}/${MemoryStore.MAX_MEMORIES}", style = MaterialTheme.typography.labelMedium)
                if (memories.isEmpty()) Text("아직 저장된 기억이 없습니다.", style = MaterialTheme.typography.bodySmall, color = Color.Gray)
                else LazyColumn(Modifier.fillMaxWidth().heightIn(max = 230.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(memories, key = { it.id }) { memory ->
                        Card(colors = CardDefaults.cardColors(containerColor = Color(0xFFF5F6F8))) {
                            Row(Modifier.fillMaxWidth().padding(start = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(memory.text, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                                TextButton(onClick = { onDelete(memory.id) }) { Text("삭제") }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("닫기") } }
    )
}

@Composable
private fun MessageCard(message: ChatMessage, remembered: Boolean = false, onRemember: (() -> Unit)? = null) {
    val user = message.role == "user"
    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (user) Arrangement.End else Arrangement.Start) {
        Card(
            modifier = Modifier.fillMaxWidth(if (user) 0.92f else 1f),
            colors = CardDefaults.cardColors(containerColor = if (user) Color(0xFFE7EFFB) else Color.White),
            shape = RoundedCornerShape(18.dp),
            border = if (user) null else BorderStroke(1.dp, Color(0xFFE7EAED))
        ) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp)) {
                Text(if (user) "나" else "자로", style = MaterialTheme.typography.labelSmall, color = Color(0xFF66717D), fontWeight = FontWeight.SemiBold)
                if (!message.attachmentName.isNullOrBlank()) {
                    Text("▤  ${message.attachmentName}", Modifier.padding(top = 5.dp), style = MaterialTheme.typography.labelSmall, color = JaroGreen)
                }
                Spacer(Modifier.height(5.dp))
                val visibleText = if (message.text.isBlank() && user) "첨부 파일을 보냈습니다." else message.text.ifBlank { "답변을 기다리는 중…" }
                Text(visibleText, style = MaterialTheme.typography.bodyLarge, color = Color(0xFF202830))
                if (user) TextButton(onClick = { onRemember?.invoke() }, enabled = onRemember != null) { Text(if (remembered) "기억됨" else "기억하기") }
            }
        }
    }
}
