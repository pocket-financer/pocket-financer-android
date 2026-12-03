package com.pocketfinancer.inference

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Raw JNI owner. This type is intentionally module-internal: production
 * callers must go through [SlmRuntime].
 *
 * Apart from [stop], every method is invoked from the coordinator's single
 * native lane. Native operation IDs make the one concurrent control call
 * request-scoped, so a stale cancellation cannot stop a later request.
 */
internal class LlamaEngine(
    context: Context,
    private val storage: SlmModelStorage = DefaultSlmModelStorage(context)
) {
    @Volatile
    private var modelHandle: Long = 0
    private var loadedSpec: SlmModelSpec? = null

    fun loadModel(spec: SlmModelSpec): Result<Unit> = runCatching {
        check(modelHandle == 0L) {
            "The coordinator must unload the resident model before loading another"
        }
        val handle = nativeLoadModel(
            path = spec.modelPath,
            nCtx = spec.contextSize,
            nGpuLayers = spec.gpuLayers,
            nThreads = spec.numThreads,
            hasFp16 = spec.hasFp16
        )
        check(handle != 0L) { "Failed to load model: ${spec.modelPath}" }
        modelHandle = handle
        loadedSpec = spec
    }

    /**
     * Native code rejects unload while an operation is active. The coordinator
     * treats false as a lifecycle invariant failure and never clears the handle.
     */
    fun unloadModel(): Boolean {
        val handle = modelHandle
        if (handle == 0L) {
            loadedSpec = null
            return true
        }
        if (!nativeUnloadModel(handle)) {
            return false
        }
        modelHandle = 0
        loadedSpec = null
        return true
    }

    fun inferForExtraction(
        operationId: Long,
        spec: SlmModelSpec,
        request: SlmExtractionRequest,
        afterOperationStarted: () -> Unit = {}
    ): SlmExtractionResult {
        val handle = modelHandle
        if (handle == 0L || loadedSpec != spec) {
            return SlmExtractionResult.Error("Requested model is not loaded", spec)
        }
        if (!nativeBeginOperation(handle, operationId)) {
            return SlmExtractionResult.Error("Native runtime is already busy", spec)
        }

        return try {
            afterOperationStarted()
            val renderedPrompt = applyChatTemplate(
                handle = handle,
                operationId = operationId,
                messages = request.messages
            ) ?: throw IllegalStateException("non_thinking_template_unavailable")

            if (wasStopped(handle, operationId)) {
                return SlmExtractionResult.Stopped(spec)
            }

            inferDirect(
                handle = handle,
                operationId = operationId,
                spec = spec,
                request = request,
                prompt = renderedPrompt
            )
        } catch (failure: Throwable) {
            if (wasStopped(handle, operationId)) {
                SlmExtractionResult.Stopped(spec)
            } else {
                SlmExtractionResult.Error(
                    failure.message ?: "Unknown inference error",
                    spec
                )
            }
        } finally {
            nativeEndOperation(handle, operationId)
        }
    }

    fun countTokens(
        operationId: Long,
        text: String,
        addSpecial: Boolean,
        afterOperationStarted: () -> Unit = {}
    ): Int? {
        val handle = modelHandle
        if (handle == 0L || !nativeBeginOperation(handle, operationId)) {
            return null
        }
        return try {
            afterOperationStarted()
            nativeTokenize(handle, operationId, text, addSpecial)?.size
        } finally {
            nativeEndOperation(handle, operationId)
        }
    }

    fun stop(operationId: Long): Boolean {
        val handle = modelHandle
        return handle != 0L && nativeStop(handle, operationId)
    }

    private fun inferDirect(
        handle: Long,
        operationId: Long,
        spec: SlmModelSpec,
        request: SlmExtractionRequest,
        prompt: String
    ): SlmExtractionResult {
        val answer = nativeCompletion(
            handle = handle,
            operationId = operationId,
            prompt = prompt,
            grammar = request.grammar,
            nPredict = request.answerTokens,
            temperature = 0.0f,
            stop = null,
            keepCache = false,
            callback = request.jsonCallback,
            requireJsonObjectStart = true
        )
        return extractionResult(
            handle = handle,
            operationId = operationId,
            spec = spec,
            answer = answer
        )
    }

    private fun extractionResult(
        handle: Long,
        operationId: Long,
        spec: SlmModelSpec,
        answer: String
    ): SlmExtractionResult {
        if (wasStopped(handle, operationId)) {
            return SlmExtractionResult.Stopped(spec)
        }
        if (answer.isEmpty()) {
            return SlmExtractionResult.Error("JSON decode produced empty output", spec)
        }

        val perf = getPerformanceData(handle, operationId)
        val trimmed = answer.trim()
        return if (trimmed == "null") {
            SlmExtractionResult.Null(spec, perf, SlmCacheDiagnostics())
        } else {
            SlmExtractionResult.Success(trimmed, perf, spec, SlmCacheDiagnostics())
        }
    }

    private fun applyChatTemplate(
        handle: Long,
        operationId: Long,
        messages: List<SlmChatMessage>
    ): String? {
        val json = JSONArray().apply {
            messages.forEach { message ->
                put(JSONObject().apply {
                    put("role", message.role)
                    put("content", message.content)
                })
            }
        }
        return nativeApplyChatTemplate(
            handle,
            operationId,
            json.toString(),
            true
        ).ifEmpty { null }
    }

    private fun getPerformanceData(
        handle: Long,
        operationId: Long
    ): SlmPerformanceData? {
        val json = nativeGetPerfData(handle, operationId) ?: return null
        return try {
            val value = JSONObject(json)
            if (!value.keys().hasNext()) {
                null
            } else {
                SlmPerformanceData(
                    tLoadMs = value.optLong("t_load_ms", 0),
                    tPromptEvalMs = value.optLong("t_p_eval_ms", 0),
                    tEvalMs = value.optLong("t_eval_ms", 0),
                    nTokens = value.optInt("n_tokens", 0)
                )
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun wasStopped(handle: Long, operationId: Long): Boolean =
        nativeWasStopped(handle, operationId)

    // Kept module-internal for focused storage/hash unit tests.
    fun computeSha256(input: String): String = storage.sha256(input)

    fun getModelStorageDir(): File = storage.modelDirectory

    companion object {
        init {
            try {
                System.loadLibrary("pocketfinancer_llm")
            } catch (_: UnsatisfiedLinkError) {
                // Expected in local JVM tests. Production load reports failure.
            }
        }
    }

    private external fun nativeLoadModel(
        path: String,
        nCtx: Int,
        nGpuLayers: Int,
        nThreads: Int,
        hasFp16: Boolean
    ): Long

    private external fun nativeBeginOperation(handle: Long, operationId: Long): Boolean

    private external fun nativeEndOperation(handle: Long, operationId: Long): Boolean

    private external fun nativeWasStopped(handle: Long, operationId: Long): Boolean

    private external fun nativeCompletion(
        handle: Long,
        operationId: Long,
        prompt: String,
        grammar: String?,
        nPredict: Int,
        temperature: Float,
        stop: String?,
        keepCache: Boolean,
        callback: SlmTokenCallback?,
        requireJsonObjectStart: Boolean
    ): String

    private external fun nativeApplyChatTemplate(
        handle: Long,
        operationId: Long,
        messages: String,
        addAssistantPrefix: Boolean
    ): String

    private external fun nativeGetPerfData(handle: Long, operationId: Long): String?

    private external fun nativeStop(handle: Long, operationId: Long): Boolean

    private external fun nativeUnloadModel(handle: Long): Boolean

    private external fun nativeTokenize(
        handle: Long,
        operationId: Long,
        text: String,
        addSpecial: Boolean
    ): IntArray?
}
