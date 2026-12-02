package com.liskovsoft.smartyoutubetv2.mobile;

import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.liskovsoft.googlecommon.common.helpers.ServiceHelper;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;

import java.util.List;

/**
 * Adaptador de las tarjetas de video de ChannelUploadsActivity. Misma tarjeta y misma lógica de enlace que
 * BrowseFragment.VideoAdapter (que es privada de ese archivo), con los clics delegados en un listener.
 */
class PlaylistVideoAdapter extends RecyclerView.Adapter<PlaylistVideoAdapter.Holder> {
    interface Listener {
        void onClick(Video video);

        void onLongClick(Video video);
    }

    private final List<Video> mVideos;
    private final Listener mListener;
    // Tamaño de la miniatura para Glide: ancho de pantalla, 16:9
    private final int mThumbWidth;
    private final int mThumbHeight;

    PlaylistVideoAdapter(List<Video> videos, int screenWidth, Listener listener) {
        mVideos = videos;
        mListener = listener;
        mThumbWidth = screenWidth;
        mThumbHeight = screenWidth * 9 / 16;
    }

    static class Holder extends RecyclerView.ViewHolder {
        final ImageView thumb;
        final TextView title;
        final TextView subtitle;
        final TextView badge;
        final ProgressBar progress;
        final View more;

        Holder(View view) {
            super(view);
            thumb = view.findViewById(R.id.video_thumb);
            title = view.findViewById(R.id.video_title);
            subtitle = view.findViewById(R.id.video_subtitle);
            badge = view.findViewById(R.id.video_badge);
            progress = view.findViewById(R.id.video_progress);
            more = view.findViewById(R.id.video_more);
        }
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        return new Holder(LayoutInflater.from(parent.getContext()).inflate(R.layout.item_video_card, parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull Holder holder, int position) {
        final Video video = mVideos.get(position);

        holder.title.setText(video.getTitle());
        holder.subtitle.setText(video.getSecondTitle());
        bindBadge(holder.badge, video);

        if (video.percentWatched > 0) {
            holder.progress.setProgress(Math.min(100, Math.round(video.percentWatched)));
            holder.progress.setVisibility(View.VISIBLE);
        } else {
            holder.progress.setVisibility(View.GONE);
        }

        // override() baja la imagen al tamaño real de la tarjeta
        Glide.with(holder.thumb)
                .load(video.getCardImageUrl())
                .override(mThumbWidth, mThumbHeight)
                .centerCrop()
                .diskCacheStrategy(DiskCacheStrategy.ALL)
                .into(holder.thumb);

        holder.itemView.setOnClickListener(v -> mListener.onClick(video));
        holder.itemView.setOnLongClickListener(v -> {
            mListener.onLongClick(video);
            return true;
        });
        holder.more.setOnClickListener(v -> mListener.onLongClick(video));
    }

    @Override
    public void onViewRecycled(@NonNull Holder holder) {
        // Libera la imagen de la vista reciclada
        Glide.with(holder.thumb).clear(holder.thumb);
    }

    private void bindBadge(TextView badge, Video video) {
        String text = null;
        boolean live = false;

        if (video.isLive) {
            text = badge.getContext().getString(R.string.mobile_playlist_badge_live);
            live = true;
        } else if (video.isUpcoming) {
            text = badge.getContext().getString(R.string.mobile_playlist_badge_upcoming);
        } else if (video.getDurationMs() > 0) {
            text = ServiceHelper.millisToTimeText(video.getDurationMs());
        } else if (!TextUtils.isEmpty(video.badge)) {
            text = video.badge;
        }

        if (text == null) {
            badge.setVisibility(View.GONE);
            return;
        }

        badge.setText(text);
        badge.setBackgroundResource(live ? R.drawable.bg_video_badge_live : R.drawable.bg_video_badge);
        badge.setVisibility(View.VISIBLE);
    }

    @Override
    public int getItemCount() {
        return mVideos.size();
    }
}
