package com.example.novaai.core

interface NoteStore {
    fun addNote(user: String, text: String)
    fun notes(user: String): List<String>
}

// تخزين في الذاكرة حاليا. سيُستبدل بـ SQLite في مرحلة لاحقة دون تغيير باقي الكود.
class InMemoryNoteStore : NoteStore {
    private val data = HashMap<String, MutableList<String>>()
    override fun addNote(user: String, text: String) { data.getOrPut(user) { mutableListOf() }.add(text) }
    override fun notes(user: String): List<String> = data[user] ?: emptyList()
}

class LocalHandler(private val store: NoteStore) {
    fun tryHandle(req: NovaRequest): String? {
        val t = req.text.trim()
        val u = req.profile.userId
        if (t.startsWith("/note ")) {
            store.addNote(u, t.removePrefix("/note ").trim())
            return "تم حفظ الملاحظة."
        }
        if (t == "/notes") {
            val n = store.notes(u)
            return if (n.isEmpty()) "لا توجد ملاحظات."
            else n.mapIndexed { i, s -> "${i + 1}. $s" }.joinToString("\n")
        }
        return null
    }
}