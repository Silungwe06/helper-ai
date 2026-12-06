package com.silungwe.helperai.ui;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.RecyclerView;

import com.silungwe.helperai.R;
import com.silungwe.helperai.conversation.ConversationManager;
import com.silungwe.helperai.conversation.Message;

/** Renders the conversation as chat bubbles; new bubbles slide and fade in. */
public class MessageAdapter extends RecyclerView.Adapter<MessageAdapter.Holder> {

    private static final int TYPE_USER = 0;
    private static final int TYPE_ASSISTANT = 1;
    private static final int TYPE_ERROR = 2;

    private final ConversationManager conversation;
    private int lastAnimated = -1;

    public MessageAdapter(ConversationManager conversation) {
        this.conversation = conversation;
    }

    /** Call after the conversation was cleared. */
    public void reset() {
        lastAnimated = -1;
        notifyDataSetChanged();
    }

    @Override
    public int getItemViewType(int position) {
        switch (conversation.getMessages().get(position).getRole()) {
            case USER: return TYPE_USER;
            case ERROR: return TYPE_ERROR;
            default: return TYPE_ASSISTANT;
        }
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        int layout = viewType == TYPE_USER ? R.layout.item_message_user : R.layout.item_message_assistant;
        View view = LayoutInflater.from(parent.getContext()).inflate(layout, parent, false);
        Holder holder = new Holder(view);
        holder.text.setMaxWidth((int) (parent.getResources().getDisplayMetrics().widthPixels * 0.82f));
        if (viewType == TYPE_ERROR) {
            holder.text.setBackgroundResource(R.drawable.bg_bubble_error);
            holder.text.setTextColor(ContextCompat.getColor(parent.getContext(), R.color.error));
        }
        return holder;
    }

    @Override
    public void onBindViewHolder(@NonNull Holder holder, int position) {
        Message message = conversation.getMessages().get(position);
        holder.text.setText(message.getText());
        if (holder.label != null) {
            String label = message.getModelLabel();
            if (label.isEmpty()) {
                holder.label.setVisibility(View.GONE);
            } else {
                holder.label.setText(label);
                holder.label.setVisibility(View.VISIBLE);
            }
        }

        View v = holder.itemView;
        v.animate().cancel();
        if (position > lastAnimated) {
            lastAnimated = position;
            v.setAlpha(0f);
            v.setTranslationY(14f * v.getResources().getDisplayMetrics().density);
            v.animate().alpha(1f).translationY(0f).setDuration(260).start();
        } else {
            v.setAlpha(1f);
            v.setTranslationY(0f);
        }
    }

    @Override
    public int getItemCount() {
        return conversation.size();
    }

    static class Holder extends RecyclerView.ViewHolder {
        final TextView text;
        final TextView label;

        Holder(View itemView) {
            super(itemView);
            text = itemView.findViewById(R.id.messageText);
            label = itemView.findViewById(R.id.modelLabel);
        }
    }
}
