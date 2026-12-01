package com.liskovsoft.smartyoutubetv2.mobile;

import android.graphics.Color;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;
import com.liskovsoft.mediaserviceinterfaces.data.ChatItem;

import java.util.ArrayList;
import java.util.List;

/**
 * Mensajes del chat en vivo (solo lectura). Guarda a lo sumo MAX_ITEMS: al pasarse, descarta el más viejo.
 * El autoscroll al último mensaje solo ocurre si el usuario ya estaba al final de la lista.
 */
class ChatAdapter extends RecyclerView.Adapter<ChatAdapter.Holder> {
    private static final int MAX_ITEMS = 200;
    private static final int GRAY = Color.parseColor("#AAAAAA");

    private final List<ChatItem> mItems = new ArrayList<>();
    private RecyclerView mRecycler;

    @Override
    public void onAttachedToRecyclerView(@NonNull RecyclerView recyclerView) {
        mRecycler = recyclerView;
    }

    @Override
    public void onDetachedFromRecyclerView(@NonNull RecyclerView recyclerView) {
        mRecycler = null;
    }

    /** Llega en el hilo principal. */
    void add(ChatItem item) {
        if (item == null) {
            return;
        }

        // Se mide antes de insertar: después de insertar siempre habría algo más abajo
        boolean atBottom = mRecycler == null || !mRecycler.canScrollVertically(1);

        mItems.add(item);
        notifyItemInserted(mItems.size() - 1);

        if (mItems.size() > MAX_ITEMS) {
            mItems.remove(0);
            notifyItemRemoved(0);
        }

        if (atBottom && mRecycler != null) {
            mRecycler.scrollToPosition(mItems.size() - 1);
        }
    }

    /** Solo al cambiar de receptor. */
    void clear() {
        mItems.clear();
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        return new Holder(LayoutInflater.from(parent.getContext()).inflate(R.layout.item_chat_message, parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull Holder holder, int position) {
        ChatItem item = mItems.get(position);
        String author = item.getAuthorName();
        String message = item.getMessage();
        author = author != null ? author.trim() : "";
        // Los mensajes pueden traer saltos de línea al final: se recortan para no dejar filas altas
        message = message != null ? message.trim() : "";

        // Autor en gris y mensaje en blanco dentro del mismo texto
        SpannableString text = new SpannableString(author + " " + message);
        text.setSpan(new ForegroundColorSpan(GRAY), 0, author.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        holder.text.setText(text);

        String photo = item.getAuthorPhoto();
        if (TextUtils.isEmpty(photo)) {
            Glide.with(holder.avatar).clear(holder.avatar);
            holder.avatar.setImageDrawable(null);
        } else {
            Glide.with(holder.avatar)
                    .load(photo)
                    .override(48, 48)
                    .circleCrop()
                    .placeholder(R.drawable.bg_chat_avatar)
                    .into(holder.avatar);
        }
    }

    @Override
    public void onViewRecycled(@NonNull Holder holder) {
        Glide.with(holder.avatar).clear(holder.avatar);
    }

    @Override
    public int getItemCount() {
        return mItems.size();
    }

    static class Holder extends RecyclerView.ViewHolder {
        final ImageView avatar;
        final TextView text;

        Holder(View view) {
            super(view);
            avatar = view.findViewById(R.id.chat_avatar);
            text = view.findViewById(R.id.chat_text);
        }
    }
}
