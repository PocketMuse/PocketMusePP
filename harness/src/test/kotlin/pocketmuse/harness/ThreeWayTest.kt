package pocketmuse.harness

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import pocketmuse.harness.cli.profile

class ThreeWayTest {
    private val source = byteArrayOf(7)
    private fun conversation(latest: ByteArray? = source) = Conversation(123u).also { c ->
        fun add(prompt: String, data: ImageData) = c.append(ImageMessage(
            ImageMetadata(c.nextMessageId(),"private model",prompt,c.seed,8,null,Mode.Txt2Img), data))
        add("old prompt", ImageData { error("Read older pixels") })
        add("latest private prompt", ImageData { latest })
    }

    private val unused = object : ImageEngine {
        override val modelId = "test"
        override suspend fun generate(request: ImageRequest, stop: StopSignal, report: suspend (ImageUpdate) -> Unit): ImageData =
            throw AssertionError("Unexpected image inference")
    }

    @Test fun editAblationSeparatesOnlyFieldPresentation() {
        val latest = conversation().latestImage
        val history = listOf(TextMessage(Role.User,"earlier"),TextMessage(Role.Assistant,"Which one?"),
            TextMessage(Role.User,"Change only its color."))
        fun context(name: String) = imagePlannerContext(history,Mode.Img2Img,latest,ExecutionPolicy(),profile(name).separateEditFields)
        val u = context("U")
        val v = context("V")
        assertEquals(u.copy(turns=v.turns),v)
        assertEquals(history.take(2),u.turns.take(2))
        assertEquals(history.take(2),v.turns.dropLast(1))
        assertEquals(history.last(),u.turns.last())
        assertEquals(Role.Assistant,u.turns[2].role)
        assertTrue(u.turns[2].text.contains("latest private prompt"))
        val fields = kotlinx.serialization.json.Json.parseToJsonElement(v.turns.last().text)
        assertEquals(kotlinx.serialization.json.Json.parseToJsonElement(
            """{"previous_visual_prompt":"latest private prompt","previous_steps":8,"current_edit_request":"Change only its color."}"""), fields)
    }

    @Test fun textAblationRemovesOnlyTheAttachment() = runBlocking {
        val observed = mutableListOf<Context>()
        for (name in listOf("U","U-text")) {
            val h = ChatHarness(LanguageEngine { ctx,_ ->
                if (ctx.stage == Stage.Router) Reply("CHAT",Finish.Stop)
                else { observed += ctx; Reply("Answer",Finish.Stop) }
            },unused,config = profile(name))
            assertEquals(Completed,h.execute(conversation(),"describe").toList().last())
        }
        assertSame(source,observed.first().image)
        assertEquals(observed.first().copy(image=null),observed.last())
    }

    @Test fun chatCanExplainMathSymbols() {
        assertNull(ToolCallParser.parse("The less-than sign is <", rejectPartialTags = true))
    }

    @Test fun chatUsesOnlyLatestReadableImageAndNoTools() = runBlocking {
        for (name in listOf("U", "U-text", "V")) for (bytes in listOf(source, null)) {
            val c = conversation(bytes)
            val stages = mutableListOf<Stage>()
            val h = ChatHarness(LanguageEngine { ctx, _ ->
                stages += ctx.stage
                assertTrue(ctx.tools.isEmpty())
                assertFalse(ctx.turns.toString().contains("private prompt"))
                if (ctx.stage == Stage.Router) {
                    assertNull(ctx.image)
                    assertEquals(32,ctx.limit)
                    Reply("CHAT",Finish.Stop)
                } else {
                    assertEquals(2048,ctx.limit)
                    assertSame(if (name == "U-text") null else bytes,ctx.image)
                    Reply("Answer",Finish.Stop)
                }
            },unused,config = profile(name))
            assertEquals(Completed,h.execute(c,"Question").toList().last())
            assertEquals(listOf(Stage.Router,Stage.Multimodal),stages)
            assertEquals(listOf("Question","Answer"),c.history.filterIsInstance<TextMessage>().map { it.text })
        }
    }

