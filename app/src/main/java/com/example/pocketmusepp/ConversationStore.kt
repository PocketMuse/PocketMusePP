package com.example.pocketmusepp

import kotlin.random.Random
import pocketmuse.harness.*
import pocketmuse.harness.Conversation as HarnessConversation
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.time.Instant
import java.util.UUID
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.deleteRecursively

internal const val MODEL = "Qwen3.5-0.8B-MNN"
private val reservedMediaTag = Regex("<(img|audio|video)>")

internal enum class ReplyStatus { generating, completed, stopped, interrupted, failed }

internal data class ChatMessage(
    val role: String,
    val text: String,
    val status: ReplyStatus? = null,
    val attachments: List<String> = emptyList(),
    val id: String = UUID.randomUUID().toString(),
    val createdAt: Instant = Instant.now(),
    val modelId: String? = if (role == "assistant") MODEL else null,
    val error: String? = null,
    val image: CachedImage? = null,
)

internal data class Conversation(
    val title: String,
    val messages: List<ChatMessage> = emptyList(),
    val id: String = UUID.randomUUID().toString(),
    val createdAt: Instant = Instant.now(),
    val updatedAt: Instant = createdAt,
    val seed: UInt = Random.nextInt().toUInt(),
) {
    fun withReply(reply: ChatMessage) = copy(
        messages = messages.dropLast(1) + reply,
        updatedAt = Instant.now(),
    )
}

internal fun titleFrom(text: String): String {
    val line = text.trim().replace(Regex("\\s+"), " ")
    return line.substring(0, line.offsetByCodePoints(0, minOf(48, line.codePointCount(0, line.length))))
}

internal class ConversationStore(private val root: File, val cache: ImageCache = ImageCache(root.resolve(".cache"))) {
    /** A disposable input snapshot. Only ChatSession commits the turn to the persisted history. */
    fun snapshot(chat: Conversation) = HarnessConversation(chat.seed, chat.messages.mapNotNull { message ->
        val image = message.image
        when {
            image != null && message.status == ReplyStatus.completed ->
                ImageMessage(image.metadata, ImageData { cache.read(chat.id, message.id, image) })
            message.text.isBlank() -> null
            else -> TextMessage(if (message.role == "user") Role.User else Role.Assistant, message.text)
        }
    })

    private val deleted = File(root, ".deleted")
    data class History(val chats: List<Conversation>, val unreadable: Int, val unsavedRecoveries: Int)

    fun load(): History {
        deleted.listFiles().orEmpty().forEach(::purge)
        val chats = mutableListOf<Conversation>()
        var unreadable = 0
        var unsavedRecoveries = 0
        for (dir in root.listFiles().orEmpty()) {
            val file = File(dir, "conversation.json")
            if (!file.isFile) continue
            try {
                val json = JSONObject(file.readText())
                val chat = decode(json)
                require(chat.id == dir.name && UUID.fromString(chat.id).toString() == dir.name)
                val recovered = chat.messages.map {
                    if (it.status == ReplyStatus.generating) it.copy(status = ReplyStatus.interrupted) else it
                }
                val restored = chat.copy(messages = recovered)
                chats += restored
                if (restored != chat || !json.has("seed")) {
                    try {
                        save(restored)
                    } catch (_: IOException) {
                        unsavedRecoveries++
                    }
                }
            } catch (_: Exception) {
                unreadable++
            }
        }
        return History(chats.sortedByDescending { it.updatedAt }, unreadable, unsavedRecoveries)
    }

    fun delete(id: String) {
        require(UUID.fromString(id).toString() == id)
        val dir = File(root, id)
        if (!dir.exists()) return cache.delete(id)
        Files.createDirectories(deleted.toPath())
        val retired = File(deleted, id)
        Files.move(dir.toPath(), retired.toPath(), ATOMIC_MOVE)
        purge(retired)
    }

    @OptIn(ExperimentalPathApi::class)
    private fun purge(dir: File) {
        try {
            if (runCatching { UUID.fromString(dir.name).toString() }.getOrNull() == dir.name) {
                cache.delete(dir.name)
            }
            dir.toPath().deleteRecursively()
        } catch (_: IOException) {
            // The conversation is already removed atomically. Retry cleanup on next load.
        }
    }

