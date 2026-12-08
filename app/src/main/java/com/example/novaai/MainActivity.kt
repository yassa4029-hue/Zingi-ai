package com.example.novaai

import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.GravityCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.drawerlayout.widget.DrawerLayout
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.novaai.chat.ChatMessage
import com.example.novaai.chat.ChatStore
import com.example.novaai.chat.Conversation
import com.example.novaai.chat.MessageAdapter
import com.example.novaai.chat.Role
import com.example.novaai.chat.color
import com.example.novaai.chat.dp
import com.example.novaai.chat.roundedBg
import com.example.novaai.core.GeminiKeyStore
import com.example.novaai.core.GeminiProvider
import com.example.novaai.core.NovaCore
import com.example.novaai.core.NovaRequest
import com.example.novaai.core.ProviderRegistry
import com.example.novaai.core.UserProfile
import java.util.UUID
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future

class MainActivity : AppCompatActivity() {

    private lateinit var core: NovaCore
    private lateinit var store: ChatStore
    private val profile = UserProfile("me")

    // One worker for network requests (never the main thread) and one for disk I/O.
    private val worker: ExecutorService = Executors.newSingleThreadExecutor { r -> Thread(r, "nova-request").apply { isDaemon = true } }
    private val io: ExecutorService = Executors.newSingleThreadExecutor { r -> Thread(r, "nova-io").apply { isDaemon = true } }

    private val conversations = ArrayList<Conversation>()
    private var currentId = UUID.randomUUID().toString()
    private val messages = ArrayList<ChatMessage>()

    private var pendingFuture: Future<*>? = null
    private var requestSeq = 0
    private var pending = false

