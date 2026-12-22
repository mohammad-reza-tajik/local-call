package com.localcall.ui

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.TextView
import com.localcall.R
import com.localcall.call.Peer

/** Rows of the nearby-people list. Each row has its own call button. */
internal class PeerAdapter(context: Context, private val onCall: OnCallListener,
    private val onChat: OnCallListener,
) : BaseAdapter() {

    fun interface OnCallListener {
        fun onCall(peer: Peer)
    }

    private val inflater = LayoutInflater.from(context)
    private var peers: List<Peer> = emptyList()

    fun setPeers(newPeers: List<Peer>) {
        peers = newPeers
        notifyDataSetChanged()
    }

    override fun getCount(): Int = peers.size

    override fun getItem(position: Int): Peer = peers[position]

    override fun getItemId(position: Int): Long = peers[position].id.hashCode().toLong()

    override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
        val row: View
        val holder: Holder
        if (convertView == null) {
            row = inflater.inflate(R.layout.item_peer, parent, false)
            holder = Holder(row)
            row.tag = holder
        } else {
            row = convertView
            holder = row.tag as Holder
        }

        val peer = getItem(position)
        holder.avatar.setName(peer.name)
        holder.name.text = peer.name
        holder.host.text = peer.host
        row.setOnClickListener { onChat.onCall(peer) }
        holder.call.setOnClickListener { onCall.onCall(peer) }
        return row
    }

    private class Holder(row: View) {
        val avatar = row.findViewById<View>(R.id.peer_avatar) as AvatarView
        val name = row.findViewById<View>(R.id.peer_name) as TextView
        val host = row.findViewById<View>(R.id.peer_host) as TextView
        val call: View = row.findViewById(R.id.peer_call)
    }
}
