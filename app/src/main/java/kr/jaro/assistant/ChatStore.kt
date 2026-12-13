package kr.jaro.assistant

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class ChatMessage(val role: String, val text: String, val time: Long)

class ChatStore(context: Context) {
    private val root = File(context.filesDir, "jaro").apply { mkdirs() }
    private val historyFile = File(root, "conversation.json")

    fun modelFile() = File(root, "selected-model.litertlm")

    suspend fun load(): List<ChatMessage> = withContext(Dispatchers.IO) {
        if (!historyFile.isFile) return@withContext emptyList()
        runCatching {
            val array = JSONArray(historyFile.readText())
            (0 until array.length()).mapNotNull { index ->
                val item = array.optJSONObject(index) ?: return@mapNotNull null
                val role = item.optString("role")
                val text = item.optString("text")
                if ((role == "user" || role == "assistant") && text.isNotBlank()) {
                    ChatMessage(role, text, item.optLong("time"))
                } else null
            }.takeLast(80)
        }.getOrDefault(emptyList())
    }

    suspend fun save(messages: List<ChatMessage>) = withContext(Dispatchers.IO) {
        val array = JSONArray()
        messages.takeLast(80).forEach { message ->
            array.put(JSONObject().apply {
                put("role", message.role)
                put("text", message.text)
                put("time", message.time)
            })
        }
        val temp = File(root, "conversation.json.tmp")
        temp.writeText(array.toString())
        if (!temp.renameTo(historyFile)) {
            historyFile.writeText(temp.readText())
            temp.delete()
        }
    }

    suspend fun clear() = withContext(Dispatchers.IO) {
        historyFile.delete()
    }
}
