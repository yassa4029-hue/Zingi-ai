package com.example.novaai.core

class Classifier {
    private val rules: List<Pair<TaskType, Regex>> = listOf(
        TaskType.CODING to Regex("\\b(code|bug|function|python|kotlin|dart|flutter|api|script|compile|debug)\\b|كود|برمج|دالة|سكربت", RegexOption.IGNORE_CASE),
        TaskType.NEWS to Regex("\\b(news|latest|today|trending|breaking)\\b|أخبار|اخبار|آخر|اليوم|مستجدات|ترند", RegexOption.IGNORE_CASE),
        TaskType.GOOGLE to Regex("\\b(gmail|google|youtube|drive|maps|calendar)\\b|جوجل|قوقل|يوتيوب|خرائط", RegexOption.IGNORE_CASE),
        TaskType.MEDIA to Regex("\\b(image|video|photo|audio|picture)\\b|صورة|فيديو|صوت|مقطع", RegexOption.IGNORE_CASE),
        TaskType.ANALYSIS to Regex("\\b(analy[sz]e|compare|summar|explain|plan)\\b|حلل|قارن|لخص|اشرح|خطة", RegexOption.IGNORE_CASE)
    )

    fun classify(req: NovaRequest): List<TaskType> {
        val found = rules.filter { it.second.containsMatchIn(req.text) }.map { it.first }.toMutableList()
        if (req.attachments.isNotEmpty() && TaskType.MEDIA !in found) found.add(TaskType.MEDIA)
        return if (found.isEmpty()) listOf(TaskType.CHAT) else found
    }
}
