package com.example.myapplication

import org.json.JSONArray
import org.json.JSONObject

internal object AssistantHistory {
    const val LIMIT = 40
    private val coordinates = Regex("""-?\d{1,3}\.\d+\s*(?:,|%2[cC])\s*-?\d{1,3}\.\d+""")
    private val phoneNumber = Regex("""(?<!\w)\+?\d(?:[ .()-]*\d){9,14}(?!\d)""")

    fun encode(messages: List<AssistantMessage>): String = JSONArray().apply {
        messages.takeLast(LIMIT).forEach { message ->
            put(JSONObject().put("user", message.isUser).put("text", message.text.take(4_096)))
        }
    }.toString()

    fun decode(raw: String?): List<AssistantMessage> {
        if (raw == null) return emptyList()
        return try {
            val history = JSONArray(raw)
            (maxOf(0, history.length() - LIMIT) until history.length()).mapNotNull { index ->
                val item = history.optJSONObject(index) ?: return@mapNotNull null
                val text = item.optString("text").take(4_096)
                if (text.isBlank()) null else AssistantMessage(isUser = item.optBoolean("user"), text = text)
            }
        } catch (_: org.json.JSONException) {
            emptyList()
        }
    }

    fun contextForCloud(messages: List<AssistantMessage>): JSONArray = JSONArray().apply {
        messages.takeLast(12).forEach { message ->
            val text = phoneNumber.replace(coordinates.replace(message.text, "[coordinates]"), "[phone number]")
            put(JSONObject().put("role", if (message.isUser) "user" else "model").put("text", text.take(1_000)))
        }
    }
}
