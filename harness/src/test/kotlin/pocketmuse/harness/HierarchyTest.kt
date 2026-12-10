package pocketmuse.harness

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.toList
import org.junit.Assert.*
import org.junit.Test

class HierarchyTest {
    private val unused = object : ImageEngine {
        override val modelId = "unused"
        override suspend fun generate(request: ImageRequest, stop: StopSignal, report: suspend (ImageUpdate) -> Unit): ImageData =
            throw AssertionError("Unexpected image execution")
    }

    @Test fun routerAndChatNeverReadImageOrExposeInternalTurns() = runBlocking {
        val c = Conversation()
        c.append(ImageMessage(ImageMetadata(1,"fixture","private description",c.seed,4,null,Mode.Txt2Img),
            ImageData { error("Unexpected pixel read") }))
        val roles = mutableListOf<Stage>()
        val h = ChatHarness(LanguageEngine { ctx, _ ->
            roles += ctx.stage
            assertNull(ctx.image)
            assertTrue(ctx.tools.isEmpty())
            assertFalse(ctx.turns.toString().contains("private description"))
            Reply(if (ctx.stage == Stage.Router) "CHAT" else "hello", Finish.Stop)
        }, unused, config = HarnessConfig())
        assertEquals(listOf(RequestStarted,TextDelta("hello"),Completed), h.execute(c,"hi").toList())
        assertEquals(listOf(Stage.Router,Stage.Chat),roles)
        assertEquals(listOf("hi","hello"),c.history.filterIsInstance<TextMessage>().map { it.text })
    }

    @Test fun cancelledRouterDoesNotStartHandler() = runBlocking {
        val h = ChatHarness(LanguageEngine { ctx, stop ->
            assertEquals(Stage.Router,ctx.stage)
            stop.cancel()
            Reply("GENERATE",Finish.Stop)
        }, unused, config = HarnessConfig())
        assertEquals(listOf(RequestStarted,Cancelled),h.execute(Conversation(),"draw").toList())
    }

    @Test fun invalidAndRepeatedPlansFailClosed() = runBlocking {
        val base = """{"prompt":"red sail","steps":4}"""
        val xml = "<tool_call><function=generate_image><parameter=prompt>red sail</parameter><parameter=steps>4</parameter></function></tool_call>"
        val bad = listOf(base.replace("red sail","red sail. blue water. red sail. blue water."),
            base.replace("red sail","sail boat sail boat"),base.replace("4}", "4,\"steps\":6}"),
            base.replace("4}", "\"4\"}"),base.replace("4}", "4,\"seed\":0}"),base.replace("4}", "5}"),
            base + base,"Here is a plan: $base",base.dropLast(1),xml.replace("generate_image","edit_image"),
            xml + xml,xml.replace("red sail","cat. cat."))
        for (output in bad + base) {
            val c = Conversation()
            val h = ChatHarness(LanguageEngine { ctx, _ -> if (ctx.stage == Stage.Router) Reply("GENERATE",Finish.Stop)
                else Reply(output,if (output == base) Finish.Limit else Finish.Stop) }, unused,
                config = HarnessConfig(jsonPlanner = !output.startsWith("<")))
            val events = h.execute(c,"request").toList()
            assertTrue(output,events.last() is Failed)
            assertEquals(2,events.size)
            assertEquals(1,c.history.size)
        }
    }

    @Test fun lossOfLatestPixelsNeverFallsBackOrStartsPlanner() = runBlocking {
        for (intent in listOf("EDIT","VISION")) {
            val c = Conversation()
            fun add(prompt: String, data: ImageData) = c.append(ImageMessage(
                ImageMetadata(c.nextMessageId(),"model",prompt,c.seed,4,null,Mode.Txt2Img),data))
            add("old", ImageData { error("Older pixels read") })
            add("lost", ImageData { null })
            val h = ChatHarness(LanguageEngine { ctx, _ ->
                assertTrue(ctx.tools.isEmpty())
                assertNull(ctx.image)
                if (ctx.stage == Stage.Router) Reply(intent,Finish.Stop)
                else { assertEquals(Stage.Clarify,ctx.stage); Reply("Image unavailable.",Finish.Stop) }
            },unused, config = HarnessConfig())
            val before = c.latestImage
            assertEquals(Completed,h.execute(c,"request").toList().last())
            assertSame(before,c.latestImage)
        }
    }

    @Test fun qNeverPublishesTruncatedToolMarkupAsChat() = runBlocking {
        val c = Conversation()
        val h = ChatHarness(LanguageEngine { ctx, _ ->
            Reply(if (ctx.stage == Stage.Router) "CHAT" else "Which? <tool_ca", Finish.Stop)
        }, unused, config = HarnessConfig.Q)
        val events = h.execute(c, "question").toList()
        assertTrue(events.last() is Failed)
        assertFalse(events.any { it is TextDelta })
        assertEquals(listOf(TextMessage(Role.User, "question")), c.history)
    }

