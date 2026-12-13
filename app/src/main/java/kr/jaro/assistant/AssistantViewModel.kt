package kr.jaro.assistant

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class AssistantState(
    val messages: List<ChatMessage> = emptyList(),
    val memories: List<PersonalMemory> = emptyList(),
    val modelReady: Boolean = false,
    val busy: Boolean = false,
    val status: String = "모델 파일을 선택해 주세요.",
    val modelName: String? = null,
    val error: String? = null
)

class AssistantViewModel(application: Application) : AndroidViewModel(application) {
    private val store = ChatStore(application)
    private val memoryStore = MemoryStore(application)
    private val localModel = LocalModel()
    private val _state = MutableStateFlow(AssistantState())
    val state: StateFlow<AssistantState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            val history = store.load()
            val memories = memoryStore.load()
            _state.update { it.copy(messages = history, memories = memories) }
            val model = store.modelFile()
            if (model.isFile && model.length() > 0L) {
                openModel(model, history)
            } else {
                model.delete()
                _state.update { it.copy(status = "모델 파일을 선택해 주세요.") }
            }
        }
    }

    fun remember(text: String) {
        viewModelScope.launch {
            runCatching { memoryStore.add(text) }
                .onSuccess { memories ->
                    _state.update { it.copy(memories = memories, status = "기억을 이 기기에 저장했습니다.", error = null) }
                }
                .onFailure { error ->
                    _state.update { it.copy(error = error.message ?: "기억을 저장하지 못했습니다.") }
                }
        }
    }

    fun addMemory(text: String) = remember(text)

    fun deleteMemory(id: String) {
        viewModelScope.launch {
            runCatching { memoryStore.delete(id) }
                .onSuccess { memories ->
                    _state.update { it.copy(memories = memories, status = "기억을 삭제했습니다.", error = null) }
                }
                .onFailure { error ->
                    _state.update { it.copy(error = error.message ?: "기억을 삭제하지 못했습니다.") }
                }
        }
    }

    fun selectModel(uri: Uri, displayName: String) {
        if (_state.value.busy) return
        viewModelScope.launch(Dispatchers.IO) {
            val destination = store.modelFile()
            val staged = File(destination.parentFile, "selected-model.next")
            val backup = File(destination.parentFile, "selected-model.previous")
            val previousName = _state.value.modelName
            _state.update { it.copy(busy = true, status = "선택한 모델을 자로에 가져오는 중…", error = null) }

            try {
                staged.delete()
                getApplication<Application>().contentResolver.openInputStream(uri)?.use { input ->
                    staged.outputStream().buffered().use { output -> input.copyTo(output, 256 * 1024) }
                } ?: error("선택한 파일을 읽을 수 없습니다.")
                check(staged.length() > 0L) { "선택한 모델 파일이 비어 있습니다." }

                backup.delete()
                if (destination.isFile) check(destination.renameTo(backup)) { "기존 모델을 안전하게 보관하지 못했습니다." }
                check(staged.renameTo(destination)) { "모델 파일을 앱 내부에 저장하지 못했습니다." }

                if (openModel(destination, store.load(), displayName)) {
                    backup.delete()
                } else {
                    destination.delete()
                    if (backup.isFile) check(backup.renameTo(destination)) { "이전 모델을 복구하지 못했습니다." }
                    val restored = destination.isFile && openModel(destination, store.load(), previousName)
                    if (restored) {
                        _state.update {
                            it.copy(
                                busy = false,
                                modelReady = true,
                                status = "기존 모델을 복구했습니다.",
                                error = "선택한 모델을 열지 못해 이전 모델을 유지했습니다."
                            )
                        }
                    } else {
                        error(_state.value.error ?: "선택한 모델을 열지 못했습니다.")
                    }
                }
            } catch (error: Throwable) {
                staged.delete()
                if (!destination.isFile && backup.isFile) backup.renameTo(destination)
                val recoveredReady = _state.value.modelReady && destination.isFile
                _state.update {
                    it.copy(
                        modelReady = recoveredReady,
                        busy = false,
                        status = if (recoveredReady) "기존 모델을 유지했습니다." else if (destination.isFile) "모델을 열지 못했습니다." else "모델 파일을 선택해 주세요.",
                        error = error.message ?: "파일 형식과 저장 공간을 확인해 주세요."
                    )
                }
            }
        }
    }

    private suspend fun openModel(file: File, history: List<ChatMessage>, modelName: String? = null): Boolean {
        _state.update { it.copy(busy = true, status = "휴대폰에서 로컬 모델을 여는 중…", error = null) }
        return try {
            localModel.open(getApplication(), file, history)
            _state.update {
                it.copy(
                    modelReady = true,
                    busy = false,
                    status = "준비됨 · 대화는 이 기기에만 저장됩니다.",
                    modelName = modelName ?: it.modelName,
                    error = null
                )
            }
            true
        } catch (error: Throwable) {
            localModel.close()
            _state.update {
                it.copy(
                    modelReady = false,
                    busy = false,
                    status = "모델을 열지 못했습니다.",
                    error = error.message ?: "선택한 파일을 이 기기에서 시작하지 못했습니다."
                )
            }
            false
        }
    }

    fun send(text: String) {
        val prompt = text.trim()
        if (prompt.isEmpty() || _state.value.busy || !_state.value.modelReady) return

        val user = ChatMessage("user", prompt, System.currentTimeMillis())
        val placeholder = ChatMessage("assistant", "", System.currentTimeMillis())
        val pending = _state.value.messages + user + placeholder
        val relevantMemories = MemoryRecall.relevant(prompt, _state.value.memories)
        _state.update { it.copy(messages = pending, busy = true, status = "기기에서 답변을 만드는 중…", error = null) }

        viewModelScope.launch(Dispatchers.IO) {
            store.save(pending)
            val response = StringBuilder()
            runCatching {
                localModel.reply(prompt, relevantMemories).collect { piece ->
                    response.append(piece)
                    _state.update { current ->
                        val visible = current.messages.toMutableList()
                        val index = visible.indexOfLast { it.role == "assistant" }
                        if (index >= 0) visible[index] = placeholder.copy(text = response.toString())
                        current.copy(messages = visible)
                    }
                }
            }.onFailure { error ->
                _state.update { it.copy(error = error.message ?: "로컬 답변 생성에 실패했습니다.") }
            }

            val finalMessages = _state.value.messages.filterNot { it.role == "assistant" && it.text.isBlank() }
            store.save(finalMessages)
            _state.update {
                it.copy(
                    messages = finalMessages,
                    busy = false,
                    status = if (it.error == null) "준비됨 · 대화는 이 기기에만 저장됩니다." else "답변을 완료하지 못했습니다."
                )
            }
        }
    }

    fun clearHistory() {
        if (_state.value.busy) return
        viewModelScope.launch {
            _state.update { it.copy(busy = true, status = "이 기기의 대화 기록을 지우는 중…", error = null) }
            runCatching { store.clear() }
                .onSuccess {
                    _state.update {
                        it.copy(
                            messages = emptyList(),
                            busy = false,
                            status = if (it.modelReady) "준비됨 · 대화 기록을 삭제했습니다." else "대화 기록을 삭제했습니다."
                        )
                    }
                }
                .onFailure { error ->
                    _state.update { it.copy(busy = false, error = error.message ?: "기록을 삭제하지 못했습니다.") }
                }
        }
    }

    override fun onCleared() {
        localModel.close()
    }
}
