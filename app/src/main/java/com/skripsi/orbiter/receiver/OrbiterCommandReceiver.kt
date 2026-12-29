package com.skripsi.orbiter.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import com.skripsi.orbiter.service.FloatingBubbleService

class OrbiterCommandReceiver : BroadcastReceiver() {

    companion object {
        const val ACTION_EXECUTE = "com.skripsi.orbiter.EXECUTE_INTENT"
        const val ACTION_TERMINATE = "com.skripsi.orbiter.ACTION_TERMINATE"
        const val ACTION_SWITCH_MODEL = "com.skripsi.orbiter.ACTION_SWITCH_MODEL"
        const val ACTION_STOP_SERVER = "com.skripsi.orbiter.ACTION_STOP_SERVER"
        const val ACTION_INSPECT_TREE = "com.skripsi.orbiter.ACTION_INSPECT_TREE"

        const val EXTRA_PROMPT = "prompt"
        const val EXTRA_MODEL = "model"
        const val EXTRA_MODEL_FILE = "model_file"
        const val EXTRA_SAT = "sat"
        const val EXTRA_MAX_TURNS = "max_turns"
        const val EXTRA_MAX_NODES = "max_nodes"
        const val EXTRA_TAG = "tag"
        private const val TAG = "OrbiterCommandReceiver"
    }

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent == null) return
        val action = intent.action ?: return

        Log.i(TAG, "Broadcast received with action: $action")

        val serviceIntent = Intent(context, FloatingBubbleService::class.java).apply {
            this.action = action
            putExtras(intent)
        }

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(serviceIntent)
            } else {
                context.startService(serviceIntent)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to forward intent to FloatingBubbleService", e)
        }
    }
}
