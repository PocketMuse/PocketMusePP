package pocketmuse.harness.cli

import java.security.MessageDigest
import pocketmuse.harness.*

/** Exercises the real image runtime with fixed calls independently of Qwen's routing decisions. */
internal suspend fun runtimeSmoke(runtime: WindowsRuntime) {
    val c = Conversation(UInt.MAX_VALUE)
    val prompt = """A red lantern bearing a small sign reading "blue sky" on a stone wall"""
    val generate = "<tool_call><function=generate_image><parameter=prompt>$prompt</parameter><parameter=steps>4</parameter></function></tool_call>"
    val edit = generate.replace("generate_image", "edit_image").replace("red lantern", "blue lantern")
        .replace("</function>", "<parameter=strength>0.85</parameter></function>")
    val replies = listOf(generate, edit, edit).iterator()
    val harness = ChatHarness(LanguageEngine { _, _ -> Reply(replies.next(), Finish.Stop) }, runtime.images)
    val hashes = mutableSetOf<String>()
    repeat(3) { index ->
        var terminal: Terminal? = null
        val stop = StopSignal()
        val previous = c.latestImage
        var previews = 0
        harness.execute(c, "Scripted runtime check " + (index + 1), stop).collect { event ->
            when (event) {
                is ImageProgress -> if (index == 2) stop.cancel()
                is ImagePreview -> previews++
                is Terminal -> terminal = event
                else -> Unit
            }
        }
        if (index == 2) {
            check(terminal == Cancelled && previous === c.latestImage) { "Expected cancellation and unchanged history, got $terminal" }
            println("Cancelled during real image processing. Last image retained.")
        } else {
            check(terminal == Completed) { "Runtime check failed: $terminal" }
            val image = requireNotNull(c.latestImage)
            val bytes = requireNotNull(image.data.read())
            val header = java.nio.ByteBuffer.wrap(bytes)
            check(header.getInt(16) == 512 && header.getInt(20) == 512 && previews > 0)
            val digest = java.util.HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes))
            check(hashes.add(digest)) { "Image edit did not change the output" }
            println("Completed " + image.metadata + " previews=" + previews + " PNG SHA-256=" + digest)
        }
    }
}
