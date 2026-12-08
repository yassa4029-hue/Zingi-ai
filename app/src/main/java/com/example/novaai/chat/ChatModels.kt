package com.example.novaai.chat

import org.json.JSONArray
import org.json.JSONObject

enum class Role { USER, ASSISTANT, ERROR }

data class ChatMessage(
    val role: Role,
    val text: String,
    val time: Long = System.currentTimeMillis()
)

data class Conversation(
    val id: String,
    val title: String,
    val updatedAt: Long,
    val messages: List<ChatMessage>
)

/** Pure JSON (de)serialisation so it can be unit-tested on the JVM. */
object ConversationCodec {
    fun encode(list: List<Conversation>): String {
        val arr = JSONArray()
        for (c in list) {
            val msgs = JSONArray()
            for (m in c.messages) {
                msgs.put(JSONObject().put("r", m.role.name).put("t", m.text).put("ts", m.time))
            }
            arr.put(
                JSONObject().put("id", c.id).put("title", c.title)
                    .put("updated", c.updatedAt).put("messages", msgs)
            )
        }
        return JSONObject().put("v", 1).put("conversations", arr).toString()
    }

    /** Never throws: corrupt or unknown content yields an empty/partial list. */
    fun decode(json: String): List<Conversation> {
        if (json.isBlank()) return emptyList()
        return try {
            val arr = JSONObject(json).optJSONArray("conversations") ?: return emptyList()
            val out = ArrayList<Conversation>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id")
                if (id.isEmpty()) continue
                val ms = o.optJSONArray("messages")
                val messages = ArrayList<ChatMessage>()
                if (ms != null) {
                    for (j in 0 until ms.length()) {
                        val m = ms.optJSONObject(j) ?: continue
                        val role = try { Role.valueOf(m.optString("r")) } catch (e: IllegalArgumentException) { continue }
                        messages.add(ChatMessage(role, m.optString("t"), m.optLong("ts")))
                    }
                }
                out.add(Conversation(id, o.optString("title"), o.optLong("updated"), messages))
            }
            out
        } catch (e: Exception) {
            emptyList()
        }
    }
}
