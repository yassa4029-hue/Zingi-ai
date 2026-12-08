package com.example.novaai.core

enum class TaskType { CODING, ANALYSIS, CHAT, MEDIA, GOOGLE, NEWS }

data class UserProfile(
    val userId: String,
    val persona: String = "NOVA",
    val style: String = "balanced",
    val preferences: Map<TaskType, List<String>> = emptyMap()
)

data class NovaRequest(
    val text: String,
    val profile: UserProfile,
    val attachments: List<String> = emptyList()
)

data class ProviderResult(
    val provider: String,
    val task: TaskType,
    val ok: Boolean,
    val text: String = "",
    val error: String = ""
)

data class Plan(
    val location: String,
    val chains: Map<TaskType, List<String>> = emptyMap(),
    val reason: String = ""
)

data class NovaResponse(
    val text: String,
    val plan: Plan,
    val results: List<ProviderResult> = emptyList()
)