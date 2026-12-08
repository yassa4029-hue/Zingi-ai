package com.example.novaai.chat

import android.content.Context
import java.io.File

/** Stores conversations in app-private storage. Call from a background thread only. */
class ChatStore(context: Context) {
    private val file = File(context.filesDir, "conversations.json")
    private val tmp = File(context.filesDir, "conversations.json.tmp")

    @Synchronized
    fun load(): List<Conversation> =
        if (file.isFile) ConversationCodec.decode(file.readText(Charsets.UTF_8)) else emptyList()

    @Synchronized
    fun save(list: List<Conversation>) {
        tmp.writeText(ConversationCodec.encode(list), Charsets.UTF_8)
        if (!tmp.renameTo(file)) {
            file.delete()
            tmp.renameTo(file)
        }
    }
}
