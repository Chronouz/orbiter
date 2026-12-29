package com.skripsi.orbiter.agent

import android.content.Context
import android.os.Environment
import android.util.Log
import com.google.gson.Gson
import com.skripsi.orbiter.client.LocalSlmClient
import com.skripsi.orbiter.engine.LlamaServerManager
import com.skripsi.orbiter.model.ActionCommand
import com.skripsi.orbiter.pruner.SatPruner
import com.skripsi.orbiter.resolver.DynamicAppResolver
import com.skripsi.orbiter.resolver.DynamicNodeResolver
import com.skripsi.orbiter.service.OrbiterAccessibilityService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.coroutines.coroutineContext

class OrbiterAgentEngine(private val context: Context) {

    private val tag = "OrbiterAgentEngine"
    private val gson = Gson()
    private val appResolver = DynamicAppResolver(context)
    private val pruner = SatPruner(includeBounds = true)
    val slmClient = LocalSlmClient()
    private val nodeResolver = DynamicNodeResolver(appResolver)
    private val safetyGuard = OrbiterSafetyGuard()

    fun abort() {
        slmClient.abortOngoingRequest()
    }

    private fun emitStructuredTelemetry(payload: Map<String, Any?>) {
        try {
            val jsonLine = gson.toJson(payload)
            Log.i("ORBITER_TELEMETRY", "METRICS_JSON: $jsonLine")
            val logsDir = File(Environment.getExternalStorageDirectory(), "Orbiter/logs")
            if (!logsDir.exists()) logsDir.mkdirs()
            File(logsDir, "orbiter_telemetry.jsonl").appendText(jsonLine + "\n")
        } catch (e: Exception) {
            Log.w(tag, "Failed to persist telemetry jsonl: ${e.message}")
        }
    }

