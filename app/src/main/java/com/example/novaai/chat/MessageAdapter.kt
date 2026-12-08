package com.example.novaai.chat

import android.animation.ObjectAnimator
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.text.method.LinkMovementMethod
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.example.novaai.R

class MessageAdapter(private val ctx: Context) : RecyclerView.Adapter<MessageAdapter.VH>() {

    private val items = ArrayList<ChatMessage>()
    private var typing = false

    private val cText = ctx.color(R.color.nova_text)
    private val cDim = ctx.color(R.color.nova_text_dim)
    private val cErr = ctx.color(R.color.nova_error)
    private val cPurple = ctx.color(R.color.nova_purple)
    private val cPurpleDark = ctx.color(R.color.nova_purple_dark)
    private val cLight = ctx.color(R.color.nova_purple_light)
    private val cSurface = ctx.color(R.color.nova_surface)
    private val cHigh = ctx.color(R.color.nova_surface_high)
    private val cStroke = ctx.color(R.color.nova_stroke)

    class VH(val row: FrameLayout, val text: TextView) : RecyclerView.ViewHolder(row) {
        var pulse: ObjectAnimator? = null
    }

    fun setAll(list: List<ChatMessage>) {
        items.clear(); items.addAll(list)
        notifyDataSetChanged()
    }

    fun add(m: ChatMessage) {
        items.add(m)
        notifyItemInserted(items.size - 1)
    }

    fun setTyping(on: Boolean) {
        if (typing == on) return
        typing = on
        if (on) notifyItemInserted(items.size) else notifyItemRemoved(items.size)
    }

    override fun getItemCount() = items.size + if (typing) 1 else 0
    override fun getItemViewType(position: Int) = if (position >= items.size) 3 else items[position].role.ordinal

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val row = FrameLayout(ctx).apply {
            layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            setPadding(ctx.dp(12), ctx.dp(4), ctx.dp(12), ctx.dp(4))
        }
        val tv = TextView(ctx).apply {
            textSize = 16f
            setLineSpacing(0f, 1.15f)
            textDirection = View.TEXT_DIRECTION_FIRST_STRONG
            textAlignment = View.TEXT_ALIGNMENT_TEXT_START
            setPadding(ctx.dp(14), ctx.dp(10), ctx.dp(14), ctx.dp(10))
        }
        val maxW = (ctx.resources.displayMetrics.widthPixels * 0.86f).toInt()
        tv.maxWidth = maxW
        val lp = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        when (viewType) {
            Role.USER.ordinal -> {
                lp.gravity = Gravity.END
                tv.setTextColor(0xFFFFFFFF.toInt())
                tv.background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(cPurpleDark, cPurple))
                    .apply { cornerRadius = ctx.dp(18).toFloat() }
                tv.setTextIsSelectable(true)
            }
            Role.ASSISTANT.ordinal -> {
                lp.gravity = Gravity.START
                tv.setTextColor(cText)
                tv.background = ctx.roundedBg(cSurface, 18, cStroke, 1)
                tv.setTextIsSelectable(true)
                tv.movementMethod = LinkMovementMethod.getInstance()
            }
            Role.ERROR.ordinal -> {
                lp.gravity = Gravity.START
                tv.setTextColor(cErr)
                tv.background = ctx.roundedBg(cHigh, 18, cErr, 1)
                tv.setTextIsSelectable(true)
            }
            else -> { // typing
                lp.gravity = Gravity.START
                tv.setTextColor(cLight)
                tv.textSize = 18f
                tv.text = "● ● ●"
                tv.background = ctx.roundedBg(cSurface, 18, cStroke, 1)
            }
        }
        row.addView(tv, lp)
        return VH(row, tv)
    }

    override fun onBindViewHolder(h: VH, position: Int) {
        if (position >= items.size) return
        val m = items[position]
        h.text.text = if (m.role == Role.ASSISTANT)
            MarkdownRenderer.render(m.text, cHigh, cLight, cLight) else m.text
    }

    override fun onViewAttachedToWindow(h: VH) {
        if (h.itemViewType == 3) {
            h.pulse = ObjectAnimator.ofFloat(h.text, View.ALPHA, 1f, 0.35f).apply {
                duration = 700; repeatCount = ObjectAnimator.INFINITE; repeatMode = ObjectAnimator.REVERSE; start()
            }
        }
    }

    override fun onViewDetachedFromWindow(h: VH) {
        h.pulse?.cancel(); h.pulse = null; h.text.alpha = 1f
    }
}
