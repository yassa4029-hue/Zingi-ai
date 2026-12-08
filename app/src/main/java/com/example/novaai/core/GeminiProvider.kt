package com.example.novaai.core

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Gemini REST provider for the Generative Language API (v1beta, generateContent).
 *
 * Endpoint and auth verified against the official docs (ai.google.dev/gemini-api/docs):
 *   POST https://generativelanguage.googleapis.com/v1beta/models/{model}:generateContent
 *   header: x-goog-api-key: <key>
 *
 * The key travels only in that header. It is never placed in the URL, a log line, or a
 * user-facing message; any echo of it inside a server error message is redacted.
 *
 * Retries apply only to transient failures (429, 500, 502, 503, 504, timeouts, network
 * errors), with exponential backoff and a hard attempt cap. 400/401/402/403/404 are final.
 */
class GeminiProvider(
    private val apiKey: () -> String,
    private val model: String = DEFAULT_MODEL,
    private val maxAttempts: Int = 3,
    private val baseBackoffMs: Long = 800L,
    private val transport: GeminiTransport = HttpUrlTransport(),
    private val sleeper: (Long) -> Unit = { Thread.sleep(it) }
) : Provider {

    override val name = "gemini"

    companion object {
        /** Stable Gemini Flash model ID listed in the official Gemini API model catalog. */
        const val DEFAULT_MODEL = "gemini-3.8-flash"
        private const val BASE_URL = "https://generativelanguage.googleapis.com/v1beta/models/"
    }

    init {
        require(maxAttempts >= 1) { "maxAttempts must be >= 1" }
        require(baseBackoffMs >= 0) { "baseBackoffMs must be >= 0" }
    }

    override fun generate(prompt: String, system: String): String {
        val key = apiKey().trim()
        if (key.isEmpty()) {
            throw ProviderException(ErrorKind.MISSING_KEY, "لم يتم إدخال مفتاح Gemini بعد.")
        }
        val url = BASE_URL + model + ":generateContent"
        val headers = mapOf(
            "Content-Type" to "application/json; charset=utf-8",
            "x-goog-api-key" to key
        )
        val body = buildBody(prompt, system).toString().toByteArray(Charsets.UTF_8)

        var attempt = 0
        var lastFailure: ProviderException? = null
        while (attempt < maxAttempts) {
            attempt++
            if (Thread.currentThread().isInterrupted) {
                throw ProviderException(ErrorKind.CANCELLED, "أُلغي الطلب.")
            }
            try {
                return parseResponse(sendOnce(url, headers, body, key))
            } catch (e: ProviderException) {
                lastFailure = e
            }
            val failure = lastFailure!!
            if (!failure.isRetryable || attempt >= maxAttempts) throw failure

            val delayMs = baseBackoffMs * (1L shl (attempt - 1))
            try {
                sleeper(delayMs)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                throw ProviderException(ErrorKind.CANCELLED, "أُلغي الطلب.")
            }
        }
        // Only reachable if maxAttempts were 0, which init{} forbids.
        throw lastFailure ?: ProviderException(ErrorKind.UNKNOWN, "فشل غير متوقع.")
    }

    private fun buildBody(prompt: String, system: String): JSONObject =
        JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
            .put(
                "contents", JSONArray().put(
                    JSONObject().put("role", "user")
                        .put("parts", JSONArray().put(JSONObject().put("text", prompt)))
                )
            )

    private fun sendOnce(url: String, headers: Map<String, String>, body: ByteArray, key: String): String {
        val result = try {
            transport.post(url, headers, body)
        } catch (e: SocketTimeoutException) {
            throw ProviderException(ErrorKind.TIMEOUT, "انتهت مهلة الاتصال بـ Gemini.")
        } catch (e: IOException) {
            if (Thread.currentThread().isInterrupted) {
                throw ProviderException(ErrorKind.CANCELLED, "أُلغي الطلب.")
            }
            // Deliberately not including e.message: it may contain request details.
            throw ProviderException(ErrorKind.NETWORK, "تعذر الاتصال بـ Gemini. تحقق من الإنترنت.")
        }
        if (result.code !in 200..299) throw httpError(result.code, result.body, key)
        return result.body
    }

    /** Maps an HTTP status to a user-facing error. Server text is shown only after redacting the key. */
    internal fun httpError(code: Int, rawBody: String, key: String): ProviderException {
        val serverMsg = try {
            JSONObject(rawBody).optJSONObject("error")?.optString("message").orEmpty()
        } catch (e: Exception) {
            ""
        }.replace(key, "[مخفي]").take(200).trim()
        val detail = if (serverMsg.isNotEmpty()) " $serverMsg" else ""

        return when (code) {
            400 -> ProviderException(ErrorKind.BAD_REQUEST, "طلب غير صالح (400).$detail")
            401 -> ProviderException(ErrorKind.AUTH, "مفتاح Gemini غير صالح (401). أعد إدخال المفتاح.")
            402 -> ProviderException(
                ErrorKind.PAYMENT_REQUIRED,
                "رصيد Gemini منتهٍ أو يحتاج تفعيل الفوترة (402). لا تُعاد المحاولة تلقائياً."
            )
            403 -> ProviderException(
                ErrorKind.FORBIDDEN,
                "الوصول مرفوض (403). تأكد أن المفتاح مفعّل لـ Gemini API وأن المشروع غير مقيّد."
            )
            404 -> ProviderException(ErrorKind.NOT_FOUND, "النموذج \"$model\" غير متاح (404).$detail")
            429 -> ProviderException(
                ErrorKind.RATE_LIMIT,
                "تجاوزت حد الطلبات المسموح (429). سأحاول مرة أخرى تلقائياً ثم أعرض النتيجة.",
                retryable = true
            )
            500, 502, 504 -> ProviderException(
                ErrorKind.SERVER,
                "خطأ مؤقت من خادم Gemini ($code).",
                retryable = true
            )
            503 -> ProviderException(
                ErrorKind.SERVER,
                "خادم Gemini مشغول حالياً (503). هذا خلل من جهة Google ولا يمكن إصلاحه من التطبيق.",
                retryable = true
            )
            else -> ProviderException(ErrorKind.UNKNOWN, "خطأ غير متوقع من Gemini (HTTP $code).$detail")
        }
    }

    internal fun parseResponse(text: String): String {
        val root = try {
            JSONObject(text)
        } catch (e: Exception) {
            throw ProviderException(ErrorKind.BAD_RESPONSE, "رد غير مفهوم من Gemini.")
        }
        val candidates = root.optJSONArray("candidates")
        if (candidates == null || candidates.length() == 0) {
            val reason = root.optJSONObject("promptFeedback")?.optString("blockReason").orEmpty()
            val msg = if (reason.isNotEmpty()) "تم رفض الطلب من Gemini (السبب: $reason)." else "لم يُرجع Gemini أي إجابة."
            throw ProviderException(ErrorKind.BAD_RESPONSE, msg)
        }
        val candidate = candidates.optJSONObject(0)
            ?: throw ProviderException(ErrorKind.BAD_RESPONSE, "إجابة Gemini غير صالحة.")
        val parts = candidate.optJSONObject("content")?.optJSONArray("parts")
            ?: throw ProviderException(ErrorKind.BAD_RESPONSE, "إجابة Gemini فارغة.")

        val sb = StringBuilder()
        for (i in 0 until parts.length()) {
            val part = parts.optJSONObject(i) ?: continue
            // Thinking models may return internal reasoning parts flagged "thought": true. Never show them.
            if (part.optBoolean("thought", false)) continue
            sb.append(part.optString("text"))
        }
        val result = sb.toString()
        if (result.isBlank()) {
            val finish = candidate.optString("finishReason")
            val msg = if (finish.isNotEmpty()) "رد فارغ من Gemini (السبب: $finish)." else "رد فارغ من Gemini."
            throw ProviderException(ErrorKind.BAD_RESPONSE, msg)
        }
        return result
    }
}

