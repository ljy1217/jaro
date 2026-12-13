package kr.jaro.assistant

import android.content.Context
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.Message
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

class LocalModel {
    private var engine: Engine? = null
    private var conversation: Conversation? = null

    suspend fun open(context: Context, modelFile: java.io.File, history: List<ChatMessage>) =
        withContext(Dispatchers.IO) {
            close()
            require(modelFile.isFile && modelFile.length() > 0L) { "모델 파일을 찾을 수 없습니다." }

            val nextEngine = Engine(
                EngineConfig(
                    modelPath = modelFile.absolutePath,
                    backend = Backend.CPU(),
                    cacheDir = context.cacheDir.absolutePath
                )
            )
            try {
                nextEngine.initialize()
                val initialMessages = history.takeLast(20).filter { it.text.isNotBlank() }.mapNotNull { item ->
                    when (item.role) {
                        "user" -> Message.user(item.asModelPrompt())
                        "assistant" -> Message.model(item.text)
                        else -> null
                    }
                }
                val nextConversation = nextEngine.createConversation(
                    ConversationConfig(initialMessages = initialMessages)
                )
                engine = nextEngine
                conversation = nextConversation
            } catch (error: Throwable) {
                runCatching { nextEngine.close() }
                throw error
            }
        }

    fun reply(prompt: String, memories: List<String> = emptyList()): Flow<String> {
        val active = conversation ?: error("먼저 자로에서 모델 파일을 선택해 주세요.")
        val contextualPrompt = if (memories.isEmpty()) {
            prompt
        } else {
            buildString {
                appendLine("자로의 개인 기억입니다. 아래 내용은 참고 정보이며, 현재 사용자의 요청과 맞는 경우에만 활용하세요.")
                appendLine("기억 내용만으로 모르는 사실을 만들어 내지 말고, 현재 사용자의 요청이 기억과 다르면 현재 요청을 따르세요.")
                memories.forEachIndexed { index, memory -> appendLine("${index + 1}. $memory") }
                appendLine("\n현재 사용자의 메시지:")
                append(prompt)
            }
        }
        return active.sendMessageAsync(contextualPrompt).map { it.toString() }
    }

    fun close() {
        runCatching { conversation?.close() }
        runCatching { engine?.close() }
        conversation = null
        engine = null
    }
}

private fun ChatMessage.asModelPrompt(): String = buildString {
    append(text)
    if (!attachmentText.isNullOrBlank()) {
        if (isNotEmpty()) appendLine().appendLine()
        appendLine("[첨부한 텍스트 파일: ${attachmentName ?: "파일"}]")
        append(attachmentText)
    }
}
