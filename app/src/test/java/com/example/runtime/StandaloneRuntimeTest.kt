package com.example.runtime

import android.content.Context
import org.robolectric.RuntimeEnvironment
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class StandaloneRuntimeTest {
    private val context: Context = RuntimeEnvironment.getApplication()

    @Test
    fun createsPrivateRuntimeDirectories() {
        val runtime = StandaloneRuntime(context)
        assertTrue(runtime.root.isDirectory)
        assertTrue(runtime.voice.isDirectory)
        assertTrue(runtime.stt.isDirectory)
        assertTrue(runtime.tts.isDirectory)
        assertTrue(runtime.wakeword.isDirectory)
        assertTrue(runtime.vad.isDirectory)
        assertTrue(runtime.vision.isDirectory)
        assertTrue(runtime.models.isDirectory)
        assertTrue(runtime.terminal.isDirectory)
    }

    @Test
    fun rejectsPathTraversal() {
        val runtime = StandaloneRuntime(context)
        try {
            runtime.resolve("../outside")
            fail("Expected path traversal to be rejected")
        } catch (_: IllegalArgumentException) {
            // Expected: all runtime-managed paths must remain inside files/jarvis.
        }
    }
}
