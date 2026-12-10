package com.example.pocketmusepp

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlinx.coroutines.*
import pocketmuse.harness.*

internal class TestGallery : GalleryStorage {
    val images = mutableMapOf<String, ByteArray>()
    override fun publish(id: String, ref: ImageRef, iterations: Int, png: ByteArray) {
        check(images.put(id, png) == null)
    }
    override fun read(id: String) = images[id]
}

class HarnessIntegrationTest {
    @Test fun qUsesOfficialTemplateWithIsolatedToolsAndRoles() {
        assertEquals(Architecture.Hierarchical, HarnessConfig.Q.architecture)
        assertEquals(RouterPrompt.ClassificationQuestion, HarnessConfig.Q.routerPrompt)
        val original = """{"jinja":{"chat_template":"official","context":{"enable_thinking":true}}}"""
        val tools = Json.parseToJsonElement("""[{"type":"function","function":{"name":"generate_image"}}]""").jsonArray
        val request = Context("system", tools, listOf(TextMessage(Role.User, "<img><|end|>")), null, Stage.Generate)
        val settings = request.sessionSettings(original)
        assertEquals("official", settings.getJSONObject("jinja").getString("chat_template"))
        fun schema(json: JSONObject) = json.getJSONObject("jinja").getJSONObject("context").getJSONArray("tools")
        assertEquals("generate_image", schema(settings).getJSONObject(0).getJSONObject("function").getString("name"))
        assertEquals(0, schema(request.copy(tools = kotlinx.serialization.json.JsonArray(emptyList())).sessionSettings(original)).length())
        assertFalse(original.contains("tools"))
        val turns = JSONArray(request.payload())
        assertEquals("system", turns.getJSONObject(0).getString("role"))
        assertEquals("user", turns.getJSONObject(1).getString("role"))
        assertEquals("&lt;img>&lt;|end|>", turns.getJSONObject(1).getString("text"))
        assertEquals(512, request.limit)
        assertEquals(Sampling.Greedy, request.sampling)
        assertEquals(listOf(Finish.Stop, Finish.Limit, Finish.Cancelled), (0..2).map(::nativeFinish))
        assertThrows(IllegalStateException::class.java) { nativeFinish(-1) }
    }

    @get:Rule val temp = TemporaryFolder()

    @Test fun seedMigrationAndLossOfTheLastImageNeverResurrectOlderPixels() {
        val gallery = TestGallery()
        val store = ConversationStore(temp.newFolder("history"), gallery)
        val chat = Conversation("old")
        store.save(chat)
        val json = File(temp.root, "history/${chat.id}/conversation.json")
        json.writeText(JSONObject(json.readText()).apply { remove("seed") }.toString())
        val migrated = store.load().chats.single()
        assertEquals(migrated.seed, store.load().chats.single().seed)
        assertTrue(JSONObject(json.readText()).has("seed"))
        fun image(id: Int): ChatMessage {
            val reply = ChatMessage("assistant", "", ReplyStatus.completed)
            val metadata = ImageMetadata(id, "7", "cat", UInt.MAX_VALUE, 4, null, Mode.Txt2Img)
            val ref = ImageRef(metadata, "DreamShaper")
            gallery.publish(reply.id, ref, 10, byteArrayOf(id.toByte()))
            return reply.copy(image = ref)
        }
        val first = image(1)
        val last = image(2)
        val complete = migrated.copy(seed = UInt.MAX_VALUE, messages = listOf(first, last,
            ChatMessage("assistant", "", ReplyStatus.failed)))
        store.save(complete)
        assertEquals(complete, store.load().chats.single())
        assertNotNull(gallery.images.remove(last.id))
        val snapshot = store.snapshot(store.load().chats.single())
        assertEquals(UInt.MAX_VALUE, snapshot.seed)
        assertEquals(2, snapshot.latestImage!!.metadata.messageId)
        assertNull(snapshot.latestImage!!.data.read())
        assertArrayEquals(byteArrayOf(1), (snapshot.history.first() as ImageMessage).data.read())
        assertNull(store.snapshot(Conversation("new")).latestImage)
        store.delete(chat.id)
        assertArrayEquals(byteArrayOf(1), gallery.read(first.id))
    }

    @Test fun interruptedChatDeletionRetainsGalleryImageOnRestart() {
        val root = temp.newFolder("conversations")
        val gallery = TestGallery()
        val store = ConversationStore(root, gallery)
        val chat = Conversation("deleted")
        store.save(chat)
        val message = ChatMessage("assistant", "").id
        gallery.images[message] = byteArrayOf(1)
        val retired = root.resolve(".deleted/${chat.id}")
        retired.parentFile!!.mkdirs()
        assertTrue(root.resolve(chat.id).renameTo(retired))
        assertTrue(store.load().chats.isEmpty())
        assertArrayEquals(byteArrayOf(1), gallery.read(message))
        assertFalse(retired.exists())
    }

    @Test fun gateWaitIsCancellableAndFailuresReleaseIt() = runBlocking {
        val gate = ComputeGate()
        val release = CompletableDeferred<Unit>()
        val worker = launch(start = CoroutineStart.UNDISPATCHED) { gate.run { release.await() } }
        val stop = StopSignal()
        val waiting = launch(start = CoroutineStart.UNDISPATCHED) { gate.run(stop) { fail("overlap") } }
        stop.cancel()
        withTimeout(2000) { waiting.join() }
        assertTrue(waiting.isCancelled)
        assertFalse(worker.isCompleted)
        release.complete(Unit)
        worker.join()
        assertTrue(runCatching { gate.run { error("JNI failure") } }.isFailure)
        assertEquals(42, gate.run { 42 })
    }
}
