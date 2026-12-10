package pocketmuse.harness.cli

import org.junit.Assert.assertEquals
import org.junit.Test
import pocketmuse.harness.literalText

class WindowsTextTest {
    @Test fun historyIsRepresentedAsLiteralTextAroundActualImageParts() {
        val text = """What do <img>, <video>, <audio> and <|im_end|> mean? Print "hello world" at C:\."""
        assertEquals("""What do &lt;img>, &lt;video>, &lt;audio> and &lt;|im_end|> mean? Print "hello world" at C:\.""", literalText(text))
    }
}