    @Test fun invalidRouterNeverRunsHandler() = runBlocking {
        for (reply in listOf(Reply("GENERATE now",Finish.Stop),Reply("EDIT",Finish.Limit))) {
            val h = ChatHarness(LanguageEngine { ctx, _ -> assertEquals(Stage.Router,ctx.stage); reply },
                unused,config = HarnessConfig())
            assertTrue(h.execute(Conversation(),"request").toList().last() is Failed)
        }
    }

    @Test fun busyAcrossHandlerAndEngineFailureEmitsOneTerminal() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val done = CompletableDeferred<Unit>()
        val h = ChatHarness(LanguageEngine { ctx, _ -> if (ctx.stage == Stage.Router) Reply("CHAT",Finish.Stop)
            else { entered.complete(Unit); done.await(); error("worker failed") } },unused,config = HarnessConfig())
        val c = Conversation()
        val request = async { h.execute(c,"first").toList() }
        entered.await()
        assertEquals(listOf(Failed("Another request is running")),h.execute(c,"second").toList())
        done.complete(Unit)
        assertEquals(listOf(RequestStarted,Failed("worker failed")),request.await())
        assertEquals(listOf(TextMessage(Role.User,"first")),c.history)
    }

    @Test fun editReadsOnlyLatestAndInjectsExactSourceAfterBothLanguageCalls() = runBlocking {
        val bytes = byteArrayOf(42)
        for (json in listOf(true,false)) for (sendPixels in listOf(true,false)) {
            val c = Conversation(16u)
            val stages = mutableListOf<Stage>()
            c.append(ImageMessage(ImageMetadata(1,"sd","green orchid",c.seed,6,null,Mode.Txt2Img),ImageData { bytes }))
            val output = if (json) """{"strength":0.85,"prompt":"blue orchid","steps":6}""" else
                "<tool_call><function=edit_image><parameter=prompt>blue orchid</parameter><parameter=steps>6</parameter><parameter=strength>0.85</parameter></function></tool_call>"
            var calls = 0
            val images = object : ImageEngine {
                override val modelId = "sd"
                override suspend fun generate(request: ImageRequest,stop: StopSignal, report: suspend (ImageUpdate)->Unit): ImageData {
                    calls++
                    assertEquals(listOf(Stage.Router,Stage.Edit),stages)
                    assertSame(bytes,request.source)
                    assertEquals(c.seed,request.seed)
                    assertEquals(0.85,request.strength!!,0.0)
                    return ImageData { byteArrayOf(7) }
                }
            }
            val h = ChatHarness(LanguageEngine { ctx,_ ->
                stages += ctx.stage
                if (ctx.stage == Stage.Router) Reply("EDIT",Finish.Stop) else {
                    assertSame(if (sendPixels) bytes else null,ctx.image)
                    assertTrue(ctx.turns.any { it.text.contains("green orchid") && it.text.contains("6") })
                    assertEquals(if (json) 0 else 1,ctx.tools.size)
                    assertFalse(ctx.tools.toString().contains("generate_image"))
                    Reply(output,Finish.Stop)
                }
            },images,config = HarnessConfig(jsonPlanner=json, editPixels=sendPixels))
            assertEquals(Completed,h.execute(c,"make it blue").toList().last())
            assertEquals(1,calls)
            assertEquals(3,c.history.size)
            assertEquals("blue orchid",c.latestImage!!.metadata.prompt)
        }
    }

    @Test fun visionSeesPixelsWithoutMetadataAndCannotExecuteATool() = runBlocking {
        val bytes = byteArrayOf(10)
        val c = Conversation()
        c.append(ImageMessage(ImageMetadata(1,"model","not visual evidence",c.seed,4,null,Mode.Txt2Img),ImageData { bytes }))
        val h = ChatHarness(LanguageEngine { ctx,_ ->
            assertTrue(ctx.tools.isEmpty())
            assertFalse(ctx.turns.toString().contains("not visual evidence"))
            if (ctx.stage == Stage.Router) Reply("VISION",Finish.Stop) else {
                assertEquals(Stage.Vision,ctx.stage)
                assertSame(bytes,ctx.image)
                Reply("<tool_call><function=edit_image></function></tool_call>",Finish.Stop)
            }
        },unused,config = HarnessConfig())
        assertTrue(h.execute(c,"describe").toList().last() is Failed)
        assertEquals(2,c.history.size)
    }

    @Test fun jsonPlannerAcceptsLongStringsAndEscapesWithoutDroppingDuplicateKeys() {
        val prompt = "orchid ".repeat(1000) + "\"blue\""
        val json = kotlinx.serialization.json.JsonPrimitive(prompt).toString()
        val output = """{"steps":4,"prompt":$json}"""
        assertEquals(prompt,plannerCall(output,Mode.Txt2Img,true).args["prompt"])
        assertThrows(IllegalArgumentException::class.java) {
            plannerCall("""{"steps":4,"\u0073teps":6,"prompt":"orchid"}""",Mode.Txt2Img,true)
        }
    }
}
