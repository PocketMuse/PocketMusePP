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
    language: LanguageEngine,
    private val images: ImageEngine? = null,
    policy: ExecutionPolicy = ExecutionPolicy(),
    config: HarnessConfig = HarnessConfig(Architecture.Flat),
) {
    private val planner = TurnPlanner(language, policy, config)
    private val busy = AtomicBoolean()

    /** Snapshot the host-selected engine for this turn. A missing engine only blocks image calls. */
    fun execute(conversation: Conversation, user: String, stop: StopSignal = StopSignal(),
        imageEngine: ImageEngine? = images): Flow<HarnessEvent> = flow {
        if (!busy.compareAndSet(false, true)) {
            emit(Failed("Another request is running"))
            return@flow
        }
        try {
            emit(RequestStarted)
            runTurn(conversation, user, stop, imageEngine)
                .catch { e -> if (e is Error) throw e else emit(if (stop.cancelled) Cancelled else Failed(e.message ?: e.javaClass.simpleName)) }
                .collect { emit(it) }
        } finally {
            busy.set(false)
        }
    }.buffer(0).flowOn(Dispatchers.IO)

    private fun runTurn(c: Conversation, user: String, stop: StopSignal, images: ImageEngine?): Flow<HarnessEvent> = flow {
        require(user.isNotBlank()) { "Empty user message" }
        stop.commit { c.append(TextMessage(Role.User, user)) }
        val decision = planner.decide(c, stop)
        currentCoroutineContext().ensureActive()
        if (stop.cancelled || decision == Decision.Stopped) {
            emit(Cancelled)
            return@flow
        }
        if (decision is Decision.Text) {
            stop.commit { c.append(TextMessage(Role.Assistant, decision.value)) }
            emit(TextDelta(decision.value))
        } else {
            val request = (decision as Decision.Image).request
            emit(ToolCallStarted(request))
            check(!stop.cancelled) { "Cancelled" }
            checkNotNull(images) { "No image model selected" }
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
