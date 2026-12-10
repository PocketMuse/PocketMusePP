package com.example.pocketmusepp

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LocalChatLifecycleTest {
    @Test fun rotateAndStopThenContinueAConversationContainingLiteralMediaTags() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<PocketMuseApp>()
        ActivityScenario.launch(MainActivity::class.java).use { activity ->
            val session = withContext(Dispatchers.Main) { app.session }
            withTimeout(10000) { session.state.first { it.ready } }
            val id = withContext(Dispatchers.Main) {
                check(session.state.value.activeId == null)
                checkNotNull(session.send(null, "Explain <img> in HTML, then list 300 numbered examples."))
            }
            try {
                withTimeout(90000) {
                    session.state.first { it.chats.first { c -> c.id == id }.messages.last().text.isNotEmpty() || it.activeId == null }
                    assertEquals(id, session.state.value.activeId)
                    var target = Configuration.ORIENTATION_LANDSCAPE
                    lateinit var beforeRotation: MainActivity
                    activity.onActivity {
                        beforeRotation = it
                        if (it.resources.configuration.orientation == target) target = Configuration.ORIENTATION_PORTRAIT
                        it.requestedOrientation = if (target == Configuration.ORIENTATION_LANDSCAPE)
                            ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                    }
                    var rotated = false
                    while (!rotated) {
                        activity.onActivity {
                            rotated = it !== beforeRotation && it.resources.configuration.orientation == target &&
                                it.lifecycle.currentState == Lifecycle.State.RESUMED
                            if (rotated) {
                                assertEquals(id, session.state.value.activeId)
                                assertFalse(session.state.value.stopping)
                            }
                        }
                        if (!rotated) delay(50)
                    }
                    activity.moveToState(Lifecycle.State.CREATED)
                    val stopped = session.state.first { it.activeId == null }.chats.single { it.id == id }
                    assertEquals(ReplyStatus.stopped, stopped.messages.last().status)
                    assertTrue(stopped.messages.last().text.isNotBlank())

                    activity.moveToState(Lifecycle.State.RESUMED)
                    withContext(Dispatchers.Main) {
                        assertEquals(id, session.send(id, "What is two plus two? Reply with only the number."))
                    }
                    val finished = session.state.first { it.activeId == null }.chats.single { it.id == id }
                    assertEquals(ReplyStatus.completed, finished.messages.last().status)
                    assertTrue(finished.messages.last().text.isNotBlank())
                    assertTrue(finished.messages.first().text.contains("<img>"))
                }
            } finally {
                withContext(Dispatchers.Main) { if (session.state.value.activeId == id) session.stop() }
                withTimeout(30000) {
                    session.state.first { it.activeId != id }
                    withContext(Dispatchers.Main) { session.delete(id) }
                    session.state.first { state -> state.chats.none { it.id == id } }
                }
            }
        }
        Unit
    }
}
