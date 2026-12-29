package com.skripsi.orbiter.agent

import com.skripsi.orbiter.model.ActionCommand

class OrbiterSafetyGuard(
    private val allowedPackage: String = "com.chronostudio.resonance",
    private val screenWidth: Int = 1080,
    private val screenHeight: Int = 2400
) {
    private val forbiddenCommands = setOf("rm", "format", "reboot", "factory_reset", "su", "pm_uninstall")
    private val forbiddenStkTargets = setOf(
        "roaming_services", "roaming services", "roaming",
        "smartfren_menu", "smartfren menu", "smartfren",
        "registrasi", "pop_inbox", "pop inbox", "inbox"
    )

    fun validate(command: ActionCommand, currentPackage: String = ""): ActionCommand {
        if (forbiddenCommands.contains(command.action.lowercase())) {
            throw SecurityException("Perintah terlarang terdeteksi: ${command.action}")
        }

        if (currentPackage == "com.android.stk") {
            val rawTarget = (command.elementId ?: command.text ?: "").trim().lowercase()
            val normTarget = rawTarget.replace("_", " ")
            if (forbiddenStkTargets.any { blocked ->
                    rawTarget == blocked || normTarget == blocked || normTarget.contains(blocked)
                }
            ) {
                throw SecurityException("Menu STK operator diblokir oleh guardrail: '$rawTarget'")
            }
        }

        val clampedCoords = command.coordinates?.let { coords ->
            if (coords.size >= 2) {
                val cx = coords[0].coerceIn(0, screenWidth)
                val cy = coords[1].coerceIn(0, screenHeight)
                listOf(cx, cy)
            } else null
        }

        return command.copy(
            coordinates = clampedCoords,
            targetPackage = allowedPackage
        )
    }
}

