package com.skripsi.orbiter.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.util.Log
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.widget.AppCompatImageButton
import androidx.core.app.NotificationCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.skripsi.orbiter.MainActivity
import com.skripsi.orbiter.R
import com.skripsi.orbiter.agent.OrbiterAgentEngine
import com.skripsi.orbiter.engine.LlamaServerManager
import com.skripsi.orbiter.receiver.OrbiterCommandReceiver
import com.skripsi.orbiter.ui.ChatAdapter
import com.skripsi.orbiter.ui.ChatMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class FloatingBubbleService : Service() {

    private val serviceScope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private lateinit var windowManager: WindowManager

    // Tri-State Overlay Views
    private lateinit var bubbleView: View
    private lateinit var cardView: View
    private lateinit var dynamicIslandView: View

    private lateinit var bubbleParams: WindowManager.LayoutParams
    private lateinit var cardParams: WindowManager.LayoutParams
    private lateinit var dynamicIslandParams: WindowManager.LayoutParams

    private lateinit var chatAdapter: ChatAdapter
    private lateinit var agentEngine: OrbiterAgentEngine

    private var isBubbleAttached = false
    private var isCardAttached = false
    private var isIslandAttached = false

    private var currentModel = "LFM3 1.7B"
    private var useSatPruning = true

    private var currentExecutionJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        intent?.getStringExtra("EXTRA_MODEL")?.let { currentModel = it }
        intent?.getBooleanExtra("EXTRA_SAT_PRUNING", true)?.let { useSatPruning = it }

        when (intent?.action) {
            OrbiterCommandReceiver.ACTION_EXECUTE -> {
                val prompt = intent.getStringExtra(OrbiterCommandReceiver.EXTRA_PROMPT)
                val model = intent.getStringExtra(OrbiterCommandReceiver.EXTRA_MODEL_FILE)
                    ?: intent.getStringExtra(OrbiterCommandReceiver.EXTRA_MODEL)
                    ?: currentModel
                val sat = intent.getBooleanExtra(OrbiterCommandReceiver.EXTRA_SAT, true)
                val maxTurns = intent.getIntExtra(OrbiterCommandReceiver.EXTRA_MAX_TURNS, 5).coerceIn(1, 10)
                if (!prompt.isNullOrBlank()) {
                    currentModel = model
                    useSatPruning = sat
                    handleUserMessage(prompt, maxTurns)
                }
            }
            OrbiterCommandReceiver.ACTION_TERMINATE -> {
                Log.i("FloatingBubbleService", "ACTION_TERMINATE received via Intent")
                terminateCurrentExecution()
            }
            OrbiterCommandReceiver.ACTION_STOP_SERVER -> {
                Log.i("FloatingBubbleService", "ACTION_STOP_SERVER received via Intent")
                serviceScope.launch(Dispatchers.IO) {
                    LlamaServerManager.stopServer()
                    Log.i("ORBITER_TELEMETRY", "ORBITER_SERVER_STOPPED")
                }
            }
            OrbiterCommandReceiver.ACTION_SWITCH_MODEL -> {
                val newModel = intent.getStringExtra(OrbiterCommandReceiver.EXTRA_MODEL_FILE)
                    ?: intent.getStringExtra(OrbiterCommandReceiver.EXTRA_MODEL)
                    ?: intent.getStringExtra("EXTRA_MODEL")
                if (!newModel.isNullOrBlank()) {
                    currentModel = newModel
                    handleModelSwitch(newModel)
                }
            }
        }
        return START_STICKY
    }

    override fun onCreate() {
        super.onCreate()
        try {
            androidx.appcompat.app.AppCompatDelegate.setCompatVectorFromResourcesEnabled(true)
            windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
            agentEngine = OrbiterAgentEngine(this)

            startForegroundNotification()
            setupBubbleView()
            setupCardView()
            setupDynamicIslandView()

            showIdleBubble()
        } catch (e: Exception) {
            Log.e("FloatingBubbleService", "Error initializing floating overlay", e)
        }
    }

    private fun startForegroundNotification() {
        val channelId = "orbiter_floating_service"
        val channelName = "Orbiter Agent Background Service"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(channelId, channelName, NotificationManager.IMPORTANCE_LOW)
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }

        val notification: Notification = NotificationCompat.Builder(this, channelId)
            .setContentTitle("Orbiter Agent Aktif")
            .setContentText("Dynamic Island & Floating bubble siap menerima instruksi UI...")
            .setSmallIcon(R.drawable.ic_orbiter_bubble)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()

        startForeground(1001, notification)
    }

    private fun getOverlayType(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            WindowManager.LayoutParams.TYPE_PHONE
        }

    private fun setupBubbleView() {
        val themedContext = ContextThemeWrapper(this, R.style.Theme_Orbiter)
        bubbleView = LayoutInflater.from(themedContext).inflate(R.layout.layout_floating_bubble, null)

        bubbleParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            getOverlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 20
            y = 350
        }

        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f

        bubbleView.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = bubbleParams.x
                    initialY = bubbleParams.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    bubbleParams.x = initialX + (event.rawX - initialTouchX).toInt()
                    bubbleParams.y = initialY + (event.rawY - initialTouchY).toInt()
                    if (isBubbleAttached) {
                        windowManager.updateViewLayout(bubbleView, bubbleParams)
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    val diffX = Math.abs(event.rawX - initialTouchX)
                    val diffY = Math.abs(event.rawY - initialTouchY)
                    if (diffX < 15 && diffY < 15) {
                        expandToCard()
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun setupCardView() {
        val themedContext = ContextThemeWrapper(this, R.style.Theme_Orbiter)
        cardView = LayoutInflater.from(themedContext).inflate(R.layout.layout_floating_card, null)

        cardParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            getOverlayType(),
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.CENTER
        }

        val recycler = cardView.findViewById<RecyclerView>(R.id.recycler_chat)
        chatAdapter = ChatAdapter()
        recycler.layoutManager = LinearLayoutManager(this).apply { stackFromEnd = true }
        recycler.adapter = chatAdapter

        chatAdapter.addMessage(
            ChatMessage(
                isUser = false,
                text = "Halo! Saya Orbiter Agent. Katakan apa yang ingin kamu lakukan, seperti 'Buka kalkulator dan input angka 12'.",
                telemetry = "Model: $currentModel | SAT Pruner: Siap"
            )
        )

        cardView.findViewById<ImageButton>(R.id.btn_minimize).setOnClickListener {
            showIdleBubble()
        }

        cardView.findViewById<ImageButton>(R.id.btn_maximize).setOnClickListener {
            val intent = Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(intent)
            showIdleBubble()
        }

        cardView.findViewById<ImageButton>(R.id.btn_close).setOnClickListener {
            showIdleBubble()
        }

        val etInput = cardView.findViewById<EditText>(R.id.et_chat_input)
        val btnSend = cardView.findViewById<ImageButton>(R.id.btn_send)

        val sendAction = {
            val text = etInput.text.toString().trim()
            if (text.isNotEmpty()) {
                etInput.text.clear()
                handleUserMessage(text)
            }
        }

        btnSend.setOnClickListener { sendAction() }

        cardView.findViewById<Button>(R.id.chip_play_resonance).setOnClickListener {
            handleUserMessage("Buka Resonance lalu putar lagu")
        }
        cardView.findViewById<Button>(R.id.chip_next_track).setOnClickListener {
            handleUserMessage("Next track di Resonance")
        }
        cardView.findViewById<Button>(R.id.chip_pause).setOnClickListener {
            handleUserMessage("Pause pemutaran lagu")
        }
    }

    private fun setupDynamicIslandView() {
        val themedContext = ContextThemeWrapper(this, R.style.Theme_Orbiter)
        dynamicIslandView = LayoutInflater.from(themedContext).inflate(R.layout.layout_dynamic_island, null)

        dynamicIslandParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            getOverlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = 28 // Status bar area
        }

        dynamicIslandView.findViewById<AppCompatImageButton>(R.id.btn_terminate).setOnClickListener {
            Log.i("FloatingBubbleService", "Terminate button pressed on Dynamic Island!")
            terminateCurrentExecution()
        }
    }

    private fun showIdleBubble() {
        detachCardSynchronous()
        detachIslandSynchronous()

        if (!isBubbleAttached) {
            try {
                windowManager.addView(bubbleView, bubbleParams)
                isBubbleAttached = true
            } catch (e: Exception) {
                Log.w("FloatingBubbleService", "Failed to add bubbleView: ${e.message}")
            }
        }
    }

    private fun expandToCard() {
        detachBubbleSynchronous()
        detachIslandSynchronous()

        if (!isCardAttached) {
            try {
                windowManager.addView(cardView, cardParams)
                isCardAttached = true
            } catch (e: Exception) {
                Log.w("FloatingBubbleService", "Failed to add cardView: ${e.message}")
            }
        }
    }

    private fun transformToDynamicIsland(initialStatus: String) {
        // Crucial fix: Instant Card Detach to eliminate touch hijacking and activeWindow pollution
        detachCardSynchronous()
        detachBubbleSynchronous()

        val tvTitle = dynamicIslandView.findViewById<TextView>(R.id.tv_island_title)
        val tvStatus = dynamicIslandView.findViewById<TextView>(R.id.tv_island_status)
        val pb = dynamicIslandView.findViewById<ProgressBar>(R.id.pb_island_progress)

        tvTitle.text = "Orbiter Agent • $currentModel"
        tvStatus.text = initialStatus
        pb.visibility = View.VISIBLE

        if (!isIslandAttached) {
            try {
                windowManager.addView(dynamicIslandView, dynamicIslandParams)
                isIslandAttached = true
            } catch (e: Exception) {
                Log.w("FloatingBubbleService", "Failed to add dynamicIslandView: ${e.message}")
            }
        } else {
            windowManager.updateViewLayout(dynamicIslandView, dynamicIslandParams)
        }
    }

    private fun updateDynamicIslandStatus(status: String) {
        if (isIslandAttached) {
            val tvStatus = dynamicIslandView.findViewById<TextView>(R.id.tv_island_status)
            tvStatus.text = status
        }
    }

    private fun detachBubbleSynchronous() {
        if (isBubbleAttached) {
            try {
                windowManager.removeView(bubbleView)
            } catch (_: Exception) {}
            isBubbleAttached = false
        }
    }

    private fun detachCardSynchronous() {
        if (isCardAttached) {
            try {
                windowManager.removeView(cardView)
            } catch (_: Exception) {}
            isCardAttached = false
        }
    }

    private fun detachIslandSynchronous() {
        if (isIslandAttached) {
            try {
                windowManager.removeView(dynamicIslandView)
            } catch (_: Exception) {}
            isIslandAttached = false
        }
    }

    private fun handleUserMessage(prompt: String, maxTurns: Int = 5) {
        chatAdapter.addMessage(ChatMessage(isUser = true, text = prompt))
        val statusTv = cardView.findViewById<TextView>(R.id.tv_agent_status)
        statusTv.text = "● Agent memproses instruksi..."

        // Step 1: Instant Card Detach & Mount Dynamic Island
        transformToDynamicIsland("Memulai: $prompt")

        // Step 2: Launch autonomous ReAct execution
        currentExecutionJob = serviceScope.launch {
            try {
                val (reply, telemetry) = agentEngine.executeUserIntent(
                    userPrompt = prompt,
                    selectedModel = currentModel,
                    useSatPruning = useSatPruning,
                    maxTurns = maxTurns,
                    onProgress = { progressText ->
                        serviceScope.launch(Dispatchers.Main) {
                            updateDynamicIslandStatus(progressText)
                            statusTv.text = "● $progressText"
                        }
                    }
                )

                Log.i("ORBITER_TELEMETRY", "RESULT: ${reply.replace("\n", " // ")} | TELEMETRY: $telemetry")
                chatAdapter.addMessage(
                    ChatMessage(
                        isUser = false,
                        text = reply,
                        telemetry = telemetry
                    )
                )
            } catch (e: CancellationException) {
                Log.w("FloatingBubbleService", "Execution job cancelled: ${e.message}")
                chatAdapter.addMessage(
                    ChatMessage(
                        isUser = false,
                        text = "⚠️ Instruksi dibatalkan oleh pengguna (Emergency Terminate).",
                        telemetry = "Status: Dibatalkan oleh Pengguna"
                    )
                )
            } catch (e: Exception) {
                Log.e("FloatingBubbleService", "Error during agent execution", e)
                chatAdapter.addMessage(
                    ChatMessage(
                        isUser = false,
                        text = "Terjadi kesalahan: ${e.message}",
                        telemetry = "Status: Error"
                    )
                )
            } finally {
                currentExecutionJob = null
                statusTv.text = "● Helio G99 • $currentModel Siap"
                // Transition back to Idle Bubble
                delay(600)
                showIdleBubble()
            }
        }
    }

    private fun terminateCurrentExecution() {
        serviceScope.launch {
            if (currentExecutionJob?.isActive == true) {
                updateDynamicIslandStatus("⚠️ Dibatalkan...")
                currentExecutionJob?.cancel(CancellationException("Dibatalkan pengguna"))
                currentExecutionJob = null
                agentEngine.abort()
                delay(700)
            }
            showIdleBubble()
        }
    }

    private fun handleModelSwitch(newModelName: String) {
        serviceScope.launch {
            val statusTv = cardView.findViewById<TextView>(R.id.tv_agent_status)
            statusTv.text = "● [SWITCHING: Memuat $newModelName...]"

            if (isIslandAttached) {
                updateDynamicIslandStatus("Memuat $newModelName...")
            }

            val verified = LlamaServerManager.switchModelAndVerify(this@FloatingBubbleService, newModelName) { log ->
                serviceScope.launch(Dispatchers.Main) {
                    statusTv.text = "● $log"
                }
            }

            if (verified) {
                statusTv.text = "● [READY: $newModelName (Warmed Up)]"
                chatAdapter.addMessage(
                    ChatMessage(
                        isUser = false,
                        text = "Model aktif berhasil dialihkan ke $newModelName.",
                        telemetry = "Model Switcher: Warmed-up & Ready"
                    )
                )
            } else {
                statusTv.text = "● [ERROR: Gagal memuat $newModelName]"
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        currentExecutionJob?.cancel()
        LlamaServerManager.stopServer()
        detachBubbleSynchronous()
        detachCardSynchronous()
        detachIslandSynchronous()
    }
}
