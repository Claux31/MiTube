package com.liskovsoft.smartyoutubetv2.mobile;

import android.graphics.Color;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.liskovsoft.googlecommon.common.helpers.ServiceHelper;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.VideoGroup;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.manager.PlayerUI;

import java.util.ArrayList;
import java.util.List;

/**
 * Lista única del reproductor móvil: [0] información del video, [1] encabezado «A continuación»,
 * [2..] sugerencias (tarjetas, con encabezado de grupo si hay más de un grupo con título).
 * Los grupos se guardan aparte para responder a getSuggestionsIndex/ByIndex/remove de PlayerUI.
 */
class PlaybackListAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
    interface Listener {
        void onButton(int buttonId, int currentState);

        void onVideoClicked(Video video);

        void onVideoLongClicked(Video video);

        void onChatClicked();
    }

    private static final int TYPE_INFO = 0;
    private static final int TYPE_HEADER = 1;
    private static final int TYPE_VIDEO = 2;
    // Fila fija antes de las sugerencias: la información del video
    private static final int FIXED_ROWS = 1;
    private static final int RED = Color.parseColor("#FF4E45");
    private static final int GRAY = Color.parseColor("#AAAAAA");

    private static class Section {
        final int id;
        final String title;
        final boolean chapters;
        final List<Video> videos = new ArrayList<>();
        // Una continuación llega como el MISMO VideoGroup ya ampliado (VideoGroup.from(base, nuevo) añade a
        // base): trae los videos viejos y los nuevos. Se recuerda cuántos ya se tomaron, igual que
        // VideoGroupObjectAdapter#append en TV (sublist(begin, size)).
        VideoGroup source;
        int consumed;

        Section(int id, String title, boolean chapters) {
            this.id = id;
            this.title = title;
            this.chapters = chapters;
        }
    }

    private final Listener mListener;
    private final int mThumbWidth;
    private final int mThumbHeight;
    private final List<Section> mSections = new ArrayList<>();
    // Aplanado de las secciones: Video o String (título de grupo)
    private final List<Object> mRows = new ArrayList<>();

    // Capítulos del video: van como chips en la cabecera, no en la lista vertical
    private final List<Video> mChapters = new ArrayList<>();
    private final ChapterAdapter mChapterAdapter = new ChapterAdapter();
    private boolean mDescriptionExpanded;

    private Video mVideo;
    private String mVideoKey;
    private String mTitle;
    private String mChannelIconUrl;
    private int mLikeState = PlayerUI.BUTTON_OFF;
    private int mDislikeState = PlayerUI.BUTTON_OFF;
    private int mSubscribeState = PlayerUI.BUTTON_OFF;
    // Chat en vivo: el video lo tiene (ChatController avisa por setButtonState) y la hoja está oculta
    private boolean mChatAvailable;
    private boolean mChatSheetShown;

    PlaybackListAdapter(int thumbWidth, Listener listener) {
        mThumbWidth = thumbWidth;
        mThumbHeight = thumbWidth * 9 / 16;
        mListener = listener;
    }

    // ---- Información del video ----

    void setVideo(Video video) {
        mVideo = video;

        // Clave del video: si cambió, se pliega la descripción y se vuelve a filtrar el video actual de la lista
        String key = video != null ? (video.videoId != null ? video.videoId : String.valueOf(video.hashCode())) : null;
        if (!TextUtils.equals(key, mVideoKey)) {
            mVideoKey = key;
            mDescriptionExpanded = false;
            mChatAvailable = false; // el siguiente video avisará si trae chat
            rebuild();
        } else {
            notifyItemChanged(0);
        }
    }

    private boolean isCurrent(Video video) {
        return mVideo != null && (video.equals(mVideo) || (video.videoId != null && video.videoId.equals(mVideo.videoId)));
    }

    void setTitle(String title) {
        if (!TextUtils.equals(mTitle, title)) {
            mTitle = title;
            notifyItemChanged(0);
        }
    }

    void setChannelIcon(String url) {
        if (!TextUtils.equals(mChannelIconUrl, url)) {
            mChannelIconUrl = url;
            notifyItemChanged(0);
        }
    }

    int getButtonState(int buttonId) {
        if (buttonId == R.id.action_thumbs_up) {
            return mLikeState;
        } else if (buttonId == R.id.action_thumbs_down) {
            return mDislikeState;
        } else if (buttonId == R.id.action_subscribe) {
            return mSubscribeState;
        }

        return PlayerUI.BUTTON_DISABLED;
    }

    void setButtonState(int buttonId, int state) {
        if (buttonId == R.id.action_chat) {
            boolean available = state != PlayerUI.BUTTON_DISABLED;
            if (available != mChatAvailable) {
                mChatAvailable = available;
                notifyItemChanged(0);
            }
            return;
        }

        if (getButtonState(buttonId) == state) {
            return;
        }

        if (buttonId == R.id.action_thumbs_up) {
            mLikeState = state;
        } else if (buttonId == R.id.action_thumbs_down) {
            mDislikeState = state;
        } else if (buttonId == R.id.action_subscribe) {
            mSubscribeState = state;
        } else {
            return; // otros botones no existen en móvil
        }

        notifyItemChanged(0);
    }

    /** La hoja del chat se muestra u oculta: la acción de reabrir solo aparece mientras está oculta. */
    void setChatSheetShown(boolean shown) {
        if (mChatSheetShown != shown) {
            mChatSheetShown = shown;
            notifyItemChanged(0);
        }
    }

    // ---- Sugerencias ----

    void updateSuggestions(VideoGroup group) {
        if (group == null || group.isEmpty()) {
            return;
        }

        Section section = findSection(group.getId());

        if (group.getAction() == VideoGroup.ACTION_SYNC) {
            // Solo cambió el progreso de los videos: se vuelven a enlazar las tarjetas
            if (section != null && !mRows.isEmpty()) {
                notifyItemRangeChanged(FIXED_ROWS, mRows.size());
            }
            return;
        }

        if (section != null && group.getAction() == VideoGroup.ACTION_REPLACE) {
            section.videos.clear();
            section.source = null;
            addVideos(section, group);
            rebuild();
        } else if (section != null) {
            // Continuación del grupo (siguiente página): se insertan solo las filas nuevas
            int before = section.videos.size();
            int insertAt = section.chapters || section.videos.isEmpty() ? -1 : endRowOf(section);
            addVideos(section, group);
            int added = section.videos.size() - before;
            if (added > 0) {
                if (insertAt < 0) {
                    rebuild();
                    return;
                }

                int inserted = 0;
                for (int i = 0; i < added; i++) {
                    Video video = section.videos.get(before + i);
                    if (!isCurrent(video)) {
                        mRows.add(insertAt + inserted, video);
                        inserted++;
                    }
                }
                if (inserted > 0) {
                    notifyItemRangeInserted(FIXED_ROWS + insertAt, inserted);
                }
            }
        } else {
            section = new Section(group.getId(), group.getTitle(), group.isChapters());
            addVideos(section, group);
            if (!section.videos.isEmpty()) {
                mSections.add(section);
                rebuild();
            }
        }
    }

    void removeSuggestions(VideoGroup group) {
        if (group == null) {
            return;
        }

        Section section = findSection(group.getId());
        if (section == null) {
            return;
        }

        section.videos.removeAll(group.getVideos());
        section.source = null; // el grupo original encogió: la cuenta ya no sirve
        if (section.videos.isEmpty()) {
            mSections.remove(section);
        }
        rebuild();
    }

    int getSuggestionsIndex(VideoGroup group) {
        for (int i = 0; i < mSections.size(); i++) {
            if (mSections.get(i).id == group.getId()) {
                return i;
            }
        }

        return -1;
    }

    VideoGroup getSuggestionsByIndex(int index) {
        if (index < 0 || index >= mSections.size()) {
            return null;
        }

        return VideoGroup.from(new ArrayList<>(mSections.get(index).videos));
    }

    /**
     * Canciones de la lista (Mix o playlist) del video actual: el grupo de sugerencias cuyos videos traen su mismo
     * playlistId. null si esa lista no llegó (video sin playlistId o Watch Next sin lista).
     */
    List<Video> getPlaylistVideos() {
        if (mVideo == null || mVideo.playlistId == null) {
            return null;
        }

        for (Section section : mSections) {
            if (!section.chapters && !section.videos.isEmpty() && mVideo.playlistId.equals(section.videos.get(0).playlistId)) {
                return new ArrayList<>(section.videos);
            }
        }

        return null;
    }

    boolean isSuggestionsEmpty() {
        return mSections.isEmpty();
    }

    void clearSuggestions() {
        if (mSections.isEmpty()) {
            return;
        }

        mSections.clear();
        rebuild();
    }

    private Section findSection(int id) {
        for (Section section : mSections) {
            if (section.id == id) {
                return section;
            }
        }

        return null;
    }

    private void addVideos(Section section, VideoGroup group) {
        List<Video> all = group.getVideos();
        // Mismo grupo ampliado: solo lo nuevo desde la última vez
        int from = section.source == group ? Math.min(section.consumed, all.size()) : 0;

        for (int i = from; i < all.size(); i++) {
            Video video = all.get(i);
            // Se descartan marcadores de continuación, elementos vacíos y repetidos (red de seguridad)
            if (video != null && !video.isEmpty() && !video.isContinuation() && !section.videos.contains(video)
                    && (section.chapters || !inOtherSections(section, video))) {
                section.videos.add(video);
            }
        }

        section.source = group;
        section.consumed = all.size();
    }

    // El mismo video puede venir en varios grupos (p. ej. el del Inicio y el de sugerencias): se muestra una vez
    private boolean inOtherSections(Section section, Video video) {
        for (Section other : mSections) {
            if (other != section && !other.chapters && other.videos.contains(video)) {
                return true;
            }
        }

        return false;
    }

    /**
     * Índice (en mRows) justo después de la última fila de la sección.
     */
    private int endRowOf(Section target) {
        // Justo detrás de su último video visible (los encabezados repetidos se fusionan, no se puede contar por fórmula)
        for (int v = target.videos.size() - 1; v >= 0; v--) {
            Video last = target.videos.get(v);
            for (int i = mRows.size() - 1; i >= 0; i--) {
                if (mRows.get(i) == last) {
                    return i + 1;
                }
            }
        }

        return -1;
    }

    // Cambios estructurales (nuevo grupo, reemplazo, borrado): poco frecuentes, se rehace todo
    private void rebuild() {
        mRows.clear();
        mChapters.clear();
        boolean nextShown = false;
        String lastHeader = null;

        for (Section section : mSections) {
            if (section.chapters) {
                mChapters.addAll(section.videos);
                continue;
            }

            // Las sugerencias van bajo «A continuación»
            String header;
            if (!nextShown) {
                header = "A continuación";
            } else {
                header = TextUtils.isEmpty(section.title) ? "Más videos" : section.title;
            }

            // YouTube manda muchos grupos de un solo video con el mismo título: un solo encabezado seguido
            boolean headerAdded = false;
            for (Video video : section.videos) {
                if (isCurrent(video)) {
                    continue; // el video que se está reproduciendo no se repite en la lista
                }

                if (!headerAdded && !header.equals(lastHeader)) {
                    mRows.add(header);
                    lastHeader = header;
                }
                headerAdded = true;
                nextShown = true;
                mRows.add(video);
            }
        }

        mChapterAdapter.notifyDataSetChanged();
        notifyDataSetChanged();
    }

    // ---- Adapter ----

    @Override
    public int getItemCount() {
        return FIXED_ROWS + mRows.size();
    }

    @Override
    public int getItemViewType(int position) {
        if (position == 0) {
            return TYPE_INFO;
        }

        return mRows.get(position - FIXED_ROWS) instanceof Video ? TYPE_VIDEO : TYPE_HEADER;
    }

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        LayoutInflater inflater = LayoutInflater.from(parent.getContext());

        if (viewType == TYPE_INFO) {
            return new InfoHolder(inflater.inflate(R.layout.item_playback_info, parent, false));
        } else if (viewType == TYPE_HEADER) {
            return new HeaderHolder(inflater.inflate(R.layout.item_playback_header, parent, false));
        }

        return new VideoHolder(inflater.inflate(R.layout.item_video_row, parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
        if (holder instanceof InfoHolder) {
            ((InfoHolder) holder).bind();
        } else if (holder instanceof HeaderHolder) {
            ((HeaderHolder) holder).text.setText((String) mRows.get(position - FIXED_ROWS));
        } else {
            ((VideoHolder) holder).bind((Video) mRows.get(position - FIXED_ROWS));
        }
    }

    @Override
    public void onViewRecycled(@NonNull RecyclerView.ViewHolder holder) {
        // Libera la imagen pedida a Glide cuando la fila sale de pantalla
        if (holder instanceof VideoHolder) {
            Glide.with(((VideoHolder) holder).thumb).clear(((VideoHolder) holder).thumb);
        } else if (holder instanceof InfoHolder) {
            Glide.with(((InfoHolder) holder).avatar).clear(((InfoHolder) holder).avatar);
        }
    }

    private static boolean isEmptyText(CharSequence text) {
        return TextUtils.isEmpty(text) || "null".equals(text.toString());
    }

    private static void setTextOrHide(TextView view, CharSequence text) {
        if (isEmptyText(text)) {
            view.setVisibility(View.GONE);
        } else {
            view.setText(text);
            view.setVisibility(View.VISIBLE);
        }
    }

    private class InfoHolder extends RecyclerView.ViewHolder {
        final View titleRow;
        final TextView title;
        final ImageView chevron;
        final TextView subtitle;
        final TextView description;
        final ImageView likeIcon;
        final TextView likeCount;
        final ImageView dislikeIcon;
        final TextView dislikeCount;
        final View channel;
        final ImageView avatar;
        final TextView avatarInitial;
        final TextView channelName;
        final TextView channelSubs;
        final TextView subscribe;
        final View chaptersBox;
        final View chatRow;

        InfoHolder(View view) {
            super(view);
            titleRow = view.findViewById(R.id.info_title_row);
            title = view.findViewById(R.id.info_title);
            chevron = view.findViewById(R.id.info_chevron);
            subtitle = view.findViewById(R.id.info_subtitle);
            description = view.findViewById(R.id.info_description);
            likeIcon = view.findViewById(R.id.info_like_icon);
            likeCount = view.findViewById(R.id.info_like_count);
            dislikeIcon = view.findViewById(R.id.info_dislike_icon);
            dislikeCount = view.findViewById(R.id.info_dislike_count);
            channel = view.findViewById(R.id.info_channel);
            avatar = view.findViewById(R.id.info_avatar);
            avatarInitial = view.findViewById(R.id.info_avatar_initial);
            channelName = view.findViewById(R.id.info_channel_name);
            channelSubs = view.findViewById(R.id.info_channel_subs);
            subscribe = view.findViewById(R.id.info_subscribe);
            chaptersBox = view.findViewById(R.id.info_chapters_box);
            chatRow = view.findViewById(R.id.info_chat_row);
            view.findViewById(R.id.info_action_chat).setOnClickListener(v -> mListener.onChatClicked());

            RecyclerView chapters = view.findViewById(R.id.info_chapters);
            chapters.setLayoutManager(new LinearLayoutManager(view.getContext(), LinearLayoutManager.HORIZONTAL, false));
            chapters.setAdapter(mChapterAdapter);

            // Se pasa el estado ACTUAL: PlayerUIController alterna por su cuenta (ver onLikeClicked/onSubscribe)
            view.findViewById(R.id.info_like).setOnClickListener(v -> mListener.onButton(R.id.action_thumbs_up, mLikeState));
            view.findViewById(R.id.info_dislike).setOnClickListener(v -> mListener.onButton(R.id.action_thumbs_down, mDislikeState));
            subscribe.setOnClickListener(v -> mListener.onButton(R.id.action_subscribe, mSubscribeState));
            channel.setOnClickListener(v -> mListener.onButton(R.id.action_channel, PlayerUI.BUTTON_OFF));
            view.findViewById(R.id.info_action_channel).setOnClickListener(v -> mListener.onButton(R.id.action_channel, PlayerUI.BUTTON_OFF));
            view.findViewById(R.id.info_action_share).setOnClickListener(v -> mListener.onButton(R.id.action_share, PlayerUI.BUTTON_OFF));
            view.findViewById(R.id.info_action_save).setOnClickListener(v -> mListener.onButton(R.id.action_playlist_add, PlayerUI.BUTTON_OFF));
            titleRow.setOnClickListener(v -> {
                if (chevron.getVisibility() == View.VISIBLE) {
                    mDescriptionExpanded = !mDescriptionExpanded;
                    bindDescription();
                }
            });
        }

        void bind() {
            Video video = mVideo;
            String videoTitle = video != null ? video.getTitle() : null;
            title.setText(!isEmptyText(videoTitle) ? videoTitle : mTitle);
            setTextOrHide(subtitle, video != null ? video.getSecondTitle() : null);
            bindDescription();

            String likes = video != null ? video.likeCount : null;
            String dislikes = video != null ? video.dislikeCount : null;
            bindReaction(likeIcon, likeCount, mLikeState, likes, "Me gusta", R.drawable.ic_thumb_up);
            bindReaction(dislikeIcon, dislikeCount, mDislikeState, dislikes, "No me gusta", R.drawable.ic_thumb_up);

            String author = video != null ? video.author : null;
            boolean hasAuthor = !isEmptyText(author);
            channel.setVisibility(hasAuthor ? View.VISIBLE : View.INVISIBLE);
            channelName.setText(hasAuthor ? author : null);
            setTextOrHide(channelSubs, video != null ? video.subscriberCount : null);
            avatarInitial.setText(hasAuthor ? author.substring(0, 1).toUpperCase() : null);

            if (!TextUtils.isEmpty(mChannelIconUrl)) {
                avatar.setVisibility(View.VISIBLE);
                Glide.with(avatar)
                        .load(mChannelIconUrl)
                        .override(120, 120)
                        .circleCrop()
                        .diskCacheStrategy(DiskCacheStrategy.ALL)
                        .into(avatar);
            } else {
                Glide.with(avatar).clear(avatar);
                avatar.setVisibility(View.GONE);
            }

            boolean subscribed = mSubscribeState == PlayerUI.BUTTON_ON;
            subscribe.setText(subscribed ? "SUSCRITO" : "SUSCRIBIRSE");
            subscribe.setTextColor(subscribed ? GRAY : RED);
            subscribe.setVisibility(hasAuthor ? View.VISIBLE : View.INVISIBLE);

            chaptersBox.setVisibility(mChapters.isEmpty() ? View.GONE : View.VISIBLE);
            chatRow.setVisibility(mChatAvailable && !mChatSheetShown ? View.VISIBLE : View.GONE);
        }

        // Descripción plegable: el chevron solo existe si el video trae descripción
        private void bindDescription() {
            String text = mVideo != null ? mVideo.description : null;
            boolean has = !isEmptyText(text);
            chevron.setVisibility(has ? View.VISIBLE : View.GONE);
            chevron.setRotation(has && mDescriptionExpanded ? 180 : 0);

            if (has && mDescriptionExpanded) {
                description.setText(text);
                description.setVisibility(View.VISIBLE);
            } else {
                description.setVisibility(View.GONE);
            }
        }

        // ON: ícono relleno y blanco puro; OFF: contorno
        private void bindReaction(ImageView icon, TextView count, int state, String text, String fallback, int filledRes) {
            boolean on = state == PlayerUI.BUTTON_ON;
            icon.setImageResource(on ? filledRes : R.drawable.ic_thumb_up_outline);
            count.setTextColor(on ? Color.WHITE : Color.parseColor("#CCCCCC"));
            count.setText(!isEmptyText(text) ? text : fallback);
        }
    }

    private class ChapterAdapter extends RecyclerView.Adapter<ChapterAdapter.Holder> {
        class Holder extends RecyclerView.ViewHolder {
            final TextView time;
            final TextView title;

            Holder(View view) {
                super(view);
                time = view.findViewById(R.id.chip_time);
                title = view.findViewById(R.id.chip_title);
            }
        }

        @NonNull
        @Override
        public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            return new Holder(LayoutInflater.from(parent.getContext()).inflate(R.layout.item_chapter_chip, parent, false));
        }

        @Override
        public void onBindViewHolder(@NonNull Holder holder, int position) {
            Video chapter = mChapters.get(position);
            holder.time.setText(chapter.badge);
            holder.title.setText(chapter.getTitle());
            // Mismo efecto que antes al tocar la fila del capítulo
            holder.itemView.setOnClickListener(v -> mListener.onVideoClicked(chapter));
        }

        @Override
        public int getItemCount() {
            return mChapters.size();
        }
    }

    private static class HeaderHolder extends RecyclerView.ViewHolder {
        final TextView text;

        HeaderHolder(View view) {
            super(view);
            text = (TextView) view;
        }
    }

    private class VideoHolder extends RecyclerView.ViewHolder {
        final ImageView thumb;
        final TextView title;
        final TextView subtitle;
        final TextView badge;
        final ProgressBar progress;
        final View more;

        VideoHolder(View view) {
            super(view);
            thumb = view.findViewById(R.id.video_thumb);
            title = view.findViewById(R.id.video_title);
            subtitle = view.findViewById(R.id.video_subtitle);
            badge = view.findViewById(R.id.video_badge);
            progress = view.findViewById(R.id.video_progress);
            more = view.findViewById(R.id.video_more);
        }

        void bind(Video video) {
            title.setText(video.getTitle());
            setTextOrHide(subtitle, video.getSecondTitle());
            bindBadge(video);

            if (video.percentWatched > 0) {
                progress.setProgress(Math.min(100, Math.round(video.percentWatched)));
                progress.setVisibility(View.VISIBLE);
            } else {
                progress.setVisibility(View.GONE);
            }

            Glide.with(thumb)
                    .load(video.getCardImageUrl())
                    .override(mThumbWidth, mThumbHeight)
                    .centerCrop()
                    .diskCacheStrategy(DiskCacheStrategy.ALL)
                    .into(thumb);

            itemView.setOnClickListener(v -> mListener.onVideoClicked(video));
            itemView.setOnLongClickListener(v -> {
                mListener.onVideoLongClicked(video);
                return true;
            });
            more.setOnClickListener(v -> mListener.onVideoLongClicked(video));
        }

        private void bindBadge(Video video) {
            String text = null;
            boolean live = false;

            if (video.isLive) {
                text = "EN VIVO";
                live = true;
            } else if (video.isUpcoming) {
                text = "PRÓXIMAMENTE";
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
    }
}