    private lateinit var drawer: DrawerLayout
    private lateinit var adapter: MessageAdapter
    private lateinit var list: RecyclerView
    private lateinit var input: EditText
    private lateinit var sendBtn: ImageButton
    private lateinit var statusDot: View
    private lateinit var statusText: TextView
    private lateinit var emptyBox: LinearLayout
    private lateinit var emptyKeyBtn: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)

        val registry = ProviderRegistry()
        registry.register(GeminiProvider(apiKey = { GeminiKeyStore.read(applicationContext) }))
        core = NovaCore(registry)
        store = ChatStore(applicationContext)

        setContentView(buildUi())
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (drawer.isDrawerOpen(GravityCompat.START)) {
                    drawer.closeDrawer(GravityCompat.START)
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                    isEnabled = true
                }
            }
        })
        renderMessages()
        refreshStatus()

        io.execute {
            val loaded = store.load()
            runOnUiThread {
                if (!isDestroyed) {
                    conversations.clear(); conversations.addAll(loaded)
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
    }

    // ---------------------------------------------------------------- UI

    private fun buildUi(): View {
        val cBg = color(R.color.nova_bg)
        val cSurface = color(R.color.nova_surface)
        val cStroke = color(R.color.nova_stroke)
        val cText = color(R.color.nova_text)
        val cDim = color(R.color.nova_text_dim)
        val cPurple = color(R.color.nova_purple)

        drawer = DrawerLayout(this).apply { setBackgroundColor(cBg) }

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(cBg)
        }
        ViewCompat.setOnApplyWindowInsetsListener(content) { v, insets ->
            val sb = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            v.setPadding(sb.left, sb.top, sb.right, maxOf(sb.bottom, ime.bottom))
            insets
        }

        // Top bar
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(8), dp(16), dp(8))
        }
        val menu = ImageButton(this).apply {
            setImageResource(R.drawable.ic_menu)
            setBackgroundColor(Color.TRANSPARENT)
            contentDescription = "القائمة"
            setOnClickListener { drawer.openDrawer(GravityCompat.START) }
        }
        bar.addView(menu, LinearLayout.LayoutParams(dp(48), dp(48)))
        val titleCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titleCol.addView(TextView(this).apply {
            text = "NOVA AI"; setTextColor(cText); textSize = 20f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            letterSpacing = 0.08f
        })
        val statusRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        statusDot = View(this)
        statusRow.addView(statusDot, LinearLayout.LayoutParams(dp(8), dp(8)).apply { marginEnd = dp(6) })
        statusText = TextView(this).apply { setTextColor(cDim); textSize = 12f }
        statusRow.addView(statusText)
        titleCol.addView(statusRow)
        bar.addView(titleCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(8) })
        content.addView(bar)
        content.addView(View(this).apply { setBackgroundColor(cStroke) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1))

        // Chat area (list + empty state)
        val chatArea = FrameLayout(this)
        adapter = MessageAdapter(this)
        list = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@MainActivity).apply { stackFromEnd = true }
            adapter = this@MainActivity.adapter
            clipToPadding = false
            setPadding(0, dp(8), 0, dp(8))
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        chatArea.addView(list, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        emptyBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(32), 0, dp(32), 0)
        }
        emptyBox.addView(TextView(this).apply {
            text = "مرحبًا، أنا NOVA"; setTextColor(cText); textSize = 22f; gravity = Gravity.CENTER
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        })
        emptyBox.addView(TextView(this).apply {
            text = "اكتب رسالتك في الأسفل لبدء المحادثة."
            setTextColor(cDim); textSize = 15f; gravity = Gravity.CENTER
            setPadding(0, dp(8), 0, dp(16))
        })
        emptyKeyBtn = TextView(this).apply {
            text = "إضافة مفتاح Gemini"
            setTextColor(Color.WHITE); textSize = 15f; gravity = Gravity.CENTER
            background = roundedBg(color(R.color.nova_purple_dark), 20)
            setPadding(dp(20), dp(10), dp(20), dp(10))
            setOnClickListener { openSettings() }
        }
        emptyBox.addView(emptyKeyBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        chatArea.addView(emptyBox, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        content.addView(chatArea, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        // Input bar
        val inputBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.BOTTOM
            setPadding(dp(12), dp(8), dp(12), dp(10))
        }
        input = EditText(this).apply {
            hint = "اكتب رسالتك لـ NOVA…"
            setHintTextColor(cDim); setTextColor(cText); textSize = 16f
            background = roundedBg(cSurface, 24, cStroke, 1)
            setPadding(dp(18), dp(12), dp(18), dp(12))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            maxLines = 5
            imeOptions = EditorInfo.IME_FLAG_NO_ENTER_ACTION
            textDirection = View.TEXT_DIRECTION_FIRST_STRONG
            textAlignment = View.TEXT_ALIGNMENT_TEXT_START
        }
        inputBar.addView(input, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        sendBtn = ImageButton(this).apply {
            setImageResource(R.drawable.ic_send)
            contentDescription = "إرسال"
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
                intArrayOf(color(R.color.nova_purple_dark), cPurple)).apply { shape = GradientDrawable.OVAL }
            setOnClickListener { if (pending) stopPending() else send() }
        }
        inputBar.addView(sendBtn, LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginStart = dp(8) })
        content.addView(inputBar)

        drawer.addView(content, DrawerLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        drawer.addView(buildDrawer(), DrawerLayout.LayoutParams(dp(290), ViewGroup.LayoutParams.MATCH_PARENT, Gravity.START))
        return drawer
    }

    private fun buildDrawer(): View {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(color(R.color.nova_surface))
            setPadding(dp(8), dp(32), dp(8), dp(16))
            isClickable = true
        }
        ViewCompat.setOnApplyWindowInsetsListener(col) { v, insets ->
            val sb = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(dp(8), sb.top + dp(24), dp(8), sb.bottom + dp(16))
            insets
        }
        col.addView(TextView(this).apply {
            text = "NOVA AI"; setTextColor(color(R.color.nova_purple_light)); textSize = 22f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(dp(16), 0, dp(16), dp(20))
        })
        fun item(label: String, action: () -> Unit) {
            col.addView(TextView(this).apply {
                text = label; setTextColor(color(R.color.nova_text)); textSize = 16f
                setPadding(dp(16), dp(14), dp(16), dp(14))
                background = roundedBg(Color.TRANSPARENT, 12)
                isClickable = true
                setOnClickListener { drawer.closeDrawer(GravityCompat.START); action() }
            })
        }
        item("＋  محادثة جديدة") { newChat() }
        item("🕘  سجل المحادثات") { showHistory() }
        item("⚙  الإعدادات") { openSettings() }
        item("ⓘ  معلومات التطبيق") { showAbout() }
        return col
    }

    // ---------------------------------------------------------------- state

    private fun refreshStatus() {
        val hasKey = try { GeminiKeyStore.read(applicationContext).isNotEmpty() } catch (e: Exception) { false }
        val (dotColor, label) = when {
            pending -> color(R.color.nova_purple) to "NOVA تفكّر…"
            hasKey -> color(R.color.nova_ok) to "مفتاح Gemini محفوظ"
            else -> color(R.color.nova_error) to "مفتاح Gemini غير مضبوط"
        }
        statusDot.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(dotColor) }
        statusText.text = label
        emptyKeyBtn.visibility = if (hasKey) View.GONE else View.VISIBLE
    }

    private fun renderMessages() {
        adapter.setAll(messages)
        emptyBox.visibility = if (messages.isEmpty() && !pending) View.VISIBLE else View.GONE
        scrollToEnd()
    }

    private fun scrollToEnd() {
        val n = adapter.itemCount
        if (n > 0) list.smoothScrollToPosition(n - 1)
    }

    private fun setPending(on: Boolean) {
        pending = on
        adapter.setTyping(on)
        sendBtn.setImageResource(if (on) R.drawable.ic_stop else R.drawable.ic_send)
        sendBtn.contentDescription = if (on) "إيقاف" else "إرسال"
        emptyBox.visibility = if (messages.isEmpty() && !on) View.VISIBLE else View.GONE
        refreshStatus()
        scrollToEnd()
    }

    private fun addMessage(m: ChatMessage) {
        messages.add(m)
        adapter.add(m)
        emptyBox.visibility = View.GONE
        scrollToEnd()
    }

    // ---------------------------------------------------------------- actions

    private fun send() {
        val q = input.text.toString().trim()
        if (q.isEmpty() || pending) return
        input.setText("")
        addMessage(ChatMessage(Role.USER, q))
        persist()
        setPending(true)
        val seq = ++requestSeq
        pendingFuture = worker.submit(Runnable {
            var isError = false
            val reply = try {
                val resp = core.handle(NovaRequest(q, profile))
                isError = resp.results.isNotEmpty() && resp.results.none { it.ok }
                resp.text
            } catch (e: Exception) {
                isError = true
                "تعذّر تنفيذ الطلب: ${e.message ?: e.javaClass.simpleName}"
            }
            runOnUiThread {
                if (!isDestroyed && seq == requestSeq) {
                    setPending(false)
                    addMessage(ChatMessage(if (isError) Role.ERROR else Role.ASSISTANT, reply))
                    persist()
                }
            }
        })
    }

    private fun stopPending() {
        requestSeq++ // late results of the cancelled request are ignored
        pendingFuture?.cancel(true)
        pendingFuture = null
        setPending(false)
        addMessage(ChatMessage(Role.ERROR, "تم إيقاف الطلب."))
    }

    private fun newChat() {
        if (pending) stopPendingSilently()
        currentId = UUID.randomUUID().toString()
        messages.clear()
        renderMessages()
    }

    private fun stopPendingSilently() {
        requestSeq++
        pendingFuture?.cancel(true)
        pendingFuture = null
        setPending(false)
    }

    private fun persist() {
        val firstUser = messages.firstOrNull { it.role == Role.USER }?.text.orEmpty()
        val title = firstUser.replace('\n', ' ').take(40).ifEmpty { "محادثة" }
        val conv = Conversation(currentId, title, System.currentTimeMillis(), messages.toList())
        val idx = conversations.indexOfFirst { it.id == currentId }
        if (idx >= 0) conversations[idx] = conv else conversations.add(0, conv)
        val snapshot = conversations.sortedByDescending { it.updatedAt }
        io.execute { try { store.save(snapshot) } catch (_: Exception) { } }
    }

    private fun showHistory() {
        val sorted = conversations.sortedByDescending { it.updatedAt }
        if (sorted.isEmpty()) {
            AlertDialog.Builder(this).setTitle("سجل المحادثات")
                .setMessage("لا توجد محادثات محفوظة بعد.")
                .setPositiveButton("حسنًا", null).show()
            return
        }
        AlertDialog.Builder(this).setTitle("سجل المحادثات")
            .setItems(sorted.map { it.title }.toTypedArray()) { _, which ->
                val c = sorted[which]
                if (pending) stopPendingSilently()
                currentId = c.id
                messages.clear(); messages.addAll(c.messages)
                renderMessages()
            }
            .setNegativeButton("حذف الكل") { _, _ ->
                AlertDialog.Builder(this).setMessage("حذف كل المحادثات المحفوظة نهائيًا؟")
                    .setPositiveButton("حذف") { _, _ ->
                        conversations.clear()
                        io.execute { try { store.save(emptyList()) } catch (_: Exception) { } }
                        newChat()
                    }.setNegativeButton("إلغاء", null).show()
            }
            .setPositiveButton("إغلاق", null).show()
    }

    private fun openSettings() = startActivity(Intent(this, SettingsActivity::class.java))

    private fun showAbout() {
        val v = try { packageManager.getPackageInfo(packageName, 0).versionName } catch (e: Exception) { "?" }
        AlertDialog.Builder(this).setTitle("NOVA AI")
            .setMessage("الإصدار $v\nالنموذج الحالي: ${GeminiProvider.DEFAULT_MODEL}\nالمزوّد المتصل فعليًا: Gemini فقط.")
            .setPositiveButton("حسنًا", null).show()
    }

    override fun onDestroy() {
        worker.shutdownNow()
        io.shutdown()
        core.close()
        super.onDestroy()
    }
}
