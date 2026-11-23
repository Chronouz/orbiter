package com.skripsi.orbiter.agent

import com.google.gson.Gson
import com.google.gson.JsonObject
import com.skripsi.orbiter.model.ActionCommand
import java.util.regex.Pattern

class ActionParser {
    private val gson = Gson()
    private val jsonBlockPattern = Pattern.compile("```(?:json)?\\s*([\\s\\S]*?)\\s*```")

    fun parse(rawOutput: String): ActionCommand {
        var cleanText = rawOutput.trim()
        val matcher = jsonBlockPattern.matcher(cleanText)
        if (matcher.find()) {
            cleanText = matcher.group(1)?.trim() ?: cleanText
        }

        try {
            val json = gson.fromJson(cleanText, JsonObject::class.java)
            val action = json.get("action")?.asString ?: "click"
            val elementId = json.get("element_id")?.asString
            val text = json.get("text")?.asString

            val coords = if (json.has("coordinates") && json.get("coordinates").isJsonArray) {
                val arr = json.getAsJsonArray("coordinates")
                listOf(arr[0].asInt, arr[1].asInt)
            } else null

            val box2d = if (json.has("box_2d") && json.get("box_2d").isJsonArray) {
                val arr = json.getAsJsonArray("box_2d")
                listOf(arr[0].asInt, arr[1].asInt, arr[2].asInt, arr[3].asInt)
            } else null

            return ActionCommand(
                action = action,
                elementId = elementId,
                coordinates = coords,
                box2d = box2d,
                text = text
            )
        } catch (e: Exception) {
            // Regex functional fallback
            if (rawOutput.contains("click", ignoreCase = true) || rawOutput.contains("play", ignoreCase = true)) {
                return ActionCommand(action = "click", elementId = "btn_play_pause")
            }
            return ActionCommand(action = "unknown")
        }
    }
}

