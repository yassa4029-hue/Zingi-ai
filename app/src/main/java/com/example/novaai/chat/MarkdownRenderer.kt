package com.example.novaai.chat

import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan

/** Small, dependency-free Markdown subset: headings, bold, italic, inline/fenced code, lists, quotes. */
object MarkdownRenderer {
    private val INLINE = Regex("""\*\*(.+?)\*\*|`([^`\n]+)`|(?<![*\w])\*(?!\s)([^*\n]+?)(?<!\s)\*(?![*\w])""")
    private val HEADING = Regex("""^\s{0,3}(#{1,6})\s+(.*)$""")
    private val BULLET = Regex("""^(\s*)[-*+]\s+(.*)$""")
    private val RULE = Regex("""^\s*([-*_])(\s*\1){2,}\s*$""")
    private const val FLAG = Spanned.SPAN_EXCLUSIVE_EXCLUSIVE

    fun render(src: String, codeBg: Int, codeFg: Int, accent: Int): CharSequence {
        val out = SpannableStringBuilder()
        var inCode = false
        for (raw in src.replace("\r\n", "\n").split("\n")) {
            if (raw.trimStart().startsWith("```")) {
                inCode = !inCode
                continue
            }
            if (inCode) {
                val s = out.length
                out.append(raw)
                out.setSpan(TypefaceSpan("monospace"), s, out.length, FLAG)
                out.setSpan(BackgroundColorSpan(codeBg), s, out.length, FLAG)
                out.setSpan(ForegroundColorSpan(codeFg), s, out.length, FLAG)
                out.setSpan(RelativeSizeSpan(0.92f), s, out.length, FLAG)
                out.append('\n')
                continue
            }
            val heading = HEADING.find(raw)
            val bullet = BULLET.find(raw)
            when {
                heading != null -> {
                    val s = out.length
                    appendInline(out, heading.groupValues[2].trim(), codeBg, codeFg)
                    val size = (1.4f - 0.1f * (heading.groupValues[1].length - 1)).coerceAtLeast(1.05f)
                    out.setSpan(StyleSpan(Typeface.BOLD), s, out.length, FLAG)
                    out.setSpan(RelativeSizeSpan(size), s, out.length, FLAG)
                    out.setSpan(ForegroundColorSpan(accent), s, out.length, FLAG)
                }
                RULE.matches(raw) -> out.append("──────────")
                bullet != null -> {
                    out.append("  ".repeat(bullet.groupValues[1].length / 2)).append("• ")
                    appendInline(out, bullet.groupValues[2], codeBg, codeFg)
                }
                raw.trimStart().startsWith(">") -> {
                    out.append("│ ")
                    appendInline(out, raw.trimStart().removePrefix(">").trim(), codeBg, codeFg)
                }
                else -> appendInline(out, raw, codeBg, codeFg)
            }
            out.append('\n')
        }
        while (out.isNotEmpty() && out[out.length - 1] == '\n') out.delete(out.length - 1, out.length)
        return out
    }

    private fun appendInline(out: SpannableStringBuilder, text: String, codeBg: Int, codeFg: Int) {
        var last = 0
        for (m in INLINE.findAll(text)) {
            out.append(text, last, m.range.first)
            val s = out.length
            when {
                m.groups[1] != null -> {
                    out.append(m.groupValues[1])
                    out.setSpan(StyleSpan(Typeface.BOLD), s, out.length, FLAG)
                }
                m.groups[2] != null -> {
                    out.append(m.groupValues[2])
                    out.setSpan(TypefaceSpan("monospace"), s, out.length, FLAG)
                    out.setSpan(BackgroundColorSpan(codeBg), s, out.length, FLAG)
                    out.setSpan(ForegroundColorSpan(codeFg), s, out.length, FLAG)
                }
                else -> {
                    out.append(m.groupValues[3])
                    out.setSpan(StyleSpan(Typeface.ITALIC), s, out.length, FLAG)
                }
            }
            last = m.range.last + 1
        }
        out.append(text, last, text.length)
    }
}
