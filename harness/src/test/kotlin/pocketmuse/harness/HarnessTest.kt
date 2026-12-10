package pocketmuse.harness

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class HarnessTest {
    private val make = "<tool_call><function=generate_image><parameter=prompt>red sailboat</parameter><parameter=steps>4</parameter></function></tool_call>"
    private val edit = make.replace("generate_image", "edit_image").replace("</function>", "<parameter=strength>0.85</parameter></function>")

    private class Rig {
        var reply = Reply("hello", Finish.Stop)
        var bytes: ByteArray? = byteArrayOf(1)
        val contexts = mutableListOf<Context>()
        val jobs = mutableListOf<ImageRequest>()
        var imageAction: () -> Unit = {}
        var released = false
        val harness = ChatHarness(LanguageEngine { context, _ ->
            contexts += context
            try { reply } finally { released = true }
        }, object : ImageEngine {
            override val modelId = "test-model"
            override suspend fun generate(request: ImageRequest, stop: StopSignal, report: suspend (ImageUpdate) -> Unit): ImageData {
                check(released)
                jobs += request
                report(ImageUpdate.Progress("denoising", 1, 4))
                report(ImageUpdate.Preview(byteArrayOf(42)))
                imageAction()
                val result = bytes
                return ImageData { if (bytes == null) null else result }
            }
        })
        fun run(c: Conversation, output: String, reason: Finish = Finish.Stop, stop: StopSignal = StopSignal()): List<HarnessEvent> = runBlocking {
            reply = Reply(output, reason)
            released = false
            harness.execute(c, "request", stop).toList()
        }
    }

    @Test fun conversationAndImageEvents() {
        val r = Rig()
        val c = Conversation(UInt.MAX_VALUE)
        assertEquals(listOf(RequestStarted, TextDelta("hello"), Completed), r.run(c, "hello"))
        assertTrue(r.jobs.isEmpty())
        val events = r.run(c, make)
        assertEquals(listOf("RequestStarted", "ToolCallStarted", "ImageProgress", "ImagePreview", "ImageCompleted", "Completed"), events.map { it.javaClass.simpleName })
        val first = c.latestImage!!
        r.run(c, "A sailboat.")
        assertSame(first, c.latestImage)
        r.bytes = byteArrayOf(2)
        r.run(c, edit)
        assertEquals(listOf(UInt.MAX_VALUE, UInt.MAX_VALUE), r.jobs.map { it.seed })
        assertArrayEquals(byteArrayOf(1), r.jobs.last().source)
        assertEquals(2, c.history.filterIsInstance<ImageMessage>().size)
        r.run(c, "now")
        assertArrayEquals(byteArrayOf(2), r.contexts.last().image)
        val other = Conversation()
        r.run(other, "new")
        assertNull(r.contexts.last().image)
        assertFalse(r.contexts.last().tools.toString().contains("edit_image"))
    }

    @Test fun malformedOrUnavailableCallsNeverExecuteOrLeak() {
        val r = Rig()
        val c = Conversation()
        for (bad in listOf(make.replace(">4<", ">5<"), make.replace("generate_image", "other"), make.dropLast(4),
            make + make, "intro " + make, edit, make.replace("red sailboat", "빨간 돛단배"), make.replace("</function>", "<parameter=seed>2</parameter></function>"),
            make.replace("</function>", "<parameter=steps>4</parameter></function>"))) {
            val events = r.run(c, bad)
            assertTrue(events.toString(), events.last() is Failed)
            assertFalse(events.any { it is TextDelta })
        }
        assertTrue(r.run(c, make, Finish.Limit).last() is Failed)
        assertEquals(Cancelled, r.run(c, make, Finish.Cancelled).last())
        assertTrue(r.jobs.isEmpty())
    }

    @Test fun failureCancellationAndDataLossKeepLatestWithoutFallback() {
        val r = Rig()
        val c = Conversation()
        r.run(c, make)
        r.run(c, make)
        val latest = c.latestImage
        assertTrue(r.run(c, edit.replace("0.85", "0.7")).last() is Failed)
        assertEquals(2, r.jobs.size)
        r.imageAction = { error("decoder failed") }
        assertTrue(r.run(c, edit).last() is Failed)
        val stop = StopSignal()
        r.imageAction = { stop.cancel() }
        assertEquals(Cancelled, r.run(c, edit, stop = stop).last())
        assertSame(latest, c.latestImage)
        r.bytes = null
        assertTrue(r.run(c, edit).last() is Failed)
        assertNull(r.contexts.last().image)
        assertFalse(r.contexts.last().tools.toString().contains("edit_image"))
    }
}
