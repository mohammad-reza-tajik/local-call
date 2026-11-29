package com.localcall.ui;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.TextView;
import com.localcall.R;
import com.localcall.call.Peer;
import java.util.ArrayList;
import java.util.List;

/** Rows of the nearby-people list. Each row has its own call button. */
final class PeerAdapter extends BaseAdapter {

    interface OnCallListener {
        void onCall(Peer peer);
    }

    private final LayoutInflater inflater;
    private final OnCallListener onCall;
    private List<Peer> peers = new ArrayList<>();

    PeerAdapter(Context context, OnCallListener onCall) {
        this.inflater = LayoutInflater.from(context);
        this.onCall = onCall;
    }

    void setPeers(List<Peer> newPeers) {
        peers = newPeers;
        notifyDataSetChanged();
    }

    @Override
    public int getCount() {
        return peers.size();
    }

    @Override
    public Peer getItem(int position) {
        return peers.get(position);
    }

    @Override
    public long getItemId(int position) {
        return peers.get(position).id.hashCode();
    }

    @Override
    public View getView(int position, View convertView, ViewGroup parent) {
        View row = convertView;
        Holder holder;
        if (row == null) {
            row = inflater.inflate(R.layout.item_peer, parent, false);
            holder = new Holder(row);
            row.setTag(holder);
        } else {
            holder = (Holder) row.getTag();
        }

        final Peer peer = getItem(position);
        holder.avatar.setName(peer.name);
        holder.name.setText(peer.name);
        holder.host.setText(peer.host());
        holder.call.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                onCall.onCall(peer);
            }
        });
        return row;
    }

    private static final class Holder {
        final AvatarView avatar;
        final TextView name;
        final TextView host;
        final View call;

        Holder(View row) {
            avatar = (AvatarView) row.findViewById(R.id.peer_avatar);
            name = (TextView) row.findViewById(R.id.peer_name);
            host = (TextView) row.findViewById(R.id.peer_host);
            call = row.findViewById(R.id.peer_call);
        }
    }
}
