package com.stillcent.ui.smsprocessing

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.stillcent.inference.DefaultDirectCandidateSelector
import com.stillcent.inference.DefaultSlmModelStorage
import com.stillcent.inference.DirectCandidateSelectorRequest
import com.stillcent.inference.SlmModelSpec
import com.stillcent.inference.SlmRuntimeCoordinator
import com.stillcent.inference.SlmRuntimeOwner
import com.stillcent.inference.SlmTokenCallback
import com.stillcent.inference.withLease
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NonThinkingModelAndroidTest {
    @Test
    fun installedThinkingCapableModelProducesDirectJsonWithoutThoughtStream() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val storage = DefaultSlmModelStorage(context)
        val modelFile = storage.modelFile("Qwen3-0.6B-Q8_0.gguf")
        assumeTrue(modelFile.isFile && modelFile.length() > 0L)
        val runtime = SlmRuntimeCoordinator(context, storage)
        val model = SlmModelSpec(
            modelId = "qwen3-0.6b",
            modelPath = modelFile.absolutePath,
            contextSize = 3072
        )
        val streamed = StringBuilder()
        val result = runtime.withLease(SlmRuntimeOwner.SETTINGS_TEST, model) { lease ->
            DefaultDirectCandidateSelector().select(
                lease,
                DirectCandidateSelectorRequest(
                    prompt = "Classify the synthetic text. Return exactly one JSON object: " +
                        "{\"decision\":\"none\"}. No explanation.",
                    candidatePayloadJson = "{\"message\":\"Hello from a synthetic test.\"}",
                    grammar = null,
                    jsonCallback = SlmTokenCallback { streamed.append(it) }
                )
            )
        }

        assertTrue(result.rawOutput?.trimStart()?.startsWith("{") == true)
        assertFalse(streamed.toString().contains("<think", ignoreCase = true))
        assertFalse(streamed.toString().contains("reasoning", ignoreCase = true))
    }
}
