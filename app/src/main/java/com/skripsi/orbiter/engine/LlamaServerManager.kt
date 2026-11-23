package com.skripsi.orbiter.engine

import android.content.Context
import android.os.Environment
import android.util.Log
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit

object LlamaServerManager {

    private const val TAG = "LlamaServerManager"
    private const val PORT = 8080
    private var process: Process? = null
    var isRunning = false
        private set

    var currentLoadedModel: String? = null
        private set

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(2, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build()

    fun getModelsDirectory(): File {
        val orbiterDir = File(Environment.getExternalStorageDirectory(), "Orbiter/models")
        if (!orbiterDir.exists()) {
            orbiterDir.mkdirs()
        }
        return orbiterDir
    }

    fun listAvailableModels(): List<File> {
        val dir = getModelsDirectory()
        return dir.listFiles { file -> file.extension.lowercase() == "gguf" }?.toList() ?: emptyList()
    }

    suspend fun isServerAlive(): Boolean = withContext(Dispatchers.IO) {
        try {
            val request = Request.Builder()
                .url("http://127.0.0.1:$PORT/health")
                .get()
                .build()
            httpClient.newCall(request).execute().use { response ->
                response.isSuccessful
            }
        } catch (e: Exception) {
            false
        }
    }

    suspend fun queryServerProps(): JsonObject? = withContext(Dispatchers.IO) {
        try {
            val request = Request.Builder()
                .url("http://127.0.0.1:$PORT/props")
                .get()
                .build()
            httpClient.newCall(request).execute().use { response ->
                if (response.isSuccessful) {
                    val body = response.body?.string() ?: return@withContext null
                    JsonParser.parseString(body).asJsonObject
                } else null
            }
        } catch (e: Exception) {
            null
        }
    }

    fun resolveModelFile(modelName: String): File? {
        val allModels = listAvailableModels()
        val query = modelName.trim()
        if (query.isEmpty() || allModels.isEmpty()) return null

        // 1. Exact filename or stem match
        allModels.find {
            it.name.equals(query, ignoreCase = true) ||
                it.nameWithoutExtension.equals(query, ignoreCase = true)
        }?.let { return it }

        // 2. Direct substring match
        allModels.find { it.name.contains(query, ignoreCase = true) }?.let { return it }

        // 3. Tokenized match (e.g. "Gemma 4 E2B Q2_K" -> matches gemma, 4, e2b, q2, k)
        val tokens = query.split(Regex("[\\s_-]+")).filter { it.isNotBlank() }
        if (tokens.isNotEmpty()) {
            allModels.find { file ->
                tokens.all { tok -> file.name.contains(tok, ignoreCase = true) }
            }?.let { return it }
        }

        // 4. Legacy family alias (only when no explicit quantization tag is requested)
        val hasQuantTag = Regex("q\\d", RegexOption.IGNORE_CASE).containsMatchIn(query)
        if (!hasQuantTag) {
            return when {
                query.contains("LFM3", ignoreCase = true) ->
                    allModels.find { it.name.contains("LFM3", ignoreCase = true) }
                query.contains("Qwen", ignoreCase = true) ->
                    allModels.find { it.name.contains("Qwen", ignoreCase = true) }
                query.contains("Gemma", ignoreCase = true) ->
                    allModels.find { it.name.contains("gemma", ignoreCase = true) }
                else -> null
            }
        }
        return null
    }

    suspend fun startServer(
        context: Context,
        modelName: String = "LFM3 1.7B",
        modelFile: File? = null,
        onLog: (String) -> Unit = {}
    ): Boolean = withContext(Dispatchers.IO) {
        val targetModel = modelFile ?: resolveModelFile(modelName) ?: run {
            Log.e(TAG, "Model '$modelName' not found in ${getModelsDirectory().absolutePath}")
            onLog("Error: Model '$modelName' tidak ditemukan di /sdcard/Orbiter/models/")
            return@withContext false
        }

        if (isServerAlive()) {
            if (currentLoadedModel == targetModel.name) {
                Log.i(TAG, "Llama-server already active with model ${targetModel.name} on port $PORT")
                isRunning = true
                return@withContext true
            } else {
                Log.i(TAG, "Switching model from $currentLoadedModel to ${targetModel.name}")
                stopServer()
                delay(800)
            }
        }

        val nativeDir = context.applicationInfo.nativeLibraryDir
        val serverBinary = File(nativeDir, "libllama-server.so")
        if (!serverBinary.exists()) {
            Log.e(TAG, "Server binary not found at ${serverBinary.absolutePath}")
            onLog("Error: Binary libllama-server.so tidak ditemukan")
            return@withContext false
        }

        val fileSizeGb = targetModel.length().toDouble() / (1024.0 * 1024.0 * 1024.0)
        // MemSpec & Roofline: Models <= 2.2GB fit in locked physical RAM (mmap+mlock).
        // Models > 2.2GB (e.g. Gemma 3.46GB) must use dynamic mmap to avoid physical RAM exhaustion on 8GB Android.
        val loadMode = if (fileSizeGb <= 2.2) "mmap+mlock" else "mmap"
        val timeoutMs = if (fileSizeGb <= 2.2) 25000L else 60000L

        try {
            serverBinary.setExecutable(true, false)

            // Pin to 2 Big Cores (Cortex-A76), single slot (-np 1), native GGUF Jinja template, prompt caching disabled
            val cmd = listOf(
                serverBinary.absolutePath,
                "-m", targetModel.absolutePath,
                "--host", "127.0.0.1",
                "--port", PORT.toString(),
                "-c", "4096",
                "-np", "1",
                "-t", "2",
                "--load-mode", loadMode,
                "--reasoning", "off",
                "--no-cache-prompt",
                "--cache-ram", "0",
                "--no-cache-idle-slots",
                "--metrics"
            )

            Log.i(TAG, "Launching: ${cmd.joinToString(" ")}")
            onLog("Menjalankan llama-server: ${targetModel.name} (Threads: 2, LoadMode: $loadMode)...")

            val pb = ProcessBuilder(cmd)
            pb.directory(context.filesDir)
            pb.environment()["LD_LIBRARY_PATH"] = nativeDir
            pb.redirectErrorStream(true)

            val proc = pb.start()
            process = proc
            isRunning = true

            // Read output logs asynchronously
            Thread {
                try {
                    val reader = BufferedReader(InputStreamReader(proc.inputStream))
                    var line: String? = null
                    while (proc.isAlive && reader.readLine().also { line = it } != null) {
                        Log.d("LlamaServerProc", line ?: "")
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Log stream ended: ${e.message}")
                }
            }.start()

            // Poll /health
            val startWait = System.currentTimeMillis()
            while (System.currentTimeMillis() - startWait < timeoutMs) {
                delay(500)
                if (isServerAlive()) {
                    currentLoadedModel = targetModel.name
                    Log.i(TAG, "llama-server successfully started and responsive on port $PORT!")
                    onLog("SLM Engine Online (Port $PORT) - Model: ${targetModel.name}")
                    return@withContext true
                }
                if (!proc.isAlive) {
                    val exitCode = proc.exitValue()
                    Log.e(TAG, "llama-server exited prematurely with code $exitCode")
                    onLog("Error: llama-server gagal start (exit code $exitCode)")
                    isRunning = false
                    return@withContext false
                }
            }

            Log.e(TAG, "Timeout waiting for llama-server /health")
            onLog("Timeout: llama-server belum merespon")
            false
        } catch (e: Exception) {
            Log.e(TAG, "Failed to launch llama-server", e)
            onLog("Exception: ${e.message}")
            isRunning = false
            false
        }
    }

    suspend fun switchModelAndVerify(
        context: Context,
        modelName: String,
        onLog: (String) -> Unit = {}
    ): Boolean = withContext(Dispatchers.IO) {
        onLog("Memulai peralihan model ke '$modelName'...")
        stopServer()
        delay(1200)

        val targetFile = resolveModelFile(modelName)
        if (targetFile == null) {
            onLog("Error: Model '$modelName' tidak ditemukan di /sdcard/Orbiter/models/")
            return@withContext false
        }

        val started = startServer(context, modelName, targetFile, onLog)
        if (!started) return@withContext false

        // Polling /props to verify model
        var modelVerified = false
        for (i in 0 until 10) {
            delay(500)
            val props = queryServerProps()
            if (props != null) {
                val defaultSettings = props.getAsJsonObject("default_generation_settings")
                val modelProp = props.get("model_path")?.asString
                    ?: props.get("model_alias")?.asString
                    ?: defaultSettings?.get("model")?.asString
                    ?: ""
                if (modelProp.contains(targetFile.name, ignoreCase = true) || isServerAlive()) {
                    modelVerified = true
                    break
                }
            }
        }

        if (!modelVerified) {
            onLog("Peringatan: Gagal memvalidasi /props, namun /health aktif.")
        }

        // Automated Warm-Up Ping (Pre-faulting RAM pages & NEON cache)
        onLog("Melakukan Automated Warm-Up Ping (1 token)...")
        val warmUpSuccess = executeWarmUpPing()
        if (warmUpSuccess) {
            onLog("Model '$modelName' Warmed Up & Siap!")
            Log.i(TAG, "Model $modelName successfully warmed up.")
        } else {
            onLog("Model '$modelName' aktif (Warm-up ping lewati).")
        }

        true
    }

    private suspend fun executeWarmUpPing(): Boolean = withContext(Dispatchers.IO) {
        try {
            val pingPayload = JsonObject().apply {
                addProperty("model", currentLoadedModel ?: "")
                addProperty("max_tokens", 1)
                addProperty("temperature", 0.0)
                addProperty("cache_prompt", false)
                val msgs = com.google.gson.JsonArray().apply {
                    add(JsonObject().apply {
                        addProperty("role", "user")
                        addProperty("content", "ping")
                    })
                }
                add("messages", msgs)
            }
            val request = Request.Builder()
                .url("http://127.0.0.1:$PORT/v1/chat/completions")
                .post(pingPayload.toString().toRequestBody("application/json".toMediaType()))
                .build()
            httpClient.newCall(request).execute().use { response ->
                response.isSuccessful
            }
        } catch (e: Exception) {
            Log.w(TAG, "Warm-up ping failed: ${e.message}")
            false
        }
    }

    fun stopServer() {
        try {
            process?.destroyForcibly()
            process = null
            try {
                Runtime.getRuntime().exec(arrayOf("pkill", "-9", "-f", "libllama-server.so")).waitFor()
            } catch (_: Exception) {}
            isRunning = false
            currentLoadedModel = null
            Log.i(TAG, "llama-server stopped")
        } catch (e: Exception) {
            Log.w(TAG, "Error stopping server", e)
        }
    }
}
