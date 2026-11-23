package com.skripsi.orbiter.agent

import com.skripsi.orbiter.model.ActionCommand

class OrbiterSafetyGuard(
    private val allowedPackage: String = "com.chronostudio.resonance",
    private val screenWidth: Int = 1080,
    private val screenHeight: Int = 2400
) {
    private val forbiddenCommands = setOf("rm", "format", "reboot", "factory_reset", "su", "pm_uninstall")

    fun validate(command: ActionCommand): ActionCommand {
        if (forbiddenCommands.contains(command.action.lowercase())) {
            throw SecurityException("Perintah terlarang terdeteksi: ${command.action}")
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

