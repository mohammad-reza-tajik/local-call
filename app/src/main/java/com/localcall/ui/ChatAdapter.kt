package com.localcall.ui

import android.content.Context
import android.text.format.DateFormat
import android.text.format.Formatter
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import com.localcall.R
import com.localcall.chat.ChatMessage
import com.localcall.files.FileActions
import java.util.Date

/** Chat bubbles: mine on the right in the accent colour, theirs on the left. */
internal class ChatAdapter(private val context: Context, private val actions: Actions) : BaseAdapter() {

    interface Actions {
        fun onOpen(message: ChatMessage)

        fun onSave(message: ChatMessage)

        fun onCancel(message: ChatMessage)
    }

    private val inflater = LayoutInflater.from(context)
    private val items = ArrayList<ChatMessage>()
    private val farPadding: Int
    private val nearPadding: Int

    init {
        val density = context.resources.displayMetrics.density
        farPadding = Math.round(56 * density)
        nearPadding = Math.round(12 * density)
    }

    fun setAll(messages: List<ChatMessage>) {
        items.clear()
        items.addAll(messages)
        notifyDataSetChanged()
    }

    /** Adds the message, or replaces the one with the same key. Never moves a finished message back to "in progress". */
    fun upsert(message: ChatMessage) {
        for (i in items.indices.reversed()) {
            val existing = items[i]
            if (existing.key != message.key || existing.outgoing != message.outgoing) continue
            if (!existing.isActive && message.isActive) return // A late, stale update.
            items[i] = message
            notifyDataSetChanged()
            return
        }
        items.add(message)
        notifyDataSetChanged()
    }

    fun clear() {
        if (items.isEmpty()) return
        items.clear()
        notifyDataSetChanged()
    }

    override fun getCount(): Int = items.size

    override fun getItem(position: Int): ChatMessage = items[position]

    override fun getItemId(position: Int): Long {
        val m = items[position]
        return m.key * 2 + (if (m.outgoing) 1 else 0)
    }

    override fun hasStableIds(): Boolean = true

    override fun areAllItemsEnabled(): Boolean = false

    override fun isEnabled(position: Int): Boolean = false

    override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
        val row = convertView ?: inflater.inflate(R.layout.item_message, parent, false)
        val m = items[position]

        val bubble = row.findViewById<View>(R.id.msg_bubble)
        val text = row.findViewById<TextView>(R.id.msg_text)
        val file = row.findViewById<View>(R.id.msg_file)
        val meta = row.findViewById<TextView>(R.id.msg_meta)

        val main = if (m.outgoing) OUT_TEXT else IN_TEXT
        val dim = if (m.outgoing) OUT_DIM else IN_DIM

        row.setPadding(
            if (m.outgoing) farPadding else nearPadding, row.paddingTop,
            if (m.outgoing) nearPadding else farPadding, row.paddingBottom,
        )
        val params = bubble.layoutParams as FrameLayout.LayoutParams
        params.gravity = if (m.outgoing) Gravity.RIGHT else Gravity.LEFT
        bubble.layoutParams = params
        bubble.setBackgroundResource(if (m.outgoing) R.drawable.bg_bubble_out else R.drawable.bg_bubble_in)

        if (m.kind == ChatMessage.Kind.TEXT) {
            text.visibility = View.VISIBLE
            file.visibility = View.GONE
            text.text = m.text
            text.setTextColor(main)
        } else {
            text.visibility = View.GONE
            file.visibility = View.VISIBLE
            bindFile(row, m, main, dim)
        }

        meta.setTextColor(dim)
        meta.text = metaFor(m)
        return row
    }

    private fun bindFile(row: View, m: ChatMessage, main: Int, dim: Int) {
        val icon = row.findViewById<ImageView>(R.id.msg_file_icon)
        val name = row.findViewById<TextView>(R.id.msg_file_name)
        val info = row.findViewById<TextView>(R.id.msg_file_info)
        val progress = row.findViewById<LineProgressView>(R.id.msg_progress)
        val actionsRow = row.findViewById<View>(R.id.msg_actions)
        val primary = row.findViewById<TextView>(R.id.msg_action_primary)
        val secondary = row.findViewById<TextView>(R.id.msg_action_secondary)

        icon.setBackgroundResource(if (m.outgoing) R.drawable.bg_file_tile_out else R.drawable.bg_file_tile_in)
        icon.setImageResource(if (m.outgoing) R.drawable.ic_file_dark else R.drawable.ic_file)
        name.text = m.fileName
        name.setTextColor(main)
        info.setTextColor(dim)

        val size = Formatter.formatShortFileSize(context, maxOf(0L, m.fileSize))
        info.text = when (m.status) {
            ChatMessage.Status.QUEUED -> context.getString(R.string.chat_file_waiting, size)
            ChatMessage.Status.TRANSFERRING -> context.getString(
                R.string.chat_file_progress,
                Formatter.formatShortFileSize(context, m.transferred), size, m.percent(),
            )
            ChatMessage.Status.DONE ->
                context.getString(if (m.outgoing) R.string.chat_file_sent else R.string.chat_file_received, size)
            ChatMessage.Status.FAILED -> context.getString(R.string.chat_file_failed, size)
            ChatMessage.Status.CANCELLED -> context.getString(R.string.chat_file_cancelled, size)
        }

        val showProgress = m.status == ChatMessage.Status.TRANSFERRING
        progress.visibility = if (showProgress) View.VISIBLE else View.GONE
        if (showProgress) {
            progress.setColors(
                if (m.outgoing) OUT_TRACK else IN_TRACK,
                if (m.outgoing) OUT_TEXT else ACCENT,
            )
            progress.setPercent(m.percent())
        }

        primary.visibility = View.GONE
        secondary.visibility = View.GONE
        val actionColor = if (m.outgoing) OUT_TEXT else ACCENT
        primary.setTextColor(actionColor)
        secondary.setTextColor(actionColor)

        val canCancel = m.outgoing && m.isActive
        val canUse = !m.outgoing && m.status == ChatMessage.Status.DONE && m.filePath != null
        if (canCancel) {
            show(primary, R.string.chat_action_cancel) { actions.onCancel(m) }
        } else if (canUse) {
            show(primary, R.string.chat_action_open) { actions.onOpen(m) }
            if (FileActions.canSaveCopy()) {
                show(secondary, R.string.chat_action_save) { actions.onSave(m) }
            }
        }
        actionsRow.visibility = if (canCancel || canUse) View.VISIBLE else View.GONE
    }

    private fun show(button: TextView, label: Int, onClick: () -> Unit) {
        button.setText(label)
        button.setOnClickListener { onClick() }
        button.visibility = View.VISIBLE
    }

    private fun metaFor(m: ChatMessage): String {
        val time = DateFormat.getTimeFormat(context).format(Date(m.time))
        if (!m.outgoing) return time
        if (m.kind == ChatMessage.Kind.TEXT) {
            return when (m.status) {
                ChatMessage.Status.DONE -> time + " · " + context.getString(R.string.chat_delivered)
                ChatMessage.Status.FAILED -> time + " · " + context.getString(R.string.chat_not_sent)
                else -> time + " · " + context.getString(R.string.chat_sending)
            }
        }
        return if (m.status == ChatMessage.Status.FAILED) time + " · " + context.getString(R.string.chat_not_sent) else time
    }

    private companion object {
        const val OUT_TEXT = 0xFF04201C.toInt()
        const val OUT_DIM = 0xA004201C.toInt()
        const val OUT_TRACK = 0x33041F1C
        const val IN_TEXT = 0xFFF1F5F9.toInt()
        const val IN_DIM = 0xFF94A3B8.toInt()
        const val IN_TRACK = 0x26FFFFFF
        const val ACCENT = 0xFF2DD4BF.toInt()
    }
}
