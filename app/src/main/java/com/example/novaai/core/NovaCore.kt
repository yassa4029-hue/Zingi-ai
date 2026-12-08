package com.example.novaai.core

import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * Orchestrates one user request: local commands first, then classify, route, and call
 * providers in parallel (one chain per task) with sequential fallback inside each chain.
 *
 * Time budget: each task chain has ONE overall deadline of [timeoutSeconds]. Providers in
 * the chain share that budget, so a chain can never exceed it no matter how many fall back.
 *
 * [handle] is BLOCKING. Call it only from a background thread, never the UI thread.
 * [close] cancels in-flight provider calls (they receive an interrupt) and releases threads.
 */
class NovaCore(
    val registry: ProviderRegistry = ProviderRegistry(),
    store: NoteStore = InMemoryNoteStore(),
    private val timeoutSeconds: Long = 90
) : AutoCloseable {

    init {
        require(timeoutSeconds > 0) { "timeoutSeconds must be > 0" }
    }

    private val local = LocalHandler(store)
    private val classifier = Classifier()
    private val router = Router(registry)
    private val pool: ExecutorService = Executors.newCachedThreadPool { r ->
        Thread(r, "nova-core").apply { isDaemon = true }
    }

    fun handle(req: NovaRequest): NovaResponse {
        local.tryHandle(req)?.let { return NovaResponse(it, Plan("local", reason = "local command")) }

        val tasks = classifier.classify(req)
        val plan = router.plan(tasks, req.profile)
        if (plan.chains.isEmpty()) return NovaResponse("لا يوجد نموذج متاح لتنفيذ هذا الطلب.", plan)
        if (pool.isShutdown) return NovaResponse("تم إيقاف محرك NOVA. أعد فتح الشاشة.", plan)

        val system = "You are ${req.profile.persona}. Style: ${req.profile.style}."
        val futures: List<Pair<TaskType, Future<ProviderResult>>> = plan.chains.map { (task, chain) ->
            task to pool.submit(Callable { runChain(task, chain, req.text, system) })
        }
        val results = futures.map { (task, f) -> awaitChain(task, f) }
        return NovaResponse(merge(results), plan, results)
    }

    /** Runs one task's fallback chain within the chain's overall deadline. */
    private fun runChain(task: TaskType, chain: List<String>, prompt: String, system: String): ProviderResult {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeoutSeconds)
        val errors = mutableListOf<String>()
        for (name in chain) {
            val provider = registry.get(name) ?: continue
            val remaining = deadline - System.nanoTime()
            if (remaining <= 0) {
                errors += "$name: انتهت المهلة (${timeoutSeconds}ث)"
                break
            }
            val future = pool.submit(Callable { provider.generate(prompt, system) })
            try {
                val text = future.get(remaining, TimeUnit.NANOSECONDS)
                return ProviderResult(name, task, true, text)
            } catch (e: TimeoutException) {
                // The shared budget is spent, so later providers would not get any time either.
                future.cancel(true)
                errors += "$name: انتهت المهلة (${timeoutSeconds}ث)"
                break
            } catch (e: ExecutionException) {
                errors += "$name: ${describe(e.cause ?: e)}"
            } catch (e: InterruptedException) {
                future.cancel(true)
                Thread.currentThread().interrupt()
                errors += "$name: أُلغي الطلب"
                break
            }
        }
        return ProviderResult(
            chain.lastOrNull() ?: "none",
            task,
            false,
            error = errors.joinToString(" | ").ifEmpty { "لا يوجد مزود متاح" }
        )
    }

    private fun awaitChain(task: TaskType, f: Future<ProviderResult>): ProviderResult = try {
        // runChain is bounded by its own deadline, so this wait is bounded too.
        f.get()
    } catch (e: ExecutionException) {
        ProviderResult("none", task, false, error = describe(e.cause ?: e))
    } catch (e: InterruptedException) {
        // Propagate cancellation so the chain (and its HTTP call) stops instead of running on.
        f.cancel(true)
        Thread.currentThread().interrupt()
        ProviderResult("none", task, false, error = "أُلغي الطلب")
    }

    /** Message safe to show the user. Never a bare "null". */
    private fun describe(t: Throwable): String =
        t.message?.takeIf { it.isNotBlank() } ?: "خطأ غير متوقع (${t.javaClass.simpleName})"

    private fun merge(results: List<ProviderResult>): String {
        val ok = results.filter { it.ok }
        if (ok.isEmpty()) {
            return "تعذّر تنفيذ الطلب:\n" + results.joinToString("\n") { "• ${it.error}" }
        }
        if (ok.size == 1) return ok[0].text
        return ok.joinToString("\n\n") { "— ${it.task.name}:\n${it.text}" }
    }

    /** Stops accepting work, interrupts running provider calls, and releases pool threads. */
    override fun close() {
        pool.shutdownNow()
    }
}
