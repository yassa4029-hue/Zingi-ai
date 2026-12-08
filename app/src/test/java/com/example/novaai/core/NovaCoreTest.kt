package com.example.novaai.core

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Tests of NovaCore's own logic: routing, fallback, parallelism, deadlines, cancellation.
 * Providers are in-test fakes with explicit behaviour. Nothing here touches the network,
 * so these tests say nothing about real Gemini connectivity (that is GeminiProviderTest's
 * scripted-transport job, and real connectivity is only proven on a device).
 */
class NovaCoreTest {

    /** Fake provider. [behaviour] decides what generate() does. */
    private class FakeProvider(
        override val name: String,
        private val behaviour: (String) -> String = { "[$name] $it" }
    ) : Provider {
        @Volatile var calls = 0
        @Volatile var sawInterrupt = false
        override fun generate(prompt: String, system: String): String {
            calls++
            try {
                return behaviour(prompt)
            } catch (e: InterruptedException) {
                sawInterrupt = true
                throw e
            }
        }
    }

    private val cores = mutableListOf<NovaCore>()

    @After
    fun tearDown() {
        cores.forEach { it.close() }
    }

    private fun coreWith(vararg providers: Provider, timeoutSeconds: Long = 5): NovaCore {
        val reg = ProviderRegistry()
        providers.forEach { reg.register(it) }
        return NovaCore(reg, timeoutSeconds = timeoutSeconds).also { cores += it }
    }

    private fun ask(
        c: NovaCore,
        text: String,
        profile: UserProfile = UserProfile("u1"),
        attachments: List<String> = emptyList()
    ) = c.handle(NovaRequest(text, profile, attachments))

    // ---------- routing and fallback ----------

    @Test
    fun coding_request_routes_to_claude_first() {
        val c = coreWith(FakeProvider("claude"), FakeProvider("chatgpt"), FakeProvider("gemini"))
        assertEquals("claude", ask(c, "write a python function").results[0].provider)
    }

    @Test
    fun news_request_routes_to_grok_first() {
        val c = coreWith(FakeProvider("grok"), FakeProvider("gemini"), FakeProvider("chatgpt"))
        assertEquals("grok", ask(c, "latest news today").results[0].provider)
    }

    @Test
    fun user_preference_overrides_default_route() {
        val c = coreWith(FakeProvider("claude"), FakeProvider("gemini"))
        val profile = UserProfile("u1", preferences = mapOf(TaskType.CODING to listOf("gemini")))
        assertEquals("gemini", ask(c, "fix this bug", profile).results[0].provider)
    }

    @Test
    fun attachment_routes_to_media_provider() {
        val c = coreWith(FakeProvider("gemini"), FakeProvider("chatgpt"))
        assertEquals("gemini", ask(c, "what is this?", attachments = listOf("a.png")).results[0].provider)
    }

    @Test
    fun falls_back_to_next_provider_when_first_fails() {
        val failing = FakeProvider("claude") { throw RuntimeException("HTTP 503") }
        val backup = FakeProvider("chatgpt")
        val c = coreWith(failing, backup)
        val r = ask(c, "write python code").results[0]
        assertTrue(r.ok)
        assertEquals("chatgpt", r.provider)
        assertEquals("the failing provider was called exactly once", 1, failing.calls)
        assertEquals(1, backup.calls)
    }

    @Test
    fun does_not_call_later_providers_after_a_success() {
        val first = FakeProvider("claude")
        val second = FakeProvider("chatgpt")
        ask(coreWith(first, second), "write code")
        assertEquals(1, first.calls)
        assertEquals(0, second.calls)
    }

    @Test
    fun all_providers_failing_reports_each_error() {
        val c = coreWith(
            FakeProvider("claude") { throw RuntimeException("claude down") },
            FakeProvider("chatgpt") { throw RuntimeException("chatgpt down") },
            FakeProvider("gemini") { throw RuntimeException("gemini down") }
        )
        val r = ask(c, "write code")
        assertFalse(r.results.first().ok)
        assertTrue(r.text.contains("claude down"))
        assertTrue(r.text.contains("gemini down"))
    }

    @Test
    fun no_registered_providers_returns_clear_message() {
        assertTrue(ask(coreWith(), "hello").text.contains("لا يوجد"))
    }

    @Test
    fun local_notes_are_saved_and_listed_without_providers() {
        val c = coreWith()
        assertEquals("local", ask(c, "/note buy milk").plan.location)
        assertTrue(ask(c, "/notes").text.contains("buy milk"))
    }

    // ---------- parallelism ----------

    @Test
    fun two_tasks_really_run_in_parallel() {
        // Each provider waits until the OTHER has started. If execution were sequential,
        // the first would wait, time out, and fail. Both succeeding proves overlap.
        val bothStarted = CountDownLatch(2)
        fun rendezvous(name: String) = FakeProvider(name) {
            bothStarted.countDown()
            if (!bothStarted.await(3, TimeUnit.SECONDS)) throw RuntimeException("not parallel")
            "ok-$name"
        }
        val c = coreWith(rendezvous("claude"), rendezvous("grok"), FakeProvider("chatgpt"), FakeProvider("gemini"))
        val results = ask(c, "write code and give me latest news").results
        assertEquals(setOf("claude", "grok"), results.map { it.provider }.toSet())
        assertTrue(results.all { it.ok })
    }

    // ---------- deadlines ----------

    @Test
    fun timeout_message_is_readable_not_null() {
        val slow = FakeProvider("claude") { Thread.sleep(3_000); "late" }
        val c = coreWith(slow, timeoutSeconds = 1)
        val r = ask(c, "write code").results[0]
        assertFalse(r.ok)
        assertFalse(r.error.contains("null"))
        assertTrue(r.error.contains("انتهت المهلة"))
    }

    @Test
    fun overall_deadline_is_shared_across_fallbacks() {
        // The first provider takes 1.5s against a 1s chain budget. The first one times out at
        // the budget, so the second must NEVER be started. A per-provider timeout would
        // have let it run.
        val first = FakeProvider("claude") { Thread.sleep(1_500); "x" }
        val second = FakeProvider("chatgpt") { "should not run" }
        val c = coreWith(first, second, timeoutSeconds = 1)
        val r = ask(c, "write code").results[0]
        assertFalse(r.ok)
        assertEquals("the second provider must not start after the budget is spent", 0, second.calls)
    }

    // ---------- cancellation and lifecycle ----------

    @Test
    fun closing_the_core_interrupts_a_running_provider() {
        val started = CountDownLatch(1)
        val provider = FakeProvider("claude") {
            started.countDown()
            Thread.sleep(10_000)
            "never"
        }
        val c = coreWith(provider, timeoutSeconds = 30)
        val worker = Thread { try { ask(c, "write code") } catch (e: Exception) { } }
        worker.start()
        assertTrue("provider must start", started.await(3, TimeUnit.SECONDS))
        c.close()
        worker.join(3_000)
        val until = System.currentTimeMillis() + 3_000
        while (!provider.sawInterrupt && System.currentTimeMillis() < until) Thread.sleep(20)
        assertTrue("provider must receive an interrupt after close()", provider.sawInterrupt)
    }

    @Test
    fun handle_after_close_returns_a_message_instead_of_throwing() {
        val c = coreWith(FakeProvider("claude"))
        c.close()
        val r = ask(c, "write code")
        assertTrue(r.text.contains("تم إيقاف"))
        assertEquals(0, r.results.size)
    }

    @Test
    fun close_is_idempotent_and_handle_still_safe() {
        val c = coreWith(FakeProvider("claude"))
        c.close()
        c.close()
        assertTrue(ask(c, "write code").text.contains("تم إيقاف"))
    }
}
