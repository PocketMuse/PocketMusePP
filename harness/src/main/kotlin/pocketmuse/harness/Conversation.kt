package pocketmuse.harness

import java.io.IOException
import kotlin.random.Random
import kotlinx.serialization.json.JsonArray

/** Returns an encoded image snapshot, or null if its temporary data was lost. */
fun interface ImageData { fun read(): ByteArray? }

sealed interface Message
enum class Role { User, Assistant }
data class TextMessage(val role: Role, val text: String) : Message
enum class Mode(val tool: String) { Txt2Img("generate_image"), Img2Img("edit_image") }

data class ImageMetadata(
    val messageId: Int, val modelId: String, val prompt: String, val seed: UInt,
    val steps: Int, val strength: Double?, val mode: Mode,
)
data class ImageMessage(val metadata: ImageMetadata, val data: ImageData) : Message

/** In-memory history owned by one harness. A fresh conversation draws its seed once. */
class Conversation(val seed: UInt = Random.nextInt().toUInt(), history: List<Message> = emptyList()) {
    private val messages = history.toMutableList()
    val history: List<Message> get() = synchronized(messages) { messages.toList() }
    val latestImage: ImageMessage? get() = synchronized(messages) { messages.findLast { it is ImageMessage } as ImageMessage? }
    internal fun append(message: Message) { synchronized(messages) { messages.add(message) } }
    internal fun nextMessageId() = synchronized(messages) { messages.size + 1 }
}

/** The one image, if present, belongs to the latest image response and accompanies the final user turn. */
data class Context(val system: String, val tools: JsonArray, val turns: List<TextMessage>, val image: ByteArray?,
    val stage: Stage = Stage.Flat, val limit: Int = stage.limit, val sampling: Sampling = Sampling.Greedy,
    val packageThinking: Boolean = false)

internal fun ImageMessage?.pixels(): ByteArray? = try {
    this?.data?.read()?.takeIf { it.isNotEmpty() }
} catch (_: IOException) {
    null
} catch (_: SecurityException) {
    null
}

internal fun Conversation.context(policy: ExecutionPolicy): Context {
    val latest = latestImage
    val bytes = latest.pixels()
    val turns = history.mapNotNull { message ->
        when (message) {
            is TextMessage -> message
            is ImageMessage -> if (message !== latest) null else TextMessage(
                Role.Assistant, "Latest image metadata: " + message.metadata + if (bytes == null) " (pixels unavailable)" else ""
            )
        }
    }
    return Context(policy.instructions(bytes != null), policy.tools(bytes != null), turns, bytes)
}

/** Escape engine-reserved markers in text before attaching explicit image parts. */
fun literalText(text: String): String = text.replace("<img>", "&lt;img>")
    .replace("<audio>", "&lt;audio>").replace("<video>", "&lt;video>").replace("<|", "&lt;|")