    fun save(chat: Conversation) {
        val dir = File(root, chat.id)
        Files.createDirectories(dir.toPath())
        val pending = File(dir, "conversation.tmp")
        FileOutputStream(pending).use {
            it.write(encode(chat).toString().toByteArray(Charsets.UTF_8))
            it.fd.sync()
        }
        Files.move(pending.toPath(), File(dir, "conversation.json").toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
    }

    fun inferencePayload(chat: Conversation): String {
        val attachments = File(File(root, chat.id), "attachments").canonicalFile
        val turns = JSONArray()
        for (message in chat.messages) {
            if (message.text.isBlank() && message.attachments.isEmpty()) continue
            val images = message.attachments.map { path ->
                val file = File(File(root, chat.id), path).canonicalFile
                require(file.parentFile == attachments && file.isFile) { "첨부 파일을 열 수 없습니다." }
                file.path
            }
            // MNN reserves literal opening media tags for its explicit attachment parts.
            val text = reservedMediaTag.replace(message.text) { "&lt;${it.groupValues[1]}&gt;" }
            turns.put(JSONObject().put("role", message.role).put("text", text)
                .put("images", JSONArray(images)))
        }
        return turns.toString()
    }

    private fun encode(chat: Conversation) = JSONObject().apply {
        put("schemaVersion", 1)
        put("id", chat.id)
        put("title", chat.title)
        put("seed", chat.seed.toLong())
        put("createdAt", chat.createdAt.toString())
        put("updatedAt", chat.updatedAt.toString())
        put("messages", JSONArray(chat.messages.map { message ->
            JSONObject().apply {
                put("id", message.id)
                put("role", message.role)
                put("text", message.text)
                put("status", message.status?.name)
                put("attachments", JSONArray(message.attachments))
                put("createdAt", message.createdAt.toString())
                put("modelId", message.modelId)
                put("error", message.error)
                message.image?.let { ref ->
                    val m = ref.metadata
                    put("image", JSONObject().put("messageId", m.messageId).put("modelId", m.modelId)
                        .put("modelName", ref.modelName).put("prompt", m.prompt).put("seed", m.seed.toLong())
                        .put("steps", m.steps).put("strength", m.strength).put("generationMode", m.mode.name)
                        .put("sha256", ref.sha256))
                }
            }
        }))
    }

    private fun decode(json: JSONObject): Conversation {
        require(json.getInt("schemaVersion") == 1)
        val list = json.getJSONArray("messages")
        return Conversation(
            seed = if (json.has("seed")) json.get("seed").toString().toUInt() else Random.nextInt().toUInt(),
            id = json.getString("id"), title = json.getString("title"),
            createdAt = Instant.parse(json.getString("createdAt")),
            updatedAt = Instant.parse(json.getString("updatedAt")),
            messages = List(list.length()) { index ->
                val item = list.getJSONObject(index)
                val paths = item.optJSONArray("attachments") ?: JSONArray()
                ChatMessage(
                    id = item.getString("id"), role = item.getString("role"),
                    text = item.getString("text"), createdAt = Instant.parse(item.getString("createdAt")),
                    status = if (item.has("status")) ReplyStatus.valueOf(item.getString("status")) else null,
                    modelId = if (item.has("modelId")) item.getString("modelId") else null,
                    attachments = List(paths.length()) { paths.getString(it) },
                    image = item.optJSONObject("image")?.let { image ->
                        CachedImage(ImageMetadata(image.getInt("messageId"), image.getString("modelId"),
                            image.getString("prompt"), image.get("seed").toString().toUInt(), image.getInt("steps"),
                            if (image.has("strength")) image.getDouble("strength") else null,
                            Mode.valueOf(image.getString("generationMode"))),
                            image.getString("modelName"), image.getString("sha256"))
                    },
                    error = if (item.has("error")) item.getString("error") else null,
                )
            },
        )
    }
}
