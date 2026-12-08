package com.example.novaai.core

class Router(
    private val registry: ProviderRegistry,
    private val routes: Map<TaskType, List<String>> = DEFAULT_ROUTES
) {
    companion object {
        const val MAX_PARALLEL = 3
        val DEFAULT_ROUTES: Map<TaskType, List<String>> = mapOf(
            TaskType.CODING to listOf("claude", "chatgpt", "gemini"),
            TaskType.CHAT to listOf("chatgpt", "claude", "gemini"),
            TaskType.ANALYSIS to listOf("chatgpt", "claude", "gemini"),
            TaskType.MEDIA to listOf("gemini", "chatgpt"),
            TaskType.GOOGLE to listOf("gemini", "chatgpt"),
            TaskType.NEWS to listOf("grok", "gemini", "chatgpt")
        )
    }

    fun plan(tasks: List<TaskType>, profile: UserProfile): Plan {
        val chains = LinkedHashMap<TaskType, List<String>>()
        for (t in tasks.take(MAX_PARALLEL)) {
            val order = (profile.preferences[t] ?: emptyList()) + (routes[t] ?: emptyList())
            val chain = order.distinct().filter { registry.get(it) != null }
            if (chain.isNotEmpty()) chains[t] = chain
        }
        return Plan("cloud", chains, "tasks=${tasks.map { it.name }}")
    }
}