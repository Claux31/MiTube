package com.liskovsoft.smartyoutubetv2.mobile;

import android.view.LayoutInflater;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;

import java.util.List;

/**
 * Adaptador de las tarjetas de video de ChannelUploadsFragment. Misma tarjeta y misma lógica de enlace que
 * BrowseFragment.VideoAdapter (que es privada de ese archivo), con los clics delegados en un listener.
 */
class PlaylistVideoAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
    interface Listener {
        void onClick(Video video);

        void onLongClick(Video video);
    }

    private final List<Video> mVideos;
    private final Listener mListener;
    // Tamaño de la miniatura para Glide: ancho de pantalla, 16:9
    private final int mThumbWidth;
    private final int mThumbHeight;
    // true (lista de Música): filas compactas de canción en vez de tarjetas
    private final boolean mSongRows;
    private final SongRow.Listener mSongListener;

    PlaylistVideoAdapter(List<Video> videos, int screenWidth, boolean songRows, Listener listener) {
        mVideos = videos;
        mSongRows = songRows;
        mSongListener = new SongRow.Listener() {
            @Override
            public void onClick(Video video) {
                listener.onClick(video);
            }

            @Override
            public void onMore(Video video) {
                listener.onLongClick(video);
            }
        };
        mListener = listener;
        mThumbWidth = screenWidth;
        mThumbHeight = screenWidth * 9 / 16;
    }

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        if (mSongRows) {
            return SongRow.create(parent);
        }
        return new VideoCardBinder.Holder(LayoutInflater.from(parent.getContext()).inflate(R.layout.item_video_card, parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder viewHolder, int position) {
        final Video video = mVideos.get(position);

        if (mSongRows) {
            SongRow.bind((SongRow.Holder) viewHolder, video, position, mSongListener);
            return;
        }

        final VideoCardBinder.Holder holder = (VideoCardBinder.Holder) viewHolder;

        VideoCardBinder.bind(holder, video, mThumbWidth, mThumbHeight, () -> mListener.onLongClick(video));

        holder.itemView.setOnClickListener(v -> mListener.onClick(video));
        holder.itemView.setOnLongClickListener(v -> {
            mListener.onLongClick(video);
            return true;
        });
    }

    @Override
    public void onViewRecycled(@NonNull RecyclerView.ViewHolder viewHolder) {
        if (viewHolder instanceof VideoCardBinder.Holder) {
            VideoCardBinder.recycle((VideoCardBinder.Holder) viewHolder);
        }
    }

    @Override
    public int getItemCount() {
        return mVideos.size();
    }
}
