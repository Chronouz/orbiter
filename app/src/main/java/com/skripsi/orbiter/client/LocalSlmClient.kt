package com.skripsi.orbiter.client

import android.util.Log
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.skripsi.orbiter.model.ActionCommand
import com.skripsi.orbiter.model.PrunedNode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.Locale
import java.util.concurrent.TimeUnit

data class SlmInferenceResult(
    val command: ActionCommand,
    val rawOutput: String,
    val ttftMs: Long,
    val tpotMs: Double,
    val tps: Double,
    val promptMs: Double,
    val predictedMs: Double,
    val totalTimeMs: Long,
    val promptTokens: Int,
    val completionTokens: Int,
    val cacheN: Int,
    val isLiveServer: Boolean,
    val errorStatus: String? = null
)

class LocalSlmClient(
    private var baseUrl: String = "http://127.0.0.1:8080/v1"
) {

    private val tag = "LocalSlmClient"
    private val gson = Gson()
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(300, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()

    @Volatile
    private var currentCall: Call? = null

    fun setBaseUrl(url: String) {
        baseUrl = url.trimEnd('/')
    }

    fun abortOngoingRequest() {
        try {
            currentCall?.cancel()
            currentCall = null
            Log.i(tag, "Ongoing HTTP inference call aborted by user.")
        } catch (e: Exception) {
            Log.w(tag, "Error aborting call: ${e.message}")
        }
    }

    suspend fun inferAction(
        userGoal: String,
        currentApp: String = "",
        prunedJson: String,
        interactiveNodes: List<PrunedNode>,
        selectedModel: String = "LFM3 1.7B",
        history: List<String> = emptyList()
    ): SlmInferenceResult = withContext(Dispatchers.IO) {
        val startTime = System.currentTimeMillis()

        // 1. Live Server Inference (100% on-device neural model reasoning)
        val liveResult = tryLiveServerInference(userGoal, currentApp, prunedJson, selectedModel, history, startTime)
        if (liveResult != null) {
            return@withContext liveResult
        }

        // 2. Strict Academic Integrity: Zero Hardcoded Fallback
        val totalTime = System.currentTimeMillis() - startTime
        Log.e(tag, "SLM inference server offline or failed at $baseUrl. Zero hardcode fallback permitted.")
        SlmInferenceResult(
            command = ActionCommand(
                action = "error",
                thought = "Model SLM on-device di port 8080 tidak merespons atau dibatalkan."
            ),
            rawOutput = "Error: SLM Server Offline / Aborted at $baseUrl",
            ttftMs = 0L,
            tpotMs = 0.0,
            tps = 0.0,
            promptMs = 0.0,
            predictedMs = 0.0,
            totalTimeMs = totalTime,
            promptTokens = 0,
            completionTokens = 0,
            cacheN = 0,
            isLiveServer = false,
            errorStatus = "SERVER_OFFLINE"
        )
    }

    private fun errorResult(
        status: String,
        message: String,
        totalTimeMs: Long,
        rawOutput: String = message,
        isLiveServer: Boolean = false
    ) = SlmInferenceResult(
        command = ActionCommand(action = "error", thought = message),
        rawOutput = rawOutput,
        ttftMs = 0L,
        tpotMs = 0.0,
        tps = 0.0,
        promptMs = 0.0,
        predictedMs = 0.0,
        totalTimeMs = totalTimeMs,
        promptTokens = 0,
        completionTokens = 0,
        cacheN = 0,
        isLiveServer = isLiveServer,
        errorStatus = status
    )

    private fun tryLiveServerInference(
        userGoal: String,
        currentApp: String,
        prunedJson: String,
        selectedModel: String,
        history: List<String>,
        startTime: Long
    ): SlmInferenceResult? {
        return try {
            val systemPrompt = """
                Android agent. Output ONLY one compact JSON object without markdown fences. Examples:
                {"thought":"open calculator","action":"open_app","target":"calculator"}
                {"thought":"open resonance","action":"open_app","target":"resonance"}
                {"thought":"open calendar","action":"open_app","target":"calendar"}
                {"thought":"open settings","action":"open_app","target":"settings"}
                {"thought":"click play","action":"click","target":"play"}
                {"thought":"click button","action":"click","target":"equal"}
                {"thought":"input number","action":"input","target":"formula","text":"12"}
                {"thought":"scroll down","action":"scroll","direction":"down"}
                {"thought":"done","action":"done"}
            """.trimIndent()

            val appLine = if (currentApp.isNotEmpty()) "App: $currentApp\n" else ""
            val historySection = if (history.isNotEmpty()) {
                "Previous Actions:\n" + history.takeLast(2).joinToString("\n") + "\n\n"
            } else ""

            val userContent = """
                Goal: $userGoal
                $appLine
                ${historySection}Screen Elements:
                $prunedJson
            """.trimIndent()

            // Streaming SSE with cache_prompt=false for accurate per-token TTFT/TPOT/TPS & cache_n telemetry
            val requestBodyJson = JsonObject().apply {
                addProperty("temperature", 0.1)
                addProperty("max_tokens", 64)
                addProperty("stream", true)
                addProperty("cache_prompt", false)
                add("stream_options", JsonObject().apply {
                    addProperty("include_usage", true)
                })
                val stopTokens = com.google.gson.JsonArray().apply {
                    add("\n\n")
                    add("}")
                }
                add("stop", stopTokens)
                val messages = com.google.gson.JsonArray().apply {
                    add(JsonObject().apply {
                        addProperty("role", "system")
                        addProperty("content", systemPrompt)
                    })
                    add(JsonObject().apply {
                        addProperty("role", "user")
                        addProperty("content", userContent)
                    })
                }
                add("messages", messages)
            }

            val request = Request.Builder()
                .url("$baseUrl/chat/completions")
                .post(requestBodyJson.toString().toRequestBody("application/json".toMediaType()))
                .build()

            val callStartNs = System.nanoTime()
            val call = client.newCall(request)
            currentCall = call

            val contentBuilder = StringBuilder()
            val reasoningBuilder = StringBuilder()
            var firstTokenMs = 0L
            var pTokens = 0
            var cTokens = 0
            var promptMs = 0.0
            var predictedMs = 0.0
            var serverTpotMs = 0.0
            var serverTps = 0.0
            var cacheN = 0

            try {
                call.execute().use { response ->
                    if (!response.isSuccessful) {
                        val errBody = response.body?.string() ?: ""
                        val totalTime = System.currentTimeMillis() - startTime
                        val status = if (errBody.contains("exceed", ignoreCase = true) ||
                            errBody.contains("context", ignoreCase = true)
                        ) "CONTEXT_OVERFLOW" else "HTTP_${response.code}"
                        Log.e(tag, "Server returned code=${response.code} ($status): $errBody")
                        return errorResult(status, "Server HTTP ${response.code}: $errBody", totalTime, errBody, isLiveServer = true)
                    }

                    val source = response.body?.source()
                        ?: return errorResult("EMPTY_BODY", "Null SSE stream body", System.currentTimeMillis() - startTime, isLiveServer = true)

                    while (true) {
                        val line = source.readUtf8Line() ?: break
                        if (!line.startsWith("data:")) continue
                        val payload = line.removePrefix("data:").trim()
                        if (payload == "[DONE]") break
                        if (payload.isEmpty()) continue

                        try {
                            val chunk = JsonParser.parseString(payload).asJsonObject
                            val choices = chunk.getAsJsonArray("choices")
                            if (choices != null && choices.size() > 0) {
                                val delta = choices[0].asJsonObject.getAsJsonObject("delta")
                                val deltaContent = delta?.get("content")?.let { if (it.isJsonNull) "" else it.asString } ?: ""
                                val deltaReasoning = delta?.get("reasoning_content")?.let { if (it.isJsonNull) "" else it.asString } ?: ""

                                if (deltaContent.isNotEmpty()) contentBuilder.append(deltaContent)
                                if (deltaReasoning.isNotEmpty()) reasoningBuilder.append(deltaReasoning)

                                if (firstTokenMs == 0L && (deltaContent.isNotEmpty() || deltaReasoning.isNotEmpty())) {
                                    firstTokenMs = maxOf(1L, (System.nanoTime() - callStartNs) / 1_000_000L)
                                }
                            }

                            chunk.getAsJsonObject("usage")?.let { usage ->
                                usage.get("prompt_tokens")?.takeIf { !it.isJsonNull }?.asInt?.let { pTokens = it }
                                usage.get("completion_tokens")?.takeIf { !it.isJsonNull }?.asInt?.let { cTokens = it }
                            }

                            chunk.getAsJsonObject("timings")?.let { timings ->
                                timings.get("prompt_n")?.takeIf { !it.isJsonNull }?.asInt?.let { if (pTokens == 0) pTokens = it }
                                timings.get("predicted_n")?.takeIf { !it.isJsonNull }?.asInt?.let { if (cTokens == 0) cTokens = it }
                                timings.get("prompt_ms")?.takeIf { !it.isJsonNull }?.asDouble?.let { promptMs = it }
                                timings.get("predicted_ms")?.takeIf { !it.isJsonNull }?.asDouble?.let { predictedMs = it }
                                timings.get("predicted_per_token_ms")?.takeIf { !it.isJsonNull }?.asDouble?.let { serverTpotMs = it }
                                timings.get("predicted_per_second")?.takeIf { !it.isJsonNull }?.asDouble?.let { serverTps = it }
                                timings.get("cache_n")?.takeIf { !it.isJsonNull }?.asInt?.let { cacheN = it }
                            }
                        } catch (parseEx: Exception) {
                            Log.w(tag, "Skipped malformed SSE chunk: ${parseEx.message}")
                        }
                    }
                }
            } finally {
                currentCall = null
            }

            val totalTime = System.currentTimeMillis() - startTime
            val content = contentBuilder.toString().trim()
            val reasoning = reasoningBuilder.toString().trim()
            val rawText = if (content.isNotEmpty()) content else reasoning
            if (rawText.isBlank()) {
                Log.e(tag, "Empty response from SLM")
                return errorResult("EMPTY_RESPONSE", "Empty response from SLM", totalTime, isLiveServer = true)
            }

            val parsedCommand = extractJsonAction(rawText)
            if (parsedCommand == null) {
                Log.e(tag, "Unparseable SLM output: $rawText")
                return errorResult("PARSE_ERROR", "Output JSON tidak valid: $rawText", totalTime, rawOutput = rawText, isLiveServer = true)
            }

            val ttft = if (firstTokenMs > 0L) firstTokenMs else if (promptMs > 0.0) kotlin.math.round(promptMs).toLong() else totalTime
            val finalTpot = when {
                serverTpotMs > 0.0 -> serverTpotMs
                cTokens > 0 && predictedMs > 0.0 -> predictedMs / cTokens.toDouble()
                cTokens > 1 && totalTime > ttft -> (totalTime - ttft).toDouble() / (cTokens - 1).toDouble()
                else -> 0.0
            }
            val finalTps = when {
                serverTps > 0.0 -> serverTps
                finalTpot > 0.0 -> 1000.0 / finalTpot
                else -> 0.0
            }

            Log.i(
                tag,
                "Live SLM Inference Successful: ${parsedCommand.action} on ${parsedCommand.elementId} " +
                    "(TTFT=${ttft}ms, TPOT=${String.format(Locale.US, "%.2f", finalTpot)}ms, TPS=${String.format(Locale.US, "%.2f", finalTps)}, " +
                    "promptMs=${String.format(Locale.US, "%.1f", promptMs)}, predMs=${String.format(Locale.US, "%.1f", predictedMs)}, " +
                    "pTokens=$pTokens, cTokens=$cTokens, cache_n=$cacheN, Total=${totalTime}ms)"
            )
            SlmInferenceResult(
                command = parsedCommand,
                rawOutput = rawText,
                ttftMs = ttft,
                tpotMs = finalTpot,
                tps = finalTps,
                promptMs = promptMs,
                predictedMs = predictedMs,
                totalTimeMs = totalTime,
                promptTokens = pTokens,
                completionTokens = cTokens,
                cacheN = cacheN,
                isLiveServer = true
            )
        } catch (e: SocketTimeoutException) {
            val totalTime = System.currentTimeMillis() - startTime
            Log.e(tag, "tryLiveServerInference timeout: ${e.message}")
            errorResult("TIMEOUT", "SLM inference timeout: ${e.message}", totalTime)
        } catch (e: IOException) {
            val totalTime = System.currentTimeMillis() - startTime
            Log.e(tag, "tryLiveServerInference IO error (LMKD/offline?): ${e.message}")
            errorResult("SERVER_OFFLINE", "Koneksi llama-server terputus: ${e.message}", totalTime)
        } catch (e: Exception) {
            val totalTime = System.currentTimeMillis() - startTime
            Log.e(tag, "tryLiveServerInference exception: ${e.message}")
            errorResult("EXCEPTION", "Inference exception: ${e.message}", totalTime)
        }
    }

    private fun extractJsonAction(raw: String): ActionCommand? {
        val noThink = if (raw.contains("</think>")) {
            raw.substringAfter("</think>").trim()
        } else raw.trim()
        val cleanRaw = noThink
            .replace(Regex("^```[a-zA-Z]*\\s*"), "")
            .replace(Regex("```\\s*$"), "")
            .trim()

        val candidates = mutableListOf<String>()
        candidates.add(cleanRaw)
        if (!cleanRaw.endsWith("}")) {
            candidates.add(cleanRaw + "}")
        }
        val prepended = if (!cleanRaw.startsWith("{")) "{$cleanRaw" else cleanRaw
        candidates.add(prepended)
        if (!prepended.endsWith("}")) {
            candidates.add(prepended + "}")
        }

        val jsonRegex = Regex("""\{[^{}]*\}?""")
        jsonRegex.findAll(cleanRaw).forEach {
            val v = it.value
            candidates.add(if (v.endsWith("}")) v else "$v}")
        }

        val broadRegex = Regex("""\{[\s\S]*?\}""")
        broadRegex.findAll(cleanRaw).forEach { candidates.add(it.value) }

        for (candidate in candidates) {
            try {
                val parsed = JsonParser.parseString(candidate).asJsonObject
                if (parsed.has("action")) {
                    val action = parsed.get("action").asString.lowercase().trim()
                    val target = when {
                        parsed.has("target") && !parsed.get("target").isJsonNull -> parsed.get("target").asString
                        parsed.has("element_id") && !parsed.get("element_id").isJsonNull -> parsed.get("element_id").asString
                        parsed.has("element") && !parsed.get("element").isJsonNull -> parsed.get("element").asString
                        else -> null
                    }
                    val text = when {
                        parsed.has("text") && !parsed.get("text").isJsonNull -> parsed.get("text").asString
                        parsed.has("input_text") && !parsed.get("input_text").isJsonNull -> parsed.get("input_text").asString
                        else -> null
                    }
                    val direction = when {
                        parsed.has("direction") && !parsed.get("direction").isJsonNull -> parsed.get("direction").asString
                        else -> null
                    }
                    val thought = when {
                        parsed.has("thought") && !parsed.get("thought").isJsonNull -> parsed.get("thought").asString
                        else -> null
                    }

                    return ActionCommand(
                        action = action,
                        elementId = target,
                        targetPackage = if (action == "open_app") target else null,
                        text = text,
                        direction = direction,
                        thought = thought
                    )
                }
            } catch (_: Exception) {}
        }
        return null
    }
}
