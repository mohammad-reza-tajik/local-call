package com.localcall.ui

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputFilter
import android.text.TextWatcher
import android.view.View
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import com.localcall.R
import com.localcall.call.CallEngine
import com.localcall.chat.ChatLink
import com.localcall.chat.ChatMessage
import com.localcall.chat.ChatSession
import com.localcall.files.FileActions
import com.localcall.files.UriFileSource
import java.io.File

/** Everything on the chat screen: the message list, the composer, and file picking, opening and saving. */
@Suppress("DEPRECATION")
internal class ChatController(
    private val activity: Activity,
    private val engine: CallEngine,
    onBack: View.OnClickListener,
    onMute: View.OnClickListener,
    onCall: View.OnClickListener,
    onVideo: View.OnClickListener,
) : ChatAdapter.Actions {

    private val mainHandler = Handler(Looper.getMainLooper())

    private val root: View = activity.findViewById(R.id.screen_chat)
    private val avatar: AvatarView = activity.findViewById(R.id.chat_avatar)
    private val title: TextView = activity.findViewById(R.id.chat_title)
    private val subtitle: TextView = activity.findViewById(R.id.chat_subtitle)
    private val banner: View = activity.findViewById(R.id.chat_banner)
    private val empty: View = activity.findViewById(R.id.chat_empty)
    private val list: ListView = activity.findViewById(R.id.chat_list)
    private val input: EditText = activity.findViewById(R.id.chat_input)
    private val send: View = activity.findViewById(R.id.chat_send)
    private val mute: ImageButton = activity.findViewById(R.id.chat_mute)
    private val callButton: View = activity.findViewById(R.id.chat_call)
    private val videoButton: View = activity.findViewById(R.id.chat_video)
    private val adapter = ChatAdapter(activity, this)

    /** The received file the user is saving; remembered while the system "save as" screen is open. */
    private var pendingSavePath: String? = null

    init {
        list.adapter = adapter

        input.filters = arrayOf<InputFilter>(InputFilter.LengthFilter(ChatSession.MAX_TEXT_CHARS))
        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}

            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}

            override fun afterTextChanged(s: Editable?) {
                renderSend()
            }
        })
        send.setOnClickListener { sendText() }
        activity.findViewById<View>(R.id.chat_attach).setOnClickListener { pickFiles() }
        activity.findViewById<View>(R.id.chat_back).setOnClickListener(onBack)
        mute.setOnClickListener(onMute)
        callButton.setOnClickListener(onCall)
        videoButton.setOnClickListener(onVideo)
        renderSend()
        renderEmpty()
    }

    // region Screen

    fun isVisible(): Boolean = root.visibility == View.VISIBLE

    fun setVisible(visible: Boolean) {
        root.visibility = if (visible) View.VISIBLE else View.GONE
    }

    fun setInCall(inCall: Boolean) {
        mute.visibility = if (inCall) View.VISIBLE else View.GONE
        callButton.visibility = if (inCall) View.GONE else View.VISIBLE
        videoButton.visibility = callButton.visibility
    }

    fun setPeer(name: String) {
        avatar.setName(name)
        title.text = name
    }

    fun setSubtitle(text: CharSequence) {
        subtitle.text = text
    }

    fun setMuted(muted: Boolean) {
        mute.setBackgroundResource(if (muted) R.drawable.bg_btn_light else R.drawable.bg_btn_neutral)
        mute.setImageResource(if (muted) R.drawable.ic_mic_off_dark else R.drawable.ic_mic)
        mute.contentDescription = activity.getString(if (muted) R.string.call_unmute else R.string.call_mute)
    }

    /** The call ended: forget the draft and the conversation. */
    fun clear() {
        adapter.clear()
        input.setText("")
        banner.visibility = View.GONE
        renderEmpty()
    }

    // endregion

    // region Engine events

    fun onReset(messages: List<ChatMessage>, link: ChatLink) {
        adapter.setAll(messages)
        renderLink(link)
        renderEmpty()
        scrollToEnd()
    }

    fun onMessage(message: ChatMessage, added: Boolean) {
        adapter.upsert(message)
        renderEmpty()
        if (added && message.outgoing) scrollToEnd()
    }

    fun onLink(link: ChatLink) {
        renderLink(link)
    }

    // endregion

    // region Sending

    private fun sendText() {
        val text = input.text.toString()
        if (text.trim().isEmpty()) return
        engine.sendText(text)
        input.setText("")
        scrollToEnd()
    }

    private fun pickFiles() {
        try {
            activity.startActivityForResult(FileActions.pickIntent(), REQUEST_PICK)
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(activity, R.string.chat_pick_failed, Toast.LENGTH_SHORT).show()
        }
    }

    /** The picker returned. Files are opened on a background thread; a file that cannot be read shows as failed. */
    fun onPicked(data: Intent?) {
        if (data == null) return
        val uris = ArrayList<Uri>()
        if (Build.VERSION.SDK_INT >= 16) {
            val clip = data.clipData
            if (clip != null) {
                for (i in 0 until clip.itemCount) {
                    val uri = clip.getItemAt(i).uri
                    if (uri != null) uris.add(uri)
                }
            }
        }
        val single = data.data
        if (uris.isEmpty() && single != null) uris.add(single)
        if (uris.isEmpty()) return

        val app: Context = activity.applicationContext
        val worker = Thread({
            for (uri in uris) {
                try {
                    engine.sendFile(UriFileSource.open(app, uri))
                } catch (e: Exception) {
                    engine.sendFileFailed(uri.lastPathSegment ?: "file")
                }
            }
        }, "chat-pick")
        worker.isDaemon = true
        worker.start()
    }

    // endregion

    // region ChatAdapter.Actions

    override fun onOpen(message: ChatMessage) {
        val path = message.filePath
        if (path == null || !File(path).isFile) {
            toast(R.string.chat_file_missing)
        } else if (!FileActions.open(activity, path)) {
            toast(R.string.chat_no_app)
        }
    }

    override fun onSave(message: ChatMessage) {
        val path = message.filePath
        val name = message.fileName
        if (path == null || name == null || !File(path).isFile) {
            toast(R.string.chat_file_missing)
            return
        }
        pendingSavePath = path
        try {
            activity.startActivityForResult(FileActions.saveIntent(name), REQUEST_SAVE)
        } catch (e: ActivityNotFoundException) {
            pendingSavePath = null
            toast(R.string.chat_save_failed)
        }
    }

    override fun onCancel(message: ChatMessage) {
        engine.cancelTransfer(message.key)
    }

    /** The "save as" screen returned: copy the file there in the background. */
    fun onSaveTarget(data: Intent?) {
        val path = pendingSavePath
        pendingSavePath = null
        val target = data?.data
        if (path == null || target == null) return
        val app: Context = activity.applicationContext
        val worker = Thread({
            val message = try {
                FileActions.copyTo(app.contentResolver, path, target)
                R.string.chat_saved
            } catch (e: Exception) {
                R.string.chat_save_failed
            }
            mainHandler.post { Toast.makeText(app, message, Toast.LENGTH_SHORT).show() }
        }, "chat-save")
        worker.isDaemon = true
        worker.start()
    }

    // endregion

    private fun toast(message: Int) {
        Toast.makeText(activity, message, Toast.LENGTH_SHORT).show()
    }

    private fun renderSend() {
        val hasText = input.text.toString().trim().isNotEmpty()
        send.alpha = if (hasText) 1f else 0.4f
    }

    private fun renderEmpty() {
        empty.visibility = if (adapter.count == 0) View.VISIBLE else View.GONE
    }

    private fun renderLink(link: ChatLink) {
        banner.visibility = if (link == ChatLink.UNAVAILABLE) View.VISIBLE else View.GONE
    }

    private fun scrollToEnd() {
        list.post {
            if (adapter.count > 0) list.setSelection(adapter.count - 1)
        }
    }

    companion object {
        const val REQUEST_PICK = 2
        const val REQUEST_SAVE = 3
    }
}
