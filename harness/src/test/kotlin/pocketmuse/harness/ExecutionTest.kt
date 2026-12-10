package pocketmuse.harness

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.junit.Assert.*
import org.junit.Test

class ExecutionTest {
    private val unused = object : ImageEngine {
        override val modelId = "unused"
        override suspend fun generate(request: ImageRequest, stop: StopSignal, report: suspend (ImageUpdate) -> Unit): ImageData =
            throw AssertionError("Unexpected image call")
    }

    @Test fun busyUntilStoppedEngineFinishesCleanup() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val released = CompletableDeferred<Unit>()
        val h = ChatHarness(LanguageEngine { _, stop ->
            entered.complete(Unit)
            released.await()
            Reply("finished", if (stop.cancelled) Finish.Cancelled else Finish.Stop)
        }, unused)
        val stop = StopSignal()
        val c = Conversation()
        val first = async { h.execute(c, "first", stop).toList() }
        entered.await()
        stop.cancel()
        assertEquals(listOf(Failed("Another request is running")), h.execute(c, "busy").toList())
        assertEquals(listOf(TextMessage(Role.User, "first")), c.history)
        released.complete(Unit)
        assertEquals(listOf(RequestStarted, Cancelled), first.await())
        assertEquals(Completed, h.execute(c, "next").last())
    }

    @Test fun cancellationBeforeStartDoesNotChangeConversation() = runBlocking {
        val c = Conversation()
        val h = ChatHarness(LanguageEngine { _, _ -> throw AssertionError("Unexpected LLM call") }, unused)
        assertEquals(listOf(RequestStarted, Cancelled), h.execute(c, "stop", StopSignal().apply { cancel() }).toList())
        assertTrue(c.history.isEmpty())
    }

    @Test fun policyOffersAndAcceptsOnlyConfiguredStrengths() {
        val p = ExecutionPolicy(setOf(0.65))
        val input = byteArrayOf(1)
        val args = mapOf("prompt" to "scene", "steps" to "8")
        fun request(value: String) = p.validate(Call("edit_image", args + ("strength" to value)), 0u, input)
        assertTrue(p.tools(true).toString().contains("0.65"))
        assertSame(input, request("0.650").source)
        assertThrows(IllegalArgumentException::class.java) { request("0.85") }
        assertThrows(IllegalArgumentException::class.java) { request("0.65000000000000001") }
    }

    @Test fun lostImageDoesNotAttachOlderPixelsOrMetadata() {
        val c = Conversation()
        fun add(prompt: String, data: ImageData) = c.append(ImageMessage(ImageMetadata(c.nextMessageId(), "sd15",
            prompt, c.seed, 4, null, Mode.Txt2Img), data))
        add("older scene", ImageData { error("Must not read older pixels") })
        add("latest scene", ImageData { throw java.nio.file.AccessDeniedException("latest.png") })
        c.append(TextMessage(Role.User, "describe"))
        val context = c.context(ExecutionPolicy())
        assertFalse(context.turns.toString().contains("older scene"))
        assertFalse(context.tools.toString().contains("edit_image"))
        assertTrue(context.turns.toString().contains("latest scene"))
        assertNull(context.image)
    }

    @Test fun consumerFailureDoesNotTurnIntoEngineFailureOrLeaveHarnessBusy() = runBlocking {
        val h = ChatHarness(LanguageEngine { _, _ -> Reply("ok", Finish.Stop) }, unused)
        try {
            h.execute(Conversation(), "chat").collect { if (it is TextDelta) error("consumer") }
            fail("collector failure expected")
        } catch (e: IllegalStateException) {
            assertEquals("consumer", e.message)
        }
        assertEquals(Completed, h.execute(Conversation(), "again").last())
    }

    @Test fun abandonedCollectorCannotCommitLateNativeImage() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val images = object : ImageEngine {
            override val modelId = "late"
            override suspend fun generate(request: ImageRequest, stop: StopSignal, report: suspend (ImageUpdate) -> Unit): ImageData {
                withContext(NonCancellable) { entered.complete(Unit); release.await() }
                return ImageData { byteArrayOf(1) }
            }
        }
        val output = "<tool_call><function=generate_image><parameter=prompt>red boat</parameter><parameter=steps>4</parameter></function></tool_call>"
        val h = ChatHarness(LanguageEngine { _, _ -> Reply(output, Finish.Stop) }, images)
        val c = Conversation()
        val collector = launch { h.execute(c, "draw").collect() }
        entered.await()
        collector.cancel()
        release.complete(Unit)
        collector.join()
        assertNull(c.latestImage)
    }
}