    @Test fun plannersCanDeclineAndMalformedCallsNeverBecomeChat() = runBlocking {
        for (label in listOf("GENERATE","EDIT","CHAT")) for (out in listOf("Which subject?", "<tool_call>", "<tool_call", "<function=edit_image>", "Which? <tool_ca")) {
            val c = conversation()
            val before = c.latestImage
            val h = ChatHarness(LanguageEngine { ctx,_ ->
                if (ctx.stage == Stage.Router) Reply(label,Finish.Stop) else {
                    if (label != "CHAT") {
                        assertNull(ctx.image)
                        assertEquals(1,ctx.tools.size)
                        assertEquals(label == "EDIT",ctx.turns.toString().contains("latest private prompt"))
                    }
                    Reply(out,Finish.Stop)
                }
            },unused,config = profile("V"))
            val events = h.execute(c,"Request").toList()
            if (out == "Which subject?") assertEquals(listOf(RequestStarted,TextDelta(out),Completed),events)
            else assertTrue(out,events.last() is Failed)
            assertSame(before,c.latestImage)
        }
    }

    @Test fun validToolOutputFromMultimodalResponderIsNotPublishedOrExecuted() = runBlocking {
        val c = conversation()
        val h = ChatHarness(LanguageEngine { ctx,_ ->
            assertTrue(ctx.tools.isEmpty())
            Reply(if (ctx.stage == Stage.Router) "CHAT" else
                "<tool_call><function=generate_image><parameter=prompt>blue sky</parameter><parameter=steps>4</parameter></function></tool_call>", Finish.Stop)
        },unused,config = profile("U"))
        assertEquals(listOf(RequestStarted,Failed("Unexpected responder tool call")),h.execute(c,"describe").toList())
        assertEquals(listOf("describe"),c.history.filterIsInstance<TextMessage>().map { it.text })
    }

    @Test fun missingEditSourceAndObsoleteLabelsCannotPlan() = runBlocking {
        for (label in listOf("VISION","CLARIFY","EDIT")) {
            val c = conversation(null)
            val roles = mutableListOf<Stage>()
            val h = ChatHarness(LanguageEngine { ctx,_ ->
                roles += ctx.stage
                assertTrue(ctx.tools.isEmpty())
                Reply(if (ctx.stage == Stage.Router) label else "No available image.",Finish.Stop)
            },unused,config = profile("U"))
            val events = h.execute(c,"Request").toList()
            if (label == "EDIT") assertEquals(listOf(Stage.Router,Stage.Multimodal),roles)
            else { assertEquals(listOf(Stage.Router),roles); assertTrue(events.last() is Failed) }
        }
    }

    @Test fun cancelledRouterStopsBeforeSecondCall() = runBlocking {
        val h = ChatHarness(LanguageEngine { ctx,stop ->
            assertEquals(Stage.Router,ctx.stage)
            stop.cancel()
            Reply("EDIT",Finish.Stop)
        },unused,config = profile("U"))
        assertEquals(listOf(RequestStarted,Cancelled), h.execute(conversation(),"Request").toList())
    }

    @Test fun failedGenerateAndEditInvokeOnceAndKeepLatest() = runBlocking {
        for (mode in Mode.entries) {
            val c = conversation()
            val before = c.latestImage
            var calls = 0
            val images = object : ImageEngine {
                override val modelId = "test"
                override suspend fun generate(request: ImageRequest, stop: StopSignal, report: suspend (ImageUpdate) -> Unit): ImageData {
                    calls++
                    assertSame(if (mode == Mode.Img2Img) source else null,request.source)
                    error("image failure")
                }
            }
            val h = ChatHarness(LanguageEngine { ctx,_ ->
                if (ctx.stage == Stage.Router) Reply(if (mode == Mode.Img2Img) "EDIT" else "GENERATE",Finish.Stop)
                else {
                    assertEquals(if (mode == Mode.Img2Img) Stage.Edit else Stage.Generate,ctx.stage)
                    val strength = if (mode == Mode.Img2Img) "<parameter=strength>0.9</parameter>" else ""
                    Reply("<tool_call><function=${mode.tool}><parameter=prompt>red vase</parameter><parameter=steps>4</parameter>$strength</function></tool_call>",Finish.Stop)
                }
            },images,config = profile("V"))
            assertEquals(Failed("image failure"),h.execute(c,"Request").toList().last())
            assertEquals(1,calls)
            assertSame(before,c.latestImage)
        }
    }
}