/** Abstraction over the HTTP call so retry and error logic can be tested without a network. */
interface GeminiTransport {
    /** Throws [SocketTimeoutException] on timeout and [IOException] on other network failures. */
    fun post(url: String, headers: Map<String, String>, body: ByteArray): HttpResult
}

data class HttpResult(val code: Int, val body: String)

/** Production transport on HttpURLConnection. Timeouts: connect 15s, read 60s. */
class HttpUrlTransport(
    private val connectTimeoutMs: Int = 15_000,
    private val readTimeoutMs: Int = 60_000
) : GeminiTransport {
    override fun post(url: String, headers: Map<String, String>, body: ByteArray): HttpResult {
        val conn = URL(url).openConnection() as HttpURLConnection
        val finished = AtomicBoolean(false)
        val requestThread = Thread.currentThread()

        // HttpURLConnection does not reliably stop a blocked read when its thread is
        // interrupted. Watch for cancellation and disconnect the socket from another
        // thread so Future.cancel(true) can release the request promptly.
        val cancellationWatcher = Thread({
            while (!finished.get()) {
                if (requestThread.isInterrupted) {
                    conn.disconnect()
                    return@Thread
                }
                try {
                    Thread.sleep(50L)
                } catch (_: InterruptedException) {
                    return@Thread
                }
            }
        }, "gemini-http-cancel").apply { isDaemon = true }

        cancellationWatcher.start()
        try {
            if (requestThread.isInterrupted) throw InterruptedException("Request cancelled")
            conn.requestMethod = "POST"
            conn.connectTimeout = connectTimeoutMs
            conn.readTimeout = readTimeoutMs
            conn.doOutput = true
            headers.forEach { (k, v) -> conn.setRequestProperty(k, v) }
            conn.outputStream.use { it.write(body) }
            if (requestThread.isInterrupted) throw InterruptedException("Request cancelled")
            val code = conn.responseCode
            if (requestThread.isInterrupted) throw InterruptedException("Request cancelled")
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (requestThread.isInterrupted) throw InterruptedException("Request cancelled")
            return HttpResult(code, text)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw IOException("Request cancelled", e)
        } finally {
            finished.set(true)
            cancellationWatcher.interrupt()
            conn.disconnect()
        }
    }
}

enum class ErrorKind(val retryable: Boolean = false) {
    MISSING_KEY,
    AUTH,
    PAYMENT_REQUIRED,
    FORBIDDEN,
    BAD_REQUEST,
    NOT_FOUND,
    BAD_RESPONSE,
    CANCELLED,
    UNKNOWN,
    RATE_LIMIT(true),
    SERVER(true),
    TIMEOUT(true),
    NETWORK(true)
}

/**
 * Provider failure with a user-facing Arabic message. Never contains the API key.
 * [isRetryable] defaults to the kind's policy and may be overridden per error.
 */
class ProviderException(
    val kind: ErrorKind,
    message: String,
    retryable: Boolean = kind.retryable
) : RuntimeException(message) {
    val isRetryable: Boolean = retryable
}
