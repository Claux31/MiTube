package com.liskovsoft.smartyoutubetv2.mobile;

import android.content.Context;
import android.text.TextUtils;
import android.view.View;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.liskovsoft.googlecommon.common.helpers.ServiceHelper;
import com.liskovsoft.sharedutils.helpers.MessageHelpers;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.controllers.CommentsController;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.manager.PlayerUI;
import com.liskovsoft.smartyoutubetv2.common.misc.MediaServiceManager;
import com.liskovsoft.smartyoutubetv2.common.utils.AppDialogUtil;
import com.liskovsoft.youtubeapi.service.YouTubeMediaItemService;

/** Enlace de item_video_card compartido por BrowseFragment.VideoAdapter y PlaylistVideoAdapter. */
final class VideoCardBinder {
    private VideoCardBinder() {
    }

    static class Holder extends RecyclerView.ViewHolder {
        final ImageView thumb;
        final TextView title;
        final TextView channel;
        final TextView subtitle;
        final TextView badge;
        final ProgressBar progress;
        final ImageView avatar;
        final TextView avatarInitial;
        final ImageView like;
        final View comments;
        final View save;
        final View more;
        // Canal cuya foto muestra este holder; la respuesta tardía solo se aplica si sigue igual
        String avatarChannelId;
        Video video;

        Holder(View view) {
            super(view);
            thumb = view.findViewById(R.id.video_thumb);
            title = view.findViewById(R.id.video_title);
            channel = view.findViewById(R.id.video_channel);
            subtitle = view.findViewById(R.id.video_subtitle);
            badge = view.findViewById(R.id.video_badge);
            progress = view.findViewById(R.id.video_progress);
            avatar = view.findViewById(R.id.video_avatar);
            avatarInitial = view.findViewById(R.id.video_avatar_initial);
            like = view.findViewById(R.id.video_like);
            comments = view.findViewById(R.id.video_comments);
            save = view.findViewById(R.id.video_save);
            more = view.findViewById(R.id.video_more);
        }
    }

    static void bind(Holder holder, Video video, int thumbWidth, int thumbHeight, Runnable onMore) {
        holder.video = video;
        holder.title.setText(video.getTitle());
        bindInfo(holder, video);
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
                .override(thumbWidth, thumbHeight)
                .centerCrop()
                .diskCacheStrategy(DiskCacheStrategy.ALL)
                .into(holder.thumb);

        bindAvatar(holder, video);

        holder.more.setOnClickListener(v -> onMore.run());
        holder.like.setImageResource(R.drawable.ic_thumb_up_outline);
        holder.like.setOnClickListener(v -> like(holder, video));
        holder.comments.setOnClickListener(v -> openComments(v.getContext(), video));
        holder.save.setOnClickListener(v -> AppDialogUtil.showAddToPlaylistDialog(v.getContext(), video, null));
    }

    static void recycle(Holder holder) {
        holder.avatarChannelId = null;
        holder.video = null;
        Glide.with(holder.thumb).clear(holder.thumb);
        Glide.with(holder.avatar).clear(holder.avatar);
    }

    /** Canal en una línea y «▷ vistas   hace X» en la otra, a partir del subtítulo «Canal • vistas • hace X». */
    private static void bindInfo(Holder holder, Video video) {
        String channel = video.getAuthor();
        StringBuilder rest = new StringBuilder();
        CharSequence second = video.getSecondTitle();

        if (second != null) {
            for (String part : second.toString().split("[•\n]")) {
                part = part.trim();
                if (part.isEmpty() || part.equals(channel)) {
                    continue;
                }
                if (rest.length() > 0) {
                    rest.append("   ");
                }
                rest.append(part);
            }
        }

        holder.channel.setText(channel);
        holder.channel.setVisibility(TextUtils.isEmpty(channel) ? View.GONE : View.VISIBLE);
        holder.subtitle.setText(rest.length() > 0 ? "▷ " + rest : null);
        holder.subtitle.setVisibility(rest.length() > 0 ? View.VISIBLE : View.GONE);
    }

    private static void bindAvatar(Holder holder, Video video) {
        Glide.with(holder.avatar).clear(holder.avatar);

        // Inicial del canal (sin la @ del handle) como placeholder detrás de la foto
        String name = video.getAuthor();
        name = name == null ? "" : name.replaceFirst("^@", "").trim();
        holder.avatarInitial.setText(name.isEmpty() ? "" : name.substring(0, 1).toUpperCase());

        // Clave: el channelId, o "v:<videoId>" si el tile no lo trae (el loader resuelve el canal por el video)
        final String channelId = video.channelId != null ? video.channelId
                : video.videoId != null ? ChannelAvatarLoader.VIDEO_PREFIX + video.videoId : null;
        holder.avatarChannelId = channelId;
        if (channelId == null) {
            return;
        }

        ChannelAvatarLoader loader = ChannelAvatarLoader.instance(holder.itemView.getContext());
        String url = loader.get(channelId);
        if (url != null) {
            loadAvatar(holder, url);
        } else {
            loader.request(channelId, (id, u) -> {
                if (id.equals(holder.avatarChannelId)) {
                    loadAvatar(holder, u);
                }
            });
        }
    }

    private static void loadAvatar(Holder holder, String url) {
        int px = Math.round(32 * holder.itemView.getResources().getDisplayMetrics().density);
        Glide.with(holder.avatar)
                .load(url)
                .override(px, px)
                .circleCrop()
                .diskCacheStrategy(DiskCacheStrategy.ALL)
                .into(holder.avatar);
    }

    private static void like(Holder holder, Video video) {
        Context context = holder.itemView.getContext();
        if (video.mediaItem == null) {
            return;
        }
        YouTubeMediaItemService.instance().setLikeObserve(video.mediaItem).subscribe(
                v -> { },
                error -> MessageHelpers.showMessage(context, "No se pudo dar me gusta (¿hay sesión iniciada?)"),
                () -> {
                    MessageHelpers.showMessage(context, "Me gusta");
                    if (holder.video == video) {
                        holder.like.setImageResource(R.drawable.ic_thumb_up);
                    }
                });
    }

    private static void openComments(Context context, Video video) {
        if (video.videoId == null || video.isLive || video.isUpcoming) {
            return;
        }
        MessageHelpers.showMessage(context, "Cargando comentarios…");
        MediaServiceManager.instance().loadMetadata(video, metadata -> {
            CommentsController controller = new CommentsController(context, metadata);
            controller.onButtonClicked(com.liskovsoft.smartyoutubetv2.common.R.id.action_chat, PlayerUI.BUTTON_ON);
        });
    }

    private static void bindBadge(TextView badge, Video video) {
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
