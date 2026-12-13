package kr.jaro.assistant

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class ChatMessage(
    val role: String,
    val text: String,
    val time: Long,
    val attachmentName: String? = null,
    val attachmentText: String? = null
)

data class ChatConversation(val id: String, val title: String, val updatedAt: Long)

class ChatStore(context: Context) {
    private val root = File(context.filesDir, "jaro").apply { mkdirs() }
    private val conversationsDir = File(root, "conversations").apply { mkdirs() }
    private val legacyHistory = File(root, "conversation.json")
    private val activeIdFile = File(root, "active-conversation.txt")

    fun modelFile() = File(root, "selected-model.litertlm")

    suspend fun loadConversations(): List<ChatConversation> = withContext(Dispatchers.IO) {
        migrateLegacyIfNeeded()
        conversationsDir.listFiles { file -> file.extension == "json" }
            ?.mapNotNull(::readConversation)
            ?.sortedByDescending { it.updatedAt }
            .orEmpty()
    }

    suspend fun activeConversationId(): String = withContext(Dispatchers.IO) {
        migrateLegacyIfNeeded()
        val existing = activeIdFile.takeIf { it.isFile }?.readText()?.trim()
        if (!existing.isNullOrBlank() && conversationFile(existing).isFile) existing
        else {
            val first = conversationsDir.listFiles { file -> file.extension == "json" }?.firstOrNull()
            val id = first?.nameWithoutExtension ?: newId()
            writeActiveId(id)
            id
        }
    }

    suspend fun load(id: String): List<ChatMessage> = withContext(Dispatchers.IO) {
        migrateLegacyIfNeeded()
        readMessages(conversationFile(id))
    }

    suspend fun save(id: String, messages: List<ChatMessage>) = withContext(Dispatchers.IO) {
        writeMessages(conversationFile(id), messages.takeLast(80))
    }

    suspend fun createConversation(): ChatConversation = withContext(Dispatchers.IO) {
        val id = newId()
        writeMessages(conversationFile(id), emptyList())
        writeActiveId(id)
        ChatConversation(id, "새 대화", System.currentTimeMillis())
    }

    suspend fun setActive(id: String) = withContext(Dispatchers.IO) { writeActiveId(id) }

    suspend fun deleteConversation(id: String): String? = withContext(Dispatchers.IO) {
        conversationFile(id).delete()
        val remaining = conversationsDir.listFiles { file -> file.extension == "json" }.orEmpty()
        if (remaining.isEmpty()) {
            val freshId = newId()
            writeMessages(conversationFile(freshId), emptyList())
            writeActiveId(freshId)
            freshId
        } else {
            val next = remaining.maxByOrNull { it.lastModified() }!!.nameWithoutExtension
            if (activeIdFile.takeIf { it.isFile }?.readText()?.trim() == id) writeActiveId(next)
            next
        }
    }

    private fun migrateLegacyIfNeeded() {
        if (!legacyHistory.isFile) return
        val id = "conversation-legacy"
        val target = conversationFile(id)
        if (!target.exists()) {
            val messages = readMessages(legacyHistory)
            writeMessages(target, messages)
        }
        if (!activeIdFile.exists()) writeActiveId(id)
        legacyHistory.renameTo(File(root, "conversation-migrated.json"))
    }

    private fun readConversation(file: File): ChatConversation? = runCatching {
        val messages = readMessages(file)
        val firstUser = messages.firstOrNull { it.role == "user" }?.text.orEmpty()
        val title = firstUser.lineSequence().firstOrNull()?.take(32)?.ifBlank { "새 대화" } ?: "새 대화"
        ChatConversation(file.nameWithoutExtension, title, file.lastModified())
    }.getOrNull()

    private fun readMessages(file: File): List<ChatMessage> {
        if (!file.isFile) return emptyList()
        return runCatching {
            val array = JSONArray(file.readText())
            (0 until array.length()).mapNotNull { index ->
                val item = array.optJSONObject(index) ?: return@mapNotNull null
                val role = item.optString("role")
                val text = item.optString("text")
                if (role == "user" || role == "assistant") {
                    ChatMessage(
                        role = role,
                        text = text,
                        time = item.optLong("time"),
                        attachmentName = item.optString("attachmentName").takeIf { it.isNotBlank() && it != "null" },
                        attachmentText = item.optString("attachmentText").takeIf { it.isNotBlank() && it != "null" }
                    )
                } else null
            }.takeLast(80)
        }.getOrDefault(emptyList())
    }

    private fun writeMessages(file: File, messages: List<ChatMessage>) {
        val array = JSONArray()
        messages.forEach { message ->
            array.put(JSONObject().apply {
                put("role", message.role)
                put("text", message.text)
                put("time", message.time)
                put("attachmentName", message.attachmentName)
                put("attachmentText", message.attachmentText)
            })
        }
        val temp = File(file.parentFile, "${file.name}.tmp")
        temp.writeText(array.toString())
        if (!temp.renameTo(file)) {
            file.writeText(temp.readText())
            temp.delete()
        }
    }

    private fun conversationFile(id: String) = File(conversationsDir, "$id.json")
    private fun newId() = "chat-${UUID.randomUUID()}"
    private fun writeActiveId(id: String) {
        val temp = File(root, "active-conversation.txt.tmp")
        temp.writeText(id)
        if (!temp.renameTo(activeIdFile)) {
            activeIdFile.writeText(id)
            temp.delete()
        }
    }
}