    suspend fun executeUserIntent(
        userPrompt: String,
        selectedModel: String = "LFM3 1.7B",
        useSatPruning: Boolean = true,
        maxTurns: Int = 5,
        satMaxNodes: Int = 15,
        setOverlayVisible: (Boolean) -> Unit = {},
        onProgress: (String) -> Unit
    ): Pair<String, String> = withContext(Dispatchers.IO) {
        val totalStart = System.currentTimeMillis()
        var resolvedModelFileName = selectedModel
        Log.i(tag, "Received user intent: '$userPrompt' (model: $selectedModel, SAT: $useSatPruning)")

        try {
            coroutineContext.ensureActive()

            // 1. Resolve exact model / quantization file and ensure llama-server is serving it
            val targetFile = LlamaServerManager.resolveModelFile(selectedModel)
            if (targetFile == null) {
                val dur = System.currentTimeMillis() - totalStart
                emitStructuredTelemetry(
                    mapOf(
                        "timestamp_ms" to System.currentTimeMillis(),
                        "model_requested" to selectedModel,
                        "model_file" to null,
                        "use_sat" to useSatPruning,
                        "prompt" to userPrompt,
                        "turns" to 0,
                        "is_task_complete" to false,
                        "status" to "MODEL_NOT_FOUND",
                        "total_duration_ms" to dur
                    )
                )
                return@withContext Pair(
                    "Model '$selectedModel' tidak ditemukan di /sdcard/Orbiter/models/.",
                    "Status: MODEL_NOT_FOUND"
                )
            }
            resolvedModelFileName = targetFile.name

            if (!LlamaServerManager.isServerAlive() || LlamaServerManager.currentLoadedModel != targetFile.name) {
                onProgress("Menyalakan engine SLM on-device (${targetFile.name})...")
                val started = LlamaServerManager.startServer(context, modelName = selectedModel, modelFile = targetFile) { log -> onProgress(log) }
                if (!started) {
                    val dur = System.currentTimeMillis() - totalStart
                    emitStructuredTelemetry(
                        mapOf(
                            "timestamp_ms" to System.currentTimeMillis(),
                            "model_requested" to selectedModel,
                            "model_file" to resolvedModelFileName,
                            "use_sat" to useSatPruning,
                            "prompt" to userPrompt,
                            "turns" to 0,
                            "is_task_complete" to false,
                            "status" to "SERVER_START_FAILED",
                            "total_duration_ms" to dur
                        )
                    )
                    return@withContext Pair(
                        "Gagal memulai SLM Engine lokal di HP untuk ${targetFile.name}.",
                        "Status: Engine Offline"
                    )
                }
            }

            coroutineContext.ensureActive()

            val a11y = OrbiterAccessibilityService.instance
            if (a11y == null) {
                val dur = System.currentTimeMillis() - totalStart
                emitStructuredTelemetry(
                    mapOf(
                        "timestamp_ms" to System.currentTimeMillis(),
                        "model_requested" to selectedModel,
                        "model_file" to resolvedModelFileName,
                        "use_sat" to useSatPruning,
                        "prompt" to userPrompt,
                        "turns" to 0,
                        "is_task_complete" to false,
                        "status" to "A11Y_OFFLINE",
                        "total_duration_ms" to dur
                    )
                )
                return@withContext Pair(
                    "Layanan Aksesibilitas Orbiter belum aktif. Mohon aktifkan di Pengaturan Aksesibilitas Android.",
                    "Status: Aksesibilitas Nonaktif"
                )
            }

            // 2. Autonomous Multi-Turn ReAct Cycle (driven 100% by neural model decisions)
            val turnCap = maxTurns.coerceIn(1, 10)
            var currentTurn = 0
            var isTaskComplete = false
            var lastAction: String? = null
            var lastTarget: String? = null
            var lastErrorStatus: String? = null
            val turnSummaries = mutableListOf<String>()
            val historyLogs = mutableListOf<String>()
            val turnDetails = mutableListOf<Map<String, Any?>>()
            var totalPromptTokens = 0
            var totalCompletionTokens = 0
            var totalPruneMs = 0L
            var totalRawNodes = 0
            var totalPrunedNodes = 0
            var totalRawChars = 0
            var totalPrunedChars = 0
            var totalCacheN = 0
            val ttftList = mutableListOf<Long>()
            val tpotList = mutableListOf<Double>()
            val tpsList = mutableListOf<Double>()

            while (currentTurn < turnCap && !isTaskComplete) {
                coroutineContext.ensureActive()
                currentTurn++
                onProgress("Turn $currentTurn/$turnCap: Mengamati layar...")

                // A. Capture Active Window Hierarchy
                var rootNode = a11y.getCurrentRootNode()
                if (rootNode == null) {
                    delay(300)
                    coroutineContext.ensureActive()
                    rootNode = a11y.getCurrentRootNode()
                }

                // B. Serialize RAW vs SAT-Pruned UI Tree
                val pruneResult = pruner.pruneTree(rootNode, maxNodes = satMaxNodes)
                val screenJson = if (useSatPruning) pruneResult.compactJson else pruneResult.rawJson
                val interactiveNodes = pruneResult.interactiveNodes
                val rawNodes = maxOf(1, pruneResult.totalRawNodes)
                val prunedNodes = pruneResult.totalPrunedNodes
                val rawChars = pruneResult.rawJson.length
                val prunedChars = pruneResult.compactJson.length
                val sentChars = screenJson.length
                totalPruneMs += pruneResult.pruneOverheadMs
                totalRawNodes += pruneResult.totalRawNodes
                totalPrunedNodes += prunedNodes
                totalRawChars += rawChars
                totalPrunedChars += prunedChars
                val compressionPercent = 100f * (1f - (prunedNodes.toFloat() / rawNodes.toFloat()))

                Log.d(tag, "Turn $currentTurn SAT=$useSatPruning: nodes $rawNodes -> $prunedNodes (${"%.1f".format(compressionPercent)}%), chars raw=$rawChars sat=$prunedChars, pruneMs=${pruneResult.pruneOverheadMs}")

                val currentPkg = rootNode?.packageName?.toString() ?: ""

                coroutineContext.ensureActive()

                // C. Neural Model Inference (No keyword bypass)
                onProgress("Turn $currentTurn/$turnCap: Model $resolvedModelFileName sedang menalar...")
                val slmResult = slmClient.inferAction(
                    userGoal = userPrompt,
                    currentApp = currentPkg,
                    prunedJson = screenJson,
                    interactiveNodes = interactiveNodes,
                    selectedModel = selectedModel,
                    history = historyLogs
                )

                coroutineContext.ensureActive()

                totalPromptTokens += slmResult.promptTokens
                totalCompletionTokens += slmResult.completionTokens
                totalCacheN += slmResult.cacheN
                if (slmResult.ttftMs > 0) ttftList.add(slmResult.ttftMs)
                if (slmResult.tpotMs > 0.0) tpotList.add(slmResult.tpotMs)
                if (slmResult.tps > 0.0) tpsList.add(slmResult.tps)
                val command = slmResult.command

                Log.i(tag, "Turn $currentTurn SLM Output: action=${command.action}, target=${command.elementId ?: command.targetPackage}, thought=${command.thought}")

                // D. Check for Completion or Error
                if (command.action == "done") {
                    isTaskComplete = true
                    turnSummaries.add("Turn $currentTurn: Tugas selesai (${command.thought ?: "Target tercapai"})")
                    turnDetails.add(
                        mapOf(
                            "turn" to currentTurn,
                            "app" to currentPkg,
                            "action" to command.action,
                            "target" to (command.elementId ?: command.targetPackage),
                            "exec_ok" to true,
                            "raw_nodes" to pruneResult.totalRawNodes,
                            "pruned_nodes" to prunedNodes,
                            "raw_chars" to rawChars,
                            "pruned_chars" to prunedChars,
                            "sent_chars" to sentChars,
                            "prune_ms" to pruneResult.pruneOverheadMs,
                            "ttft_ms" to slmResult.ttftMs,
                            "tpot_ms" to slmResult.tpotMs,
                            "tps" to slmResult.tps,
                            "prompt_ms" to slmResult.promptMs,
                            "predicted_ms" to slmResult.predictedMs,
                            "prompt_tokens" to slmResult.promptTokens,
                            "completion_tokens" to slmResult.completionTokens,
                            "cache_n" to slmResult.cacheN,
                            "total_turn_ms" to slmResult.totalTimeMs,
                            "error_status" to null,
                            "raw_output" to slmResult.rawOutput
                        )
                    )
                    break
                }

                if (command.action == "error") {
                    lastErrorStatus = slmResult.errorStatus ?: "SLM_ERROR"
                    turnSummaries.add("Turn $currentTurn: Error ($lastErrorStatus) - ${command.thought}")
                    turnDetails.add(
                        mapOf(
                            "turn" to currentTurn,
                            "app" to currentPkg,
                            "action" to command.action,
                            "target" to null,
                            "exec_ok" to false,
                            "raw_nodes" to pruneResult.totalRawNodes,
                            "pruned_nodes" to prunedNodes,
                            "raw_chars" to rawChars,
                            "pruned_chars" to prunedChars,
                            "sent_chars" to sentChars,
                            "prune_ms" to pruneResult.pruneOverheadMs,
                            "ttft_ms" to slmResult.ttftMs,
                            "tpot_ms" to slmResult.tpotMs,
                            "tps" to slmResult.tps,
                            "prompt_ms" to slmResult.promptMs,
                            "predicted_ms" to slmResult.predictedMs,
                            "prompt_tokens" to slmResult.promptTokens,
                            "completion_tokens" to slmResult.completionTokens,
                            "cache_n" to slmResult.cacheN,
                            "total_turn_ms" to slmResult.totalTimeMs,
                            "error_status" to lastErrorStatus,
                            "raw_output" to slmResult.rawOutput
                        )
                    )
                    break
                }

                // E. Validate with Safety Sandbox (catching SecurityException explicitly preserves turn telemetry)
                val validated = try {
                    safetyGuard.validate(command, currentPkg)
                } catch (secEx: SecurityException) {
                    lastErrorStatus = "SAFETY_BLOCKED"
                    Log.w(tag, "Turn $currentTurn blocked by safety guardrail: ${secEx.message}")
                    turnSummaries.add("Turn $currentTurn [SAFETY_BLOCKED]: ${secEx.message}")
                    turnDetails.add(
                        mapOf(
                            "turn" to currentTurn,
                            "app" to currentPkg,
                            "action" to command.action,
                            "target" to (command.elementId ?: command.targetPackage),
                            "exec_ok" to false,
                            "raw_nodes" to pruneResult.totalRawNodes,
                            "pruned_nodes" to prunedNodes,
                            "raw_chars" to rawChars,
                            "pruned_chars" to prunedChars,
                            "sent_chars" to sentChars,
                            "prune_ms" to pruneResult.pruneOverheadMs,
                            "ttft_ms" to slmResult.ttftMs,
                            "tpot_ms" to slmResult.tpotMs,
                            "tps" to slmResult.tps,
                            "prompt_ms" to slmResult.promptMs,
                            "predicted_ms" to slmResult.predictedMs,
                            "prompt_tokens" to slmResult.promptTokens,
                            "completion_tokens" to slmResult.completionTokens,
                            "cache_n" to slmResult.cacheN,
                            "total_turn_ms" to slmResult.totalTimeMs,
                            "error_status" to "SAFETY_BLOCKED",
                            "raw_output" to slmResult.rawOutput
                        )
                    )
                    break
                }

                // Convergence check: If agent repeats identical action & target, state has converged (AppAgent / Mobile-Agent)
                val currentTarget = validated.elementId ?: validated.targetPackage
                if (currentTurn > 1 && validated.action == lastAction && currentTarget == lastTarget) {
                    Log.i(tag, "Goal convergence detected: '${validated.action}' on '$currentTarget' already executed. Marking done.")
                    isTaskComplete = true
                    turnSummaries.add("Turn $currentTurn: Tugas selesai (Target tercapai)")
                    turnDetails.add(
                        mapOf(
                            "turn" to currentTurn,
                            "app" to currentPkg,
                            "action" to validated.action,
                            "target" to currentTarget,
                            "exec_ok" to true,
                            "raw_nodes" to pruneResult.totalRawNodes,
                            "pruned_nodes" to prunedNodes,
                            "raw_chars" to rawChars,
                            "pruned_chars" to prunedChars,
                            "sent_chars" to sentChars,
                            "prune_ms" to pruneResult.pruneOverheadMs,
                            "ttft_ms" to slmResult.ttftMs,
                            "tpot_ms" to slmResult.tpotMs,
                            "tps" to slmResult.tps,
                            "prompt_ms" to slmResult.promptMs,
                            "predicted_ms" to slmResult.predictedMs,
                            "prompt_tokens" to slmResult.promptTokens,
                            "completion_tokens" to slmResult.completionTokens,
                            "cache_n" to slmResult.cacheN,
                            "total_turn_ms" to slmResult.totalTimeMs,
                            "error_status" to null,
                            "raw_output" to slmResult.rawOutput
                        )
                    )
                    break
                }
                lastAction = validated.action
                lastTarget = currentTarget

                coroutineContext.ensureActive()

                // F. Execute Physical Action
                val displayAction = validated.action.uppercase()
                val displayTarget = validated.elementId ?: validated.targetPackage ?: ""
                onProgress("Turn $currentTurn/$turnCap: Mengeksekusi $displayAction $displayTarget...")

                val (execSuccess, execMsg) = nodeResolver.resolveAndExecute(
                    command = validated,
                    a11yService = a11y,
                    setOverlayVisible = setOverlayVisible,
                    onProgress = onProgress
                )

                coroutineContext.ensureActive()

                turnSummaries.add("Turn $currentTurn [${validated.action}]: $execMsg")
                val statusTag = if (execSuccess) "ok" else "failed"
                historyLogs.add("Turn $currentTurn: ${validated.action} ${validated.elementId ?: validated.targetPackage ?: ""} -> $statusTag")
                turnDetails.add(
                    mapOf(
                        "turn" to currentTurn,
                        "app" to currentPkg,
                        "action" to validated.action,
                        "target" to currentTarget,
                        "exec_ok" to execSuccess,
                        "raw_nodes" to pruneResult.totalRawNodes,
                        "pruned_nodes" to prunedNodes,
                        "raw_chars" to rawChars,
                        "pruned_chars" to prunedChars,
                        "sent_chars" to sentChars,
                        "prune_ms" to pruneResult.pruneOverheadMs,
                        "ttft_ms" to slmResult.ttftMs,
                        "tpot_ms" to slmResult.tpotMs,
                        "tps" to slmResult.tps,
                        "prompt_ms" to slmResult.promptMs,
                        "predicted_ms" to slmResult.predictedMs,
                        "prompt_tokens" to slmResult.promptTokens,
                        "completion_tokens" to slmResult.completionTokens,
                        "cache_n" to slmResult.cacheN,
                        "total_turn_ms" to slmResult.totalTimeMs,
                        "error_status" to if (execSuccess) null else "EXEC_FAILED",
                        "raw_output" to slmResult.rawOutput
                    )
                )

                if (!execSuccess) {
                    Log.w(tag, "Action execution failed at turn $currentTurn: $execMsg")
                }

                // Allow UI transition / rendering to settle before next observation
                val settleDelay = if (validated.action == "open_app") 1500L else 750L
                delay(settleDelay)
            }

            val totalDurationMs = System.currentTimeMillis() - totalStart
            val firstTtftMs = ttftList.firstOrNull() ?: 0L
            val meanTtftMs = if (ttftList.isNotEmpty()) ttftList.average() else 0.0
            val meanTpotMs = if (tpotList.isNotEmpty()) tpotList.average() else 0.0
            val meanTps = if (tpsList.isNotEmpty()) tpsList.average() else 0.0
            val runStatus = when {
                isTaskComplete -> "SUCCESS"
                lastErrorStatus != null -> lastErrorStatus
                else -> "MAX_TURNS_INCOMPLETE"
            }

            emitStructuredTelemetry(
                mapOf(
                    "timestamp_ms" to System.currentTimeMillis(),
                    "model_requested" to selectedModel,
                    "model_file" to resolvedModelFileName,
                    "use_sat" to useSatPruning,
                    "sat_max_nodes" to satMaxNodes,
                    "prompt" to userPrompt,
                    "turns" to currentTurn,
                    "is_task_complete" to isTaskComplete,
                    "status" to runStatus,
                    "raw_nodes" to totalRawNodes,
                    "pruned_nodes" to totalPrunedNodes,
                    "raw_chars" to totalRawChars,
                    "pruned_chars" to totalPrunedChars,
                    "prune_ms" to totalPruneMs,
                    "ttft_first_ms" to firstTtftMs,
                    "ttft_mean_ms" to meanTtftMs,
                    "tpot_mean_ms" to meanTpotMs,
                    "tps_mean" to meanTps,
                    "prompt_tokens" to totalPromptTokens,
                    "completion_tokens" to totalCompletionTokens,
                    "cache_n" to totalCacheN,
                    "total_duration_ms" to totalDurationMs,
                    "turn_details" to turnDetails
                )
            )

            val engineMode = "On-Device SLM (Port 8080)"
            val replyHeader = if (isTaskComplete) "Selesai secara otonom ($currentTurn turn):" else "Proses selesai ($currentTurn turn, $runStatus):"
            val replyText = "$replyHeader\n" + turnSummaries.joinToString("\n") { "• $it" }

            val telemetryText = "⚡ [$engineMode] $resolvedModelFileName | SAT=$useSatPruning | TTFT=${firstTtftMs}ms | TPS=${String.format(Locale.US, "%.2f", meanTps)} | Tokens: $totalPromptTokens in / $totalCompletionTokens out | Total: ${totalDurationMs}ms"

            Pair(replyText, telemetryText)
        } catch (e: CancellationException) {
            val dur = System.currentTimeMillis() - totalStart
            emitStructuredTelemetry(
                mapOf(
                    "timestamp_ms" to System.currentTimeMillis(),
                    "model_requested" to selectedModel,
                    "model_file" to resolvedModelFileName,
                    "use_sat" to useSatPruning,
                    "sat_max_nodes" to satMaxNodes,
                    "prompt" to userPrompt,
                    "turns" to 0,
                    "is_task_complete" to false,
                    "status" to "CANCELLED",
                    "total_duration_ms" to dur
                )
            )
            Log.w(tag, "Agent execution cancelled by user: ${e.message}")
            Pair(
                "⚠️ Instruksi dibatalkan oleh pengguna (Emergency Terminate).",
                "Status: Dibatalkan oleh Pengguna"
            )
        } catch (e: Exception) {
            val dur = System.currentTimeMillis() - totalStart
            emitStructuredTelemetry(
                mapOf(
                    "timestamp_ms" to System.currentTimeMillis(),
                    "model_requested" to selectedModel,
                    "model_file" to resolvedModelFileName,
                    "use_sat" to useSatPruning,
                    "sat_max_nodes" to satMaxNodes,
                    "prompt" to userPrompt,
                    "turns" to 0,
                    "is_task_complete" to false,
                    "status" to "EXCEPTION",
                    "error" to (e.message ?: "unknown"),
                    "total_duration_ms" to dur
                )
            )
            Log.e(tag, "Unexpected error in executeUserIntent", e)
            Pair(
                "Terjadi kesalahan saat eksekusi: ${e.message}",
                "Status: Error"
            )
        }
    }
}
