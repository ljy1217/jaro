package kr.jaro.assistant

import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                Surface(Modifier.fillMaxSize(), color = Color(0xFFF5F6F8)) {
                    JaroScreen()
                }
            }
        }
    }
}

@Composable
private fun JaroScreen(vm: AssistantViewModel = viewModel()) {
    val state by vm.state.collectAsState()
    val context = LocalContext.current
    var input by remember { mutableStateOf("") }
    var showMemoryManager by remember { mutableStateOf(false) }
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

    LaunchedEffect(state.messages.size) {
        if (state.messages.isNotEmpty()) listState.animateScrollToItem(state.messages.lastIndex)
    }

    Column(
        modifier = Modifier.fillMaxSize().imePadding().padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Column {
                Text("자로", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, color = Color(0xFF17212B))
                Text(state.status, style = MaterialTheme.typography.bodySmall, color = Color(0xFF66717D))
            }
            if (state.busy) Text("준비 중", style = MaterialTheme.typography.labelMedium, color = Color(0xFF287A58), fontWeight = FontWeight.SemiBold)
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(
                onClick = { modelPicker.launch(arrayOf("*/*")) },
                enabled = !state.busy,
                modifier = Modifier.weight(1f)
            ) { Text(if (state.modelReady) "모델 바꾸기" else "모델 파일 선택") }
            OutlinedButton(onClick = vm::clearHistory, enabled = !state.busy) { Text("기록 삭제") }
        }
        OutlinedButton(
            onClick = { showMemoryManager = true },
            modifier = Modifier.fillMaxWidth(),
            enabled = !state.busy
        ) { Text("기억 관리 · ${state.memories.size}") }

        Card(colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(18.dp)) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    if (state.modelReady) "선택한 모델: ${state.modelName ?: "기기 안의 로컬 모델"}" else "호환되는 .litertlm 모델 파일을 기기에서 선택하면 시작할 수 있습니다.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color(0xFF303944)
                )
                Text("대화 기록은 앱 내부에 저장됩니다.", style = MaterialTheme.typography.bodyMedium, color = Color(0xFF58636E))
            }
        }

        if (state.error != null) {
            Card(colors = CardDefaults.cardColors(containerColor = Color(0xFFFFEEEE)), shape = RoundedCornerShape(12.dp)) {
                Text(state.error ?: "오류가 발생했습니다.", Modifier.padding(12.dp), color = Color(0xFF9B2C2C), style = MaterialTheme.typography.bodySmall)
            }
        }

        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            state = listState,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (state.messages.isEmpty() && state.modelReady) {
                item {
                    Card(colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(16.dp)) {
                        Text("안녕하세요. 무엇을 도와드릴까요?", Modifier.padding(14.dp), style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            items(state.messages) { message ->
                val remembered = message.role == "user" && state.memories.any { it.text == message.text }
                MessageCard(
                    message = message,
                    remembered = remembered,
                    onRemember = if (message.role == "user" && !remembered) ({ vm.remember(message.text) }) else null
                )
            }
        }

        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            BasicTextField(
                value = input,
                onValueChange = { input = it },
                modifier = Modifier.weight(1f),
                enabled = state.modelReady && !state.busy,
                singleLine = false,
                maxLines = 4,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Default),
                keyboardActions = KeyboardActions.Default,
                decorationBox = { inner ->
                    Card(colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(18.dp)) {
                        Column(Modifier.fillMaxWidth().padding(horizontal = 13.dp, vertical = 13.dp)) {
                            if (input.isEmpty()) Text("비서에게 말하기", color = Color.Gray, style = MaterialTheme.typography.bodyMedium)
                            inner()
                        }
                    }
                }
            )
            Button(
                onClick = { vm.send(input); input = "" },
                enabled = state.modelReady && !state.busy && input.isNotBlank()
            ) { Text("보내기") }
        }
    }

    if (showMemoryManager) {
        MemoryManagerDialog(
            memories = state.memories,
            onDismiss = { showMemoryManager = false },
            onAdd = vm::addMemory,
            onDelete = vm::deleteMemory
        )
    }
}

@Composable
private fun MemoryManagerDialog(
    memories: List<PersonalMemory>,
    onDismiss: () -> Unit,
    onAdd: (String) -> Unit,
    onDelete: (String) -> Unit
) {
    var draft by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("자로의 기억") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("여기 저장한 내용은 이 기기에만 보관되고, 관련 있는 대화에서 참고합니다. 원할 때 삭제할 수 있습니다.", style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(
                    value = draft,
                    onValueChange = { if (it.length <= MemoryStore.MAX_LENGTH) draft = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("기억할 내용") },
                    minLines = 2,
                    maxLines = 4
                )
                Button(
                    onClick = { onAdd(draft); draft = "" },
                    enabled = draft.isNotBlank(),
                    modifier = Modifier.fillMaxWidth()
                ) { Text("이 기기에 저장") }
                Text("저장된 기억 ${memories.size}/${MemoryStore.MAX_MEMORIES}", style = MaterialTheme.typography.labelMedium)
                if (memories.isEmpty()) {
                    Text("아직 저장된 기억이 없습니다.", style = MaterialTheme.typography.bodySmall, color = Color.Gray)
                } else {
                    LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 240.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(memories, key = { it.id }) { memory ->
                            Card(colors = CardDefaults.cardColors(containerColor = Color(0xFFF5F6F8))) {
                                Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(memory.text, style = MaterialTheme.typography.bodySmall)
                                    TextButton(onClick = { onDelete(memory.id) }, modifier = Modifier.align(Alignment.End)) {
                                        Text("삭제")
                                    }
                                }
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
            modifier = Modifier.fillMaxWidth(0.9f),
            colors = CardDefaults.cardColors(containerColor = if (user) Color(0xFFE7EFFB) else Color.White),
            shape = RoundedCornerShape(16.dp)
        ) {
            Column(Modifier.padding(12.dp)) {
                Text(if (user) "나" else "자로", style = MaterialTheme.typography.labelSmall, color = Color(0xFF66717D))
                Spacer(Modifier.height(4.dp))
                Text(message.text.ifBlank { "답변을 기다리는 중…" }, style = MaterialTheme.typography.bodyMedium, color = Color(0xFF202830))
                if (user) {
                    TextButton(onClick = { onRemember?.invoke() }, enabled = onRemember != null) {
                        Text(if (remembered) "기억됨" else "기억하기")
                    }
                }
            }
        }
    }
}
