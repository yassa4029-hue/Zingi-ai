package com.example.novaai.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.SocketTimeoutException

/**
 * GeminiProvider tests on a scripted transport. Each scripted entry is an HTTP result or an
 * IOException. This verifies OUR retry, backoff, error-mapping and parsing logic against
 * the documented status codes. It does NOT prove Google's servers behave this way today;
 * that requires a real key on a device.
 */
class GeminiProviderTest {

    private val key = "TEST-KEY-123456"

    /** Replays [script] in order, recording every request. */
    private class ScriptedTransport(private val script: MutableList<Any>) : GeminiTransport {
        val urls = mutableListOf<String>()
        val headers = mutableListOf<Map<String, String>>()
        override fun post(url: String, headers: Map<String, String>, body: ByteArray): HttpResult {
            urls += url
            this.headers += headers
            check(script.isNotEmpty()) { "unexpected extra request" }
            return when (val next = script.removeAt(0)) {
                is HttpResult -> next
                is IOException -> throw next
                else -> error("bad script entry")
            }
        }
    }

    private val okBody = """{"candidates":[{"content":{"parts":[{"text":"hello"}]}}]}"""
    private fun ok() = HttpResult(200, okBody)
    private fun err(code: Int, message: String = "msg") =
        HttpResult(code, """{"error":{"code":$code,"message":"$message","status":"X"}}""")

    private fun provider(
        transport: ScriptedTransport,
        sleeps: MutableList<Long>,
        keyValue: String = key,
        maxAttempts: Int = 3
    ) = GeminiProvider(
        apiKey = { keyValue },
        maxAttempts = maxAttempts,
        baseBackoffMs = 800L,
        transport = transport,
        sleeper = { sleeps += it }
    )

    private fun errorOf(block: () -> Unit): ProviderException =
        assertThrows(ProviderException::class.java) { block() }

    // ---------- request shape ----------

    @Test
    fun uses_documented_endpoint_and_puts_key_only_in_header() {
        val t = ScriptedTransport(mutableListOf(ok()))
        val out = provider(t, mutableListOf()).generate("hi", "sys")
        assertEquals("hello", out)
        assertEquals(
            "https://generativelanguage.googleapis.com/v1beta/models/${GeminiProvider.DEFAULT_MODEL}:generateContent",
            t.urls.single()
        )
        assertEquals(key, t.headers.single()["x-goog-api-key"])
        assertFalse("key must not appear in the URL", t.urls.single().contains(key))
    }

    @Test
    fun default_model_uses_the_configured_stable_flash_id() {
        assertEquals("gemini-3.8-flash", GeminiProvider.DEFAULT_MODEL)
    }

    @Test
    fun blank_key_fails_without_any_request() {
        val t = ScriptedTransport(mutableListOf())
        val e = errorOf { provider(t, mutableListOf(), keyValue = "   ").generate("hi", "sys") }
        assertEquals(ErrorKind.MISSING_KEY, e.kind)
        assertTrue(t.urls.isEmpty())
    }

    // ---------- retries and backoff ----------

    @Test
    fun rate_limit_is_retried_then_succeeds() {
        val sleeps = mutableListOf<Long>()
        val t = ScriptedTransport(mutableListOf(err(429), ok()))
        assertEquals("hello", provider(t, sleeps).generate("hi", "sys"))
        assertEquals(2, t.urls.size)
        assertEquals(listOf(800L), sleeps)
    }

    @Test
    fun service_unavailable_is_retried_with_exponential_backoff_then_reported() {
        val sleeps = mutableListOf<Long>()
        val t = ScriptedTransport(mutableListOf(err(503), err(503), err(503)))
        val e = errorOf { provider(t, sleeps).generate("hi", "sys") }
        assertEquals(3, t.urls.size)
        assertEquals("exactly maxAttempts, no more", listOf(800L, 1600L), sleeps)
        assertEquals(ErrorKind.SERVER, e.kind)
        assertTrue(e.isRetryable)
        assertTrue(e.message!!.contains("503"))
    }

    @Test
    fun server_errors_500_502_504_are_retryable() {
        for (code in listOf(500, 502, 504)) {
            val t = ScriptedTransport(mutableListOf(err(code), err(code), err(code)))
            val e = errorOf { provider(t, mutableListOf()).generate("hi", "sys") }
            assertEquals("code $code", 3, t.urls.size)
            assertTrue("code $code", e.isRetryable)
        }
    }

    @Test
    fun timeouts_and_network_errors_are_retried() {
        val t = ScriptedTransport(mutableListOf(SocketTimeoutException("read"), IOException("reset"), ok()))
        assertEquals("hello", provider(t, mutableListOf()).generate("hi", "sys"))
        assertEquals(3, t.urls.size)
    }

    @Test
    fun timeout_is_reported_as_timeout_kind() {
        val t = ScriptedTransport(mutableListOf(SocketTimeoutException(), SocketTimeoutException(), SocketTimeoutException()))
        val e = errorOf { provider(t, mutableListOf()).generate("hi", "sys") }
        assertEquals(ErrorKind.TIMEOUT, e.kind)
    }

    @Test
    fun max_attempts_one_disables_retries() {
        val t = ScriptedTransport(mutableListOf(err(503)))
        errorOf { provider(t, mutableListOf(), maxAttempts = 1).generate("hi", "sys") }
        assertEquals(1, t.urls.size)
    }

    // ---------- final (non-retryable) errors ----------

