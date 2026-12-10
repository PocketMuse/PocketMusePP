package pocketmuse.harness

enum class Finish { Stop, Limit, Cancelled }
data class Reply(val text: String, val finish: Finish, val tokens: Int = 0, val loadUs: Long = 0,
    val inferenceUs: Long = 0, val visionUs: Long = 0, val inputTokens: Int? = null)

/** A one-way stop request. Keep collecting events until the worker reports its terminal state. */
class StopSignal {
    @Volatile var cancelled = false
        private set
    private var listener: (() -> Unit)? = null

    @Synchronized fun cancel() {
        if (cancelled) return
        cancelled = true
        listener?.invoke()
    }

    /** One active operation per request. Clearing waits for an in-flight callback before native release. */
    @Synchronized fun onCancel(action: (() -> Unit)?) {
        check(action == null || listener == null)
        listener = action
        if (cancelled) action?.invoke()
    }
    @Synchronized internal fun commit(action: () -> Unit) {
        check(!cancelled) { "Cancelled" }
        action()
    }
}

/** Return only after releasing the model session, including on failure or cancellation. */
fun interface LanguageEngine {
    suspend fun respond(context: Context, stop: StopSignal): Reply
}

/** All image engines implement SD 1.5 LCM at 512 by 512. Source is an encoded image for editing. */
class ImageRequest internal constructor(val mode: Mode, val prompt: String, val steps: Int,
    val strength: Double?, val seed: UInt, val source: ByteArray?)

sealed interface ImageUpdate {
    data class Progress(val phase: String, val completed: Int, val total: Int) : ImageUpdate
    data class Preview(val png: ByteArray) : ImageUpdate
}

/** Report updates sequentially in the calling coroutine. Join all engine work before returning. */
interface ImageEngine {
    val modelId: String
    suspend fun generate(request: ImageRequest, stop: StopSignal, report: suspend (ImageUpdate) -> Unit): ImageData
}

sealed interface HarnessEvent
data object RequestStarted : HarnessEvent
data class TextDelta(val text: String) : HarnessEvent
data class ToolCallStarted(val request: ImageRequest) : HarnessEvent
data class ImageProgress(val progress: ImageUpdate.Progress) : HarnessEvent
/** Replacement frame. Consumers keep at most the latest preview, outside conversation history. */
data class ImagePreview(val png: ByteArray) : HarnessEvent
data class ImageCompleted(val message: ImageMessage) : HarnessEvent
sealed interface Terminal : HarnessEvent
data object Completed : Terminal
data object Cancelled : Terminal
data class Failed(val reason: String) : Terminal
