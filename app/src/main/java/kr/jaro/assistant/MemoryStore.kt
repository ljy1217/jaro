package kr.jaro.assistant

import android.content.Context
import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

data class PersonalMemory(
    val id: String,
    val text: String,
    val createdAt: Long
)

class MemoryStore(context: Context) {
    private val file = File(File(context.filesDir, "jaro"), "memories.json").apply {
        parentFile?.mkdirs()
    }

    suspend fun load(): List<PersonalMemory> = withContext(Dispatchers.IO) {
        if (!file.isFile) return@withContext emptyList()
        runCatching {
            val array = JSONArray(file.readText())
            (0 until array.length()).mapNotNull { index ->
                val item = array.optJSONObject(index) ?: return@mapNotNull null
                val id = item.optString("id").takeIf(String::isNotBlank) ?: return@mapNotNull null
                val text = item.optString("text").trim().takeIf(String::isNotBlank) ?: return@mapNotNull null
                PersonalMemory(id, text, item.optLong("createdAt"))
            }.takeLast(MAX_MEMORIES)
        }.getOrDefault(emptyList())
    }

    suspend fun add(rawText: String): List<PersonalMemory> = withContext(Dispatchers.IO) {
        val text = rawText.trim().replace(Regex("\\s+"), " ")
        require(text.isNotBlank()) { "기억할 내용을 입력해 주세요." }
        require(text.length <= MAX_LENGTH) { "기억은 ${MAX_LENGTH}자 이내로 저장할 수 있습니다." }

        val current = loadOnIo()
        if (current.any { it.text.equals(text, ignoreCase = true) }) return@withContext current
        check(current.size < MAX_MEMORIES) { "기억은 최대 ${MAX_MEMORIES}개까지 저장할 수 있습니다. 오래된 기억을 먼저 정리해 주세요." }
        val updated = current + PersonalMemory(UUID.randomUUID().toString(), text, System.currentTimeMillis())
        saveOnIo(updated)
        updated
    }

    suspend fun delete(id: String): List<PersonalMemory> = withContext(Dispatchers.IO) {
        val updated = loadOnIo().filterNot { it.id == id }
        saveOnIo(updated)
        updated
    }

    private fun loadOnIo(): List<PersonalMemory> {
        if (!file.isFile) return emptyList()
        return runCatching {
            val array = JSONArray(file.readText())
            (0 until array.length()).mapNotNull { index ->
                val item = array.optJSONObject(index) ?: return@mapNotNull null
                val id = item.optString("id").takeIf(String::isNotBlank) ?: return@mapNotNull null
                val text = item.optString("text").trim().takeIf(String::isNotBlank) ?: return@mapNotNull null
                PersonalMemory(id, text, item.optLong("createdAt"))
            }.takeLast(MAX_MEMORIES)
        }.getOrDefault(emptyList())
    }

    private fun saveOnIo(memories: List<PersonalMemory>) {
        val array = JSONArray()
        memories.takeLast(MAX_MEMORIES).forEach { memory ->
            array.put(JSONObject().apply {
                put("id", memory.id)
                put("text", memory.text)
                put("createdAt", memory.createdAt)
            })
        }
        val temporary = File(file.parentFile, "memories.json.tmp")
        temporary.writeText(array.toString())
        if (!temporary.renameTo(file)) {
            file.writeText(temporary.readText())
            temporary.delete()
        }
    }

    companion object {
        const val MAX_MEMORIES = 100
        const val MAX_LENGTH = 400
    }
}

object MemoryRecall {
    private val tokenPattern = Regex("[\\p{L}\\p{N}]{2,}")

    fun relevant(query: String, memories: List<PersonalMemory>, limit: Int = 5): List<String> {
        val queryTokens = tokenPattern.findAll(query.lowercase()).map { it.value }.toSet()
        if (queryTokens.isEmpty()) return emptyList()

        val ranked = memories.mapNotNull { memory ->
            val text = memory.text.lowercase()
            val overlap = queryTokens.count { token -> text.contains(token) }
            if (overlap == 0) null else memory to overlap
        }
            .sortedWith(compareByDescending<Pair<PersonalMemory, Int>> { it.second }.thenByDescending { it.first.createdAt })
            .take(limit)
            .map { it.first.text }
        val selected = mutableListOf<String>()
        var usedCharacters = 0
        for (memory in ranked) {
            if (usedCharacters + memory.length > MAX_CONTEXT_CHARACTERS) continue
            selected += memory
            usedCharacters += memory.length
        }
        return selected
    }

    private const val MAX_CONTEXT_CHARACTERS = 1000
}