    @Test
    fun client_errors_are_not_retried() {
        val cases = mapOf(
            400 to ErrorKind.BAD_REQUEST,
            401 to ErrorKind.AUTH,
            402 to ErrorKind.PAYMENT_REQUIRED,
            403 to ErrorKind.FORBIDDEN,
            404 to ErrorKind.NOT_FOUND
        )
        for ((code, kind) in cases) {
            val t = ScriptedTransport(mutableListOf(err(code)))
            val e = errorOf { provider(t, mutableListOf()).generate("hi", "sys") }
            assertEquals("code $code: exactly one request", 1, t.urls.size)
            assertEquals("code $code", kind, e.kind)
            assertFalse("code $code", e.isRetryable)
        }
    }

    @Test
    fun unknown_status_is_reported_not_retried() {
        val t = ScriptedTransport(mutableListOf(HttpResult(418, "")))
        val e = errorOf { provider(t, mutableListOf()).generate("hi", "sys") }
        assertEquals(ErrorKind.UNKNOWN, e.kind)
        assertEquals(1, t.urls.size)
    }

    // ---------- key safety ----------

    @Test
    fun api_key_echoed_by_server_is_redacted_from_message() {
        val t = ScriptedTransport(mutableListOf(err(401, "API key $key is not valid")))
        val e = errorOf { provider(t, mutableListOf()).generate("hi", "sys") }
        assertFalse("key leaked into user message", e.message!!.contains(key))
    }

    @Test
    fun api_key_never_appears_in_any_error_kind_message() {
        val scenarios = listOf(
            HttpResult(400, "not json $key"),
            HttpResult(403, "{}"),
            IOException("failed at https://x?key=$key") as Any
        )
        for (s in scenarios) {
            val t = ScriptedTransport(mutableListOf(s, s, s))
            val e = errorOf { provider(t, mutableListOf()).generate("hi", "sys") }
            assertFalse(e.message!!.contains(key))
        }
    }

    // ---------- response parsing ----------

    @Test
    fun malformed_json_on_success_is_bad_response() {
        val t = ScriptedTransport(mutableListOf(HttpResult(200, "<html>oops")))
        val e = errorOf { provider(t, mutableListOf()).generate("hi", "sys") }
        assertEquals(ErrorKind.BAD_RESPONSE, e.kind)
        assertEquals("parse errors must not be retried", 1, t.urls.size)
    }

    @Test
    fun blocked_prompt_reports_block_reason() {
        val body = """{"promptFeedback":{"blockReason":"SAFETY"}}"""
        val t = ScriptedTransport(mutableListOf(HttpResult(200, body)))
        val e = errorOf { provider(t, mutableListOf()).generate("hi", "sys") }
        assertEquals(ErrorKind.BAD_RESPONSE, e.kind)
        assertTrue(e.message!!.contains("SAFETY"))
    }

    @Test
    fun thought_parts_are_skipped_and_only_visible_text_returned() {
        val body = """{"candidates":[{"content":{"parts":[
            {"text":"internal reasoning","thought":true},
            {"text":"visible answer"}]}}]}"""
        val t = ScriptedTransport(mutableListOf(HttpResult(200, body)))
        assertEquals("visible answer", provider(t, mutableListOf()).generate("hi", "sys"))
    }

    @Test
    fun blank_text_is_bad_response() {
        val body = """{"candidates":[{"content":{"parts":[{"text":"   "}]},"finishReason":"MAX_TOKENS"}]}"""
        val t = ScriptedTransport(mutableListOf(HttpResult(200, body)))
        val e = errorOf { provider(t, mutableListOf()).generate("hi", "sys") }
        assertEquals(ErrorKind.BAD_RESPONSE, e.kind)
        assertTrue(e.message!!.contains("MAX_TOKENS"))
    }

    // ---------- cancellation ----------

    @Test
    fun interrupt_before_call_stops_immediately_without_request() {
        val t = ScriptedTransport(mutableListOf())
        Thread.currentThread().interrupt()
        try {
            val e = errorOf { provider(t, mutableListOf()).generate("hi", "sys") }
            assertEquals(ErrorKind.CANCELLED, e.kind)
            assertTrue(t.urls.isEmpty())
        } finally {
            Thread.interrupted()
        }
    }

    @Test
    fun interrupt_during_backoff_stops_retries() {
        val t = ScriptedTransport(mutableListOf(err(503), err(503), err(503)))
        val p = GeminiProvider(
            apiKey = { key },
            transport = t,
            sleeper = { throw InterruptedException() }
        )
        val e = errorOf { p.generate("hi", "sys") }
        assertEquals(ErrorKind.CANCELLED, e.kind)
        assertEquals("no retry after cancellation", 1, t.urls.size)
        Thread.interrupted()
    }

    @Test
    fun retry_policy_table_matches_spec() {
        assertTrue(ErrorKind.RATE_LIMIT.retryable)
        assertTrue(ErrorKind.SERVER.retryable)
        assertTrue(ErrorKind.TIMEOUT.retryable)
        assertTrue(ErrorKind.NETWORK.retryable)
        assertFalse(ErrorKind.AUTH.retryable)
        assertFalse(ErrorKind.FORBIDDEN.retryable)
        assertFalse(ErrorKind.PAYMENT_REQUIRED.retryable)
        assertFalse(ErrorKind.BAD_REQUEST.retryable)
        assertFalse(ErrorKind.NOT_FOUND.retryable)
        assertFalse(ErrorKind.CANCELLED.retryable)
    }
}
