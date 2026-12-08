package com.example.novaai

import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.example.novaai.chat.color
import com.example.novaai.chat.dp
import com.example.novaai.chat.roundedBg
import com.example.novaai.core.GeminiKeyStore
import com.example.novaai.core.GeminiProvider
import com.example.novaai.core.ProviderException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class SettingsActivity : AppCompatActivity() {

    private lateinit var status: TextView
    private lateinit var keyBox: EditText
    private lateinit var result: TextView
    private lateinit var testBtn: Button
    private val worker: ExecutorService = Executors.newSingleThreadExecutor { r -> Thread(r, "nova-settings").apply { isDaemon = true } }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)

        val cText = color(R.color.nova_text)
        val cDim = color(R.color.nova_text_dim)

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(24))
        }
        val scroll = ScrollView(this).apply {
            setBackgroundColor(color(R.color.nova_bg))
            isFillViewport = true
            addView(col)
        }
        ViewCompat.setOnApplyWindowInsetsListener(scroll) { v, insets ->
            val sb = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            v.setPadding(sb.left, sb.top, sb.right, maxOf(sb.bottom, ime.bottom))
            insets
        }

        col.addView(TextView(this).apply {
            text = "←  الإعدادات"; setTextColor(cText); textSize = 22f
            setTypeface(typeface, Typeface.BOLD)
            setPadding(0, dp(8), 0, dp(20))
            setOnClickListener { finish() }
        })

        col.addView(section("مفتاح Gemini API"))
        status = TextView(this).apply { textSize = 15f; setPadding(0, 0, 0, dp(10)) }
        col.addView(status)

        keyBox = EditText(this).apply {
            hint = "الصق المفتاح هنا"
            setHintTextColor(cDim); setTextColor(cText)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine(true)
            background = roundedBg(color(R.color.nova_surface), 14, color(R.color.nova_stroke), 1)
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        col.addView(keyBox, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val save = actionButton("حفظ المفتاح", true) { saveKey() }
        testBtn = actionButton("اختبار الاتصال", false) { testConnection() }
        val del = actionButton("حذف المفتاح", false) { confirmDelete() }
        for (b in listOf(save, testBtn, del)) {
            col.addView(b, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)).apply { topMargin = dp(10) })
        }
        result = TextView(this).apply { textSize = 14f; setTextColor(cDim); setPadding(0, dp(12), 0, 0) }
        col.addView(result)
        col.addView(TextView(this).apply {
            text = "يُحفظ المفتاح مشفّرًا عبر Android Keystore ولا تُعرض قيمته هنا، ولا يُنسخ إلى النسخ الاحتياطي السحابي."
            setTextColor(cDim); textSize = 13f; setPadding(0, dp(12), 0, dp(24))
        })

        col.addView(section("عن التطبيق"))
        val v = try { packageManager.getPackageInfo(packageName, 0).versionName } catch (e: Exception) { "?" }
        col.addView(TextView(this).apply {
            text = "NOVA AI — الإصدار $v\nالنموذج: ${GeminiProvider.DEFAULT_MODEL}\nالمظهر: داكن (AMOLED) فقط في هذه النسخة."
            setTextColor(cText); textSize = 15f; setLineSpacing(0f, 1.2f)
        })
        setContentView(scroll)
        refresh()
    }

    private fun section(t: String) = TextView(this).apply {
        text = t; setTextColor(color(R.color.nova_purple_light)); textSize = 14f
        setTypeface(typeface, Typeface.BOLD); setPadding(0, 0, 0, dp(8))
    }

    private fun actionButton(label: String, primary: Boolean, onClick: () -> Unit) = Button(this).apply {
        text = label; isAllCaps = false; setTextColor(Color.WHITE)
        background = if (primary) roundedBg(color(R.color.nova_purple_dark), 14)
        else roundedBg(color(R.color.nova_surface_high), 14, color(R.color.nova_stroke), 1)
        setOnClickListener { onClick() }
    }

    private fun hasKey() = try { GeminiKeyStore.read(applicationContext).isNotEmpty() } catch (e: Exception) { false }

    private fun refresh() {
        val ok = hasKey()
        status.text = if (ok) "● محفوظ (مشفّر)" else "● لا يوجد مفتاح محفوظ"
        status.setTextColor(color(if (ok) R.color.nova_ok else R.color.nova_error))
    }

    private fun saveKey() {
        val k = keyBox.text.toString().trim()
        if (k.isEmpty() || k.any { it.isWhitespace() }) {
            result.setTextColor(color(R.color.nova_error)); result.text = "المفتاح فارغ أو يحتوي على مسافات."; return
        }
        try {
            GeminiKeyStore.save(applicationContext, k)
            keyBox.setText("")
            result.setTextColor(color(R.color.nova_ok)); result.text = "تم حفظ المفتاح بأمان."
        } catch (e: Exception) {
            result.setTextColor(color(R.color.nova_error)); result.text = "تعذّر حفظ المفتاح بأمان. حاول مرة أخرى."
        }
        refresh()
    }

    private fun confirmDelete() {
        if (!hasKey()) { result.setTextColor(color(R.color.nova_text_dim)); result.text = "لا يوجد مفتاح لحذفه."; return }
        AlertDialog.Builder(this).setMessage("حذف مفتاح Gemini المحفوظ؟")
            .setPositiveButton("حذف") { _, _ ->
                GeminiKeyStore.delete(applicationContext)
                result.setTextColor(color(R.color.nova_text_dim)); result.text = "تم حذف المفتاح."
                refresh()
            }.setNegativeButton("إلغاء", null).show()
    }

    /** Sends one real, minimal request through GeminiProvider using the typed key or the saved one. */
    private fun testConnection() {
        val typed = keyBox.text.toString().trim()
        val appCtx = applicationContext
        testBtn.isEnabled = false
        result.setTextColor(color(R.color.nova_text_dim)); result.text = "جارٍ الاختبار…"
        worker.execute {
            val msg: String
            var good = false
            try {
                val key = typed.ifEmpty { GeminiKeyStore.read(appCtx) }
                GeminiProvider(apiKey = { key }, maxAttempts = 2).generate("Reply with the single word: OK", "You are a connectivity test.")
                msg = "الاتصال بـ Gemini ناجح."; good = true
            } catch (e: ProviderException) {
                msg = e.message ?: "فشل الاتصال."
            } catch (e: Exception) {
                msg = "فشل الاختبار: ${e.javaClass.simpleName}"
            }
            runOnUiThread {
                if (!isDestroyed) {
                    testBtn.isEnabled = true
                    result.setTextColor(color(if (good) R.color.nova_ok else R.color.nova_error))
                    result.text = msg
                }
            }
        }
    }

    override fun onDestroy() {
        worker.shutdownNow()
        super.onDestroy()
    }
}
