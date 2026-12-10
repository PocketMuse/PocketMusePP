package pocketmuse.harness

import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.*

/** Share one instance across conversations. Collect once per request. Explicit stop keeps the
 * collector alive for Cancelled. Cancelling the collector itself abandons event delivery.
 */
class ChatHarness(
    private val language: LanguageEngine,
    private val images: ImageEngine,
    private val policy: ExecutionPolicy = ExecutionPolicy(),
) {
    private val busy = AtomicBoolean()

    fun execute(conversation: Conversation, user: String, stop: StopSignal = StopSignal()): Flow<HarnessEvent> = flow {
        if (!busy.compareAndSet(false, true)) {
            emit(Failed("Another request is running"))
            return@flow
        }
        try {
            emit(RequestStarted)
            runTurn(conversation, user, stop)
                .catch { e -> if (e is Error) throw e else emit(if (stop.cancelled) Cancelled else Failed(e.message ?: e.javaClass.simpleName)) }
                .collect { emit(it) }
        } finally {
            busy.set(false)
        }
    }.buffer(0).flowOn(Dispatchers.IO)

    private fun runTurn(c: Conversation, user: String, stop: StopSignal): Flow<HarnessEvent> = flow {
        require(user.isNotBlank()) { "Empty user message" }
        stop.commit { c.append(TextMessage(Role.User, user)) }
        val context = c.context(policy)
        val reply = language.respond(context, stop)
        currentCoroutineContext().ensureActive()
        if (stop.cancelled || reply.finish == Finish.Cancelled) {
            emit(Cancelled)
            return@flow
        }
        require(reply.finish == Finish.Stop) { "Model reached output limit" }
        val call = ToolCallParser.parse(reply.text)
        if (call == null) {
            stop.commit { c.append(TextMessage(Role.Assistant, reply.text)) }
            emit(TextDelta(reply.text))
        } else {
            val request = policy.validate(call, c.seed, context.image)
            emit(ToolCallStarted(request))
            check(!stop.cancelled) { "Cancelled" }
            val data = images.generate(request, stop) { update ->
                if (!stop.cancelled) emit(when (update) {
                    is ImageUpdate.Progress -> ImageProgress(update)
                    is ImageUpdate.Preview -> ImagePreview(update.png)
                })
            }
            currentCoroutineContext().ensureActive()
            val image = ImageMessage(ImageMetadata(c.nextMessageId(), images.modelId, request.prompt,
                c.seed, request.steps, request.strength, request.mode), data)
            stop.commit { c.append(image) }
            emit(ImageCompleted(image))
        }
        emit(Completed)
    }
}
