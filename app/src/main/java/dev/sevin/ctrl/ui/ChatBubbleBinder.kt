package dev.sevin.ctrl.ui

import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import dev.sevin.ctrl.ChatMessage
import dev.sevin.ctrl.R

object ChatBubbleBinder {
    fun bind(
        itemView: View,
        message: ChatMessage,
        expanded: Boolean,
        onToggle: (() -> Unit)? = null,
        compact: Boolean = false,
    ) {
        val wrap = itemView.findViewById<LinearLayout>(R.id.bubbleWrap)
        val bubble = itemView.findViewById<TextView>(R.id.bubble)
        val toggle = itemView.findViewById<TextView>(R.id.bubbleToggle)
        bubble.maxWidth = ((if (compact) 180 else 300) * wrap.resources.displayMetrics.density).toInt()
        val params = wrap.layoutParams as FrameLayout.LayoutParams
        params.gravity = if (ChatBubbleStyle.alignEnd(message.role)) Gravity.END else Gravity.START
        params.width = if (ChatBubbleStyle.isSystem(message.role)) {
            ViewGroup.LayoutParams.MATCH_PARENT
        } else {
            ViewGroup.LayoutParams.WRAP_CONTENT
        }
        wrap.layoutParams = params
        val collapsed = ChatBubbleStyle.needsCollapse(message.role, message.text) && !expanded
        bubble.text = ChatBubbleStyle.visibleText(message.role, message.text, expanded = !collapsed)
        val canCollapse = ChatBubbleStyle.needsCollapse(message.role, message.text)
        toggle.visibility = if (canCollapse) View.VISIBLE else View.GONE
        toggle.text = if (collapsed) "Show more" else "Show less"
        toggle.setOnClickListener { onToggle?.invoke() }
        when {
            ChatBubbleStyle.isUser(message.role) -> {
                wrap.setBackgroundResource(R.drawable.bg_bubble_user)
                bubble.setTextColor(wrap.context.getColor(R.color.ctrl_text))
                bubble.textSize = if (compact) 13f else 15f
            }
            ChatBubbleStyle.isSystem(message.role) -> {
                wrap.setBackgroundResource(R.drawable.bg_bubble_system)
                bubble.setTextColor(wrap.context.getColor(R.color.ctrl_muted))
                bubble.textSize = if (compact) 11f else 12f
            }
            else -> {
                wrap.setBackgroundResource(R.drawable.bg_bubble_assistant)
                bubble.setTextColor(wrap.context.getColor(R.color.ctrl_text))
                bubble.textSize = if (compact) 13f else 15f
            }
        }
    }

    fun inflate(parent: ViewGroup): View =
        LayoutInflater.from(parent.context).inflate(R.layout.item_chat, parent, false)
}
