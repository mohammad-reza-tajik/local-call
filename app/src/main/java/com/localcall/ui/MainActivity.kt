package com.localcall.ui

import android.Manifest
import android.app.Activity
import android.app.Dialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import com.localcall.LocalCallApp
import com.localcall.R
import com.localcall.call.CallEngine
import com.localcall.call.CallState
import com.localcall.call.Notice
import com.localcall.call.Peer
import com.localcall.chat.ChatLink
import com.localcall.chat.ChatMessage
import com.localcall.data.IdentityRepository
import java.util.Locale

/** The only screen: a peers list while idle, and the call controls while a call is in progress. */
@Suppress("DEPRECATION")
class MainActivity : Activity(), CallEngine.Listener {

    private lateinit var engine: CallEngine
    private lateinit var identityRepository: IdentityRepository
    private val timerHandler = Handler(Looper.getMainLooper())

    private lateinit var adapter: PeerAdapter
    private lateinit var peersScreen: View
    private lateinit var callScreen: View
    private lateinit var visibleAs: TextView

    private lateinit var callAvatar: AvatarView
    private lateinit var callName: TextView
    private lateinit var callStatus: TextView
    private lateinit var controlsIncoming: View
    private lateinit var controlsActive: View
    private lateinit var controlsEnd: View
    private lateinit var muteButton: ImageButton
    private lateinit var muteLabel: TextView
    private lateinit var speakerButton: ImageButton
    private lateinit var chatBadge: TextView
    private lateinit var chat: ChatController

    /** The person asked for the chat screen; it only shows while a call is active. */
    private var chatWanted = false
    private var started = false

    private var muted = false
    private var speaker = false
    private var callState = CallState.idle()

    private val timerTick = object : Runnable {
        override fun run() {
            if (callState.kind != CallState.Kind.ACTIVE) return
            val seconds = maxOf(0L, (SystemClock.elapsedRealtime() - callState.startedAt) / 1000)
            val time = String.format(Locale.US, "%02d:%02d", seconds / 60, seconds % 60)
            callStatus.text = time
            chat.setSubtitle(time)
            timerHandler.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        // Hardware volume keys control the call volume.
        volumeControlStream = AudioManager.STREAM_VOICE_CALL

        val app = LocalCallApp.from(this)
        engine = app.engine
        identityRepository = app.identityRepository

        bindPeersScreen()
        bindCallScreen()
        bindChatScreen()
        if (savedInstanceState != null) chatWanted = savedInstanceState.getBoolean(STATE_CHAT, false)
        renderCall(CallState.idle())

        if (savedInstanceState == null) requestPermissionsIfNeeded()
    }

    override fun onStart() {
        super.onStart()
        started = true
        refreshVisibleAs()
        engine.setListener(this)
        engine.setAppVisible(true)
        syncChatOpen()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_CHAT, chatWanted)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        if (requestCode == ChatController.REQUEST_PICK) {
            chat.onPicked(data)
        } else if (requestCode == ChatController.REQUEST_SAVE) {
            chat.onSaveTarget(data)
        }
    }

    override fun onBackPressed() {
        if (chat.isVisible()) {
            setChatWanted(false)
        } else {
            super.onBackPressed()
        }
    }

    override fun onStop() {
        super.onStop()
        started = false
        timerHandler.removeCallbacks(timerTick)
        engine.setChatOpen(false)
        engine.setAppVisible(false)
        engine.setListener(null)
    }

    // region Setup

    private fun bindPeersScreen() {
        peersScreen = findViewById(R.id.screen_peers)
        visibleAs = findViewById(R.id.visible_as)

        adapter = PeerAdapter(this) { peer: Peer -> engine.call(peer) }
        val list = findViewById<ListView>(R.id.peers_list)
        list.emptyView = findViewById(R.id.peers_empty)
        list.adapter = adapter

        findViewById<View>(R.id.rename_button).setOnClickListener { showRenameDialog() }
    }

    private fun bindCallScreen() {
        callScreen = findViewById(R.id.screen_call)
        callAvatar = findViewById(R.id.call_avatar)
        callName = findViewById(R.id.call_name)
        callStatus = findViewById(R.id.call_status)
        controlsIncoming = findViewById(R.id.controls_incoming)
        controlsActive = findViewById(R.id.controls_active)
        controlsEnd = findViewById(R.id.controls_end)
        muteButton = findViewById(R.id.mute_button)
        muteLabel = findViewById(R.id.mute_label)
        speakerButton = findViewById(R.id.speaker_button)

        findViewById<View>(R.id.accept_button).setOnClickListener { engine.accept() }
        val hangup = View.OnClickListener { engine.hangup() }
        findViewById<View>(R.id.decline_button).setOnClickListener(hangup)
        findViewById<View>(R.id.end_button).setOnClickListener(hangup)

        muteButton.setOnClickListener { engine.setMuted(!muted) }
        speakerButton.setOnClickListener { engine.setSpeaker(!speaker) }
        chatBadge = findViewById(R.id.chat_badge)
        findViewById<View>(R.id.chat_button).setOnClickListener { setChatWanted(true) }
    }

    private fun bindChatScreen() {
        chat = ChatController(
            this,
            engine,
            View.OnClickListener { setChatWanted(false) },
            View.OnClickListener { engine.setMuted(!muted) },
        )
    }

    private fun setChatWanted(wanted: Boolean) {
        chatWanted = wanted
        renderCall(callState)
    }

    private fun syncChatOpen() {
        engine.setChatOpen(started && chat.isVisible())
    }

    private fun hideKeyboard() {
        val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager?
        val focus = currentFocus
        if (imm != null && focus != null) imm.hideSoftInputFromWindow(focus.windowToken, 0)
    }

    private fun requestPermissionsIfNeeded() {
        if (Build.VERSION.SDK_INT < 23) return // Granted at install time.
        val missing = ArrayList<String>()
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            missing.add(Manifest.permission.RECORD_AUDIO)
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            missing.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (missing.isNotEmpty()) {
            requestPermissions(missing.toTypedArray(), REQUEST_PERMISSIONS)
        }
    }

    // endregion

    // region CallEngine.Listener (main thread)

    override fun onPeersChanged(peers: List<Peer>) {
        adapter.setPeers(peers)
    }

    override fun onCallStateChanged(state: CallState) {
        if (state.kind != CallState.Kind.ACTIVE) chatWanted = false
        renderCall(state)
    }

    override fun onChatReset(messages: List<ChatMessage>, link: ChatLink, unread: Int) {
        chat.onReset(messages, link)
        renderBadge(unread)
        if (messages.isEmpty() && callState.isIdle) chat.clear()
    }

    override fun onChatMessage(message: ChatMessage, added: Boolean) {
        chat.onMessage(message, added)
    }

    override fun onChatLink(link: ChatLink) {
        chat.onLink(link)
    }

    override fun onChatUnread(unread: Int) {
        renderBadge(unread)
    }

    override fun onAudioOptionsChanged(muted: Boolean, speaker: Boolean) {
        this.muted = muted
        this.speaker = speaker
        renderAudioButtons()
        chat.setMuted(muted)
    }

    override fun onNotice(notice: Notice) {
        Toast.makeText(this, messageFor(notice), Toast.LENGTH_SHORT).show()
    }

    // endregion

    // region Rendering

    private fun renderCall(state: CallState) {
        callState = state
        val idle = state.isIdle
        val showChat = chatWanted && state.kind == CallState.Kind.ACTIVE
        peersScreen.visibility = if (idle) View.VISIBLE else View.GONE
        callScreen.visibility = if (idle || showChat) View.GONE else View.VISIBLE
        chat.setVisible(showChat)
        if (!showChat) hideKeyboard()
        syncChatOpen()
        timerHandler.removeCallbacks(timerTick)
        val peer = state.peer
        if (idle || peer == null) {
            chat.clear()
            return
        }

        chat.setPeer(peer.name)
        callAvatar.setName(peer.name)
        callName.text = peer.name
        controlsIncoming.visibility = if (state.kind == CallState.Kind.INCOMING) View.VISIBLE else View.GONE
        controlsActive.visibility = if (state.kind == CallState.Kind.ACTIVE) View.VISIBLE else View.GONE
        controlsEnd.visibility = if (state.kind == CallState.Kind.INCOMING) View.GONE else View.VISIBLE

        when (state.kind) {
            CallState.Kind.INCOMING -> callStatus.setText(R.string.call_incoming)
            CallState.Kind.OUTGOING -> callStatus.setText(R.string.call_calling)
            CallState.Kind.ACTIVE -> timerTick.run()
            CallState.Kind.IDLE -> Unit
        }
    }

    private fun renderBadge(unread: Int) {
        chatBadge.visibility = if (unread > 0) View.VISIBLE else View.GONE
        chatBadge.text = if (unread > 99) "99+" else unread.toString()
    }

    private fun renderAudioButtons() {
        muteButton.setBackgroundResource(if (muted) R.drawable.bg_btn_light else R.drawable.bg_btn_neutral)
        muteButton.setImageResource(if (muted) R.drawable.ic_mic_off_dark else R.drawable.ic_mic)
        muteLabel.setText(if (muted) R.string.call_unmute else R.string.call_mute)

        speakerButton.setBackgroundResource(if (speaker) R.drawable.bg_btn_light else R.drawable.bg_btn_neutral)
        speakerButton.setImageResource(if (speaker) R.drawable.ic_volume_up_dark else R.drawable.ic_volume_up)
    }

    private fun refreshVisibleAs() {
        visibleAs.text = getString(R.string.peers_visible_as, identityRepository.get().name)
    }

    private fun messageFor(notice: Notice): Int = when (notice) {
        Notice.REJECTED -> R.string.notice_rejected
        Notice.NO_ANSWER -> R.string.notice_no_answer
        Notice.MISSED -> R.string.notice_missed
        Notice.REMOTE_ENDED -> R.string.notice_remote_ended
        Notice.CONNECTION_LOST -> R.string.notice_connection_lost
        Notice.MIC_ERROR -> R.string.notice_mic_error
        Notice.NO_PERMISSION -> R.string.notice_permission_denied
        Notice.NETWORK_ERROR -> R.string.notice_network_error
    }

    // endregion

    /** Themed card with a live avatar preview; Save is disabled while the name is empty. */
    private fun showRenameDialog() {
        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setContentView(R.layout.dialog_rename)
        val window = dialog.window
        if (window != null) {
            window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        }

        val preview = dialog.findViewById<AvatarView>(R.id.rename_avatar)
        val input = dialog.findViewById<EditText>(R.id.rename_input)
        val save = dialog.findViewById<View>(R.id.rename_save)

        val current = identityRepository.get().name
        input.setText(current)
        input.selectAll()
        preview.setName(current)

        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}

            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}

            override fun afterTextChanged(s: Editable?) {
                val name = s.toString().trim()
                preview.setName(name)
                save.isEnabled = name.isNotEmpty()
                save.alpha = if (name.isEmpty()) 0.4f else 1f
            }
        })

        save.setOnClickListener {
            identityRepository.rename(input.text.toString())
            refreshVisibleAs()
            dialog.dismiss()
        }
        input.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE && save.isEnabled) save.performClick()
            true
        }
        dialog.findViewById<View>(R.id.rename_cancel).setOnClickListener { dialog.dismiss() }
        dialog.show()
    }

    private companion object {
        const val REQUEST_PERMISSIONS = 1
        const val STATE_CHAT = "chat_open"
    }
}
