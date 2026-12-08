package com.example.novaai.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ConversationCodecTest {
    @Test
    fun roundTripKeepsMessagesAndRoles() {
        val c = Conversation(
            "id1", "عنوان", 42L,
            listOf(ChatMessage(Role.USER, "مرحبا\nسطر", 1L), ChatMessage(Role.ASSISTANT, "**ok**", 2L), ChatMessage(Role.ERROR, "x", 3L))
        )
        val back = ConversationCodec.decode(ConversationCodec.encode(listOf(c)))
        assertEquals(listOf(c), back)
    }

    @Test
    fun corruptOrEmptyInputYieldsEmptyList() {
        assertTrue(ConversationCodec.decode("").isEmpty())
        assertTrue(ConversationCodec.decode("{not json").isEmpty())
        assertTrue(ConversationCodec.decode("{\"conversations\":5}").isEmpty())
    }

    @Test
    fun unknownRoleIsSkippedNotFatal() {
        val json = """{"conversations":[{"id":"a","title":"t","updated":1,"messages":[{"r":"BOGUS","t":"x","ts":1},{"r":"USER","t":"y","ts":2}]}]}"""
        val out = ConversationCodec.decode(json)
        assertEquals(1, out.size)
        assertEquals(listOf("y"), out[0].messages.map { it.text })
    }
}
