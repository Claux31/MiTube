package com.liskovsoft.smartyoutubetv2.mobile;

import android.graphics.Color;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.GestureDetector;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.TextView;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.google.android.exoplayer2.ui.PlayerView;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.manager.PlayerUI;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.PlaybackPresenter;
import com.liskovsoft.smartyoutubetv2.common.utils.Utils;

/**
 * Modo Shorts del reproductor: video a pantalla completa, sin lista ni controles, con capa propia
 * (me gusta, no me gusta, compartir, canal, título, progreso) y deslizar vertical para cambiar de video.
 * PlaybackFragment solo avisa de los eventos; aquí vive toda la lógica y el estado a restaurar.
 * Los botones usan la misma vía que la lista normal: PlaybackPresenter#onButtonClicked con el estado ACTUAL.
 */
class ShortsController {
    private static final int PROGRESS_TICK_MS = 500;
    private static final int SWIPE_MIN_DISTANCE_DP = 80;
    private static final int SWIPE_MIN_VELOCITY = 400; // px/s

    private final PlaybackFragment mFragment;
    private final PlaybackPresenter mPresenter;
    private final PlayerView mPlayerView;
    private final RatioFrameLayout mVideoBox;
    private final View mRoot; // contenedor del video y la lista (fondo)
    private final View mList;
    private final ImageButton mFullscreenButton;
    private final int mSwipeDistance;

    private final View mOverlay;
    private final View mProgress;
    private final ImageView mLikeIcon;
    private final TextView mLikeCount;
    private final ImageView mDislikeIcon;
    private final TextView mDislikeCount;
    private final ImageView mAvatar;
    private final TextView mChannel;
    private final TextView mSubscribe;
    private final TextView mTitle;

    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private final Runnable mTick = new Runnable() {
        @Override
        public void run() {
            updateProgress();
            mHandler.postDelayed(this, PROGRESS_TICK_MS);
        }
    };

    private boolean mActive;
    private boolean mResumed;
    private String mChannelIconUrl;
    private int mSavedResizeMode;

    ShortsController(PlaybackFragment fragment, ViewGroup content, PlayerView playerView, RatioFrameLayout videoBox, View list, ImageButton fullscreenButton) {
        mFragment = fragment;
        final android.app.Activity activity = fragment.requireActivity();
        mPresenter = PlaybackPresenter.instance(activity);
        mPlayerView = playerView;
        mVideoBox = videoBox;
        mRoot = (View) videoBox.getParent();
        mList = list;
        mFullscreenButton = fullscreenButton;
        mSwipeDistance = (int) (SWIPE_MIN_DISTANCE_DP * activity.getResources().getDisplayMetrics().density);

        // Sobre el contenido (que ya lleva padding de barras del sistema): la capa respeta los insets sin más
        mOverlay = LayoutInflater.from(activity).inflate(R.layout.view_shorts_overlay, content, false);
        content.addView(mOverlay);

        mProgress = mOverlay.findViewById(R.id.shorts_progress);
        mProgress.setPivotX(0);
        mLikeIcon = mOverlay.findViewById(R.id.shorts_like_icon);
        mLikeCount = mOverlay.findViewById(R.id.shorts_like_count);
        mDislikeIcon = mOverlay.findViewById(R.id.shorts_dislike_icon);
        mDislikeCount = mOverlay.findViewById(R.id.shorts_dislike_count);
        mAvatar = mOverlay.findViewById(R.id.shorts_avatar);
        mChannel = mOverlay.findViewById(R.id.shorts_channel);
        mSubscribe = mOverlay.findViewById(R.id.shorts_subscribe);
        mTitle = mOverlay.findViewById(R.id.shorts_title);

        // Igual que la lista: se pasa el estado ACTUAL, el presenter alterna por su cuenta
        mOverlay.findViewById(R.id.shorts_like).setOnClickListener(
                v -> mPresenter.onButtonClicked(R.id.action_thumbs_up, mFragment.getButtonState(R.id.action_thumbs_up)));
        mOverlay.findViewById(R.id.shorts_dislike).setOnClickListener(
                v -> mPresenter.onButtonClicked(R.id.action_thumbs_down, mFragment.getButtonState(R.id.action_thumbs_down)));
        mSubscribe.setOnClickListener(
                v -> mPresenter.onButtonClicked(R.id.action_subscribe, mFragment.getButtonState(R.id.action_subscribe)));
        mOverlay.findViewById(R.id.shorts_share).setOnClickListener(v -> {
            Video video = mFragment.getVideo();
            if (video != null && video.videoId != null) {
                Utils.displayShareVideoDialog(mFragment.requireActivity(), video.videoId);
            }
        });

        GestureDetector detector = new GestureDetector(activity, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDown(MotionEvent e) {
                return true; // sin esto no llegan los siguientes eventos del gesto
            }

            @Override
            public boolean onSingleTapConfirmed(MotionEvent e) {
                mFragment.setPlayWhenReady(!mFragment.getPlayWhenReady());
                return true;
            }

            @Override
            public boolean onFling(MotionEvent e1, MotionEvent e2, float vx, float vy) {
                if (e1 == null || e2 == null) {
                    return false;
                }
                float dy = e1.getY() - e2.getY();
                float dx = e1.getX() - e2.getX();
                if (Math.abs(dy) < mSwipeDistance || Math.abs(dy) < Math.abs(dx) || Math.abs(vy) < SWIPE_MIN_VELOCITY) {
                    return false;
                }

                if (dy > 0) {
                    mPresenter.onNextClicked();
                } else {
                    mPresenter.onPreviousClicked();
                }
                return true;
            }
        });
        // El fondo de la capa recibe los toques que no son de un botón; la PlayerView de abajo nunca los ve
        mOverlay.setOnTouchListener((v, event) -> detector.onTouchEvent(event));
    }

    boolean isActive() {
        return mActive;
    }

    /** Llamado desde setVideo: entra, sigue o sale del modo según el video. */
    void onVideo(Video video) {
        boolean shorts = video != null && video.isShorts;

        if (shorts) {
            if (!mActive) {
                enter();
            }
            mProgress.setScaleX(0);
            refresh();
        } else if (mActive) {
            exit();
        }
    }

    /** Estado de botones o ícono del canal cambiaron (los reenvía PlaybackFragment). */
    void onStateChanged(String channelIconUrl) {
        if (channelIconUrl != null) {
            mChannelIconUrl = channelIconUrl;
        }
        if (mActive) {
            refresh();
        }
    }

    void onResume() {
        mResumed = true;
        startTick();
    }

    void onPause() {
        mResumed = false;
        mHandler.removeCallbacks(mTick);
    }

    /** Re-aplica el layout a pantalla completa (PlaybackFragment lo llama al girar). */
    void applyLayout() {
        mVideoBox.setRatioEnabled(false);
        ViewGroup.LayoutParams params = mVideoBox.getLayoutParams();
        params.height = ViewGroup.LayoutParams.MATCH_PARENT;
        mVideoBox.setLayoutParams(params);
        mList.setVisibility(View.GONE);
    }

    private void enter() {
        mActive = true;
        mRoot.setBackgroundColor(Color.BLACK);
        mSavedResizeMode = mPlayerView.getResizeMode();
        // ZOOM y no FIT: el Short vertical (9:16) es más ancho que la pantalla alta y con FIT quedan franjas negras
        // arriba y abajo (~130 px); así llena el alto y recorta un poco los lados, como la app de YouTube
        mPlayerView.setResizeMode(com.google.android.exoplayer2.ui.AspectRatioFrameLayout.RESIZE_MODE_ZOOM);
        mPlayerView.setUseController(false);
        mFullscreenButton.setVisibility(View.GONE);
        applyLayout();
        mOverlay.setVisibility(View.VISIBLE);
        startTick();
    }

    private void exit() {
        mActive = false;
        mHandler.removeCallbacks(mTick);
        mOverlay.setVisibility(View.GONE);
        Glide.with(mAvatar).clear(mAvatar);
        mRoot.setBackgroundColor(Color.parseColor("#0F0F0F"));
        mPlayerView.setResizeMode(mSavedResizeMode);
        mPlayerView.setUseController(true);
        mFullscreenButton.setVisibility(View.VISIBLE);
        // Vuelve al layout normal según la orientación actual
        mFragment.restoreNormalLayout();
    }

    private void startTick() {
        mHandler.removeCallbacks(mTick);
        if (mActive && mResumed) {
            mHandler.post(mTick);
        }
    }

    private void updateProgress() {
        long duration = mFragment.getDurationMs();
        if (duration > 0) {
            float fraction = Math.min(1f, Math.max(0f, mFragment.getPositionMs() / (float) duration));
            mProgress.setScaleX(fraction);
        }
    }

    private static boolean isEmptyText(CharSequence text) {
        return TextUtils.isEmpty(text) || "null".equals(text.toString());
    }

    private void refresh() {
        Video video = mFragment.getVideo();
        if (video == null) {
            return;
        }

        String title = video.getTitle();
        mTitle.setText(isEmptyText(title) ? null : title);

        boolean hasAuthor = !isEmptyText(video.author);
        mChannel.setText(hasAuthor ? video.author : null);
        mSubscribe.setVisibility(hasAuthor ? View.VISIBLE : View.INVISIBLE);

        // Mismos recursos y criterio que la lista: ON = relleno, OFF = contorno
        bindReaction(mLikeIcon, mLikeCount, mFragment.getButtonState(R.id.action_thumbs_up), video.likeCount, R.string.shorts_like);
        bindReaction(mDislikeIcon, mDislikeCount, mFragment.getButtonState(R.id.action_thumbs_down), video.dislikeCount, R.string.shorts_dislike);

        boolean subscribed = mFragment.getButtonState(R.id.action_subscribe) == PlayerUI.BUTTON_ON;
        mSubscribe.setText(subscribed ? R.string.shorts_subscribed : R.string.shorts_subscribe);
        mSubscribe.setBackgroundResource(subscribed ? R.drawable.bg_pill : R.drawable.bg_shorts_subscribe);
        mSubscribe.setTextColor(subscribed ? Color.parseColor("#AAAAAA") : Color.BLACK);

        if (!TextUtils.isEmpty(mChannelIconUrl)) {
            mAvatar.setVisibility(View.VISIBLE);
            Glide.with(mAvatar)
                    .load(mChannelIconUrl)
                    .override(120, 120)
                    .circleCrop()
                    .diskCacheStrategy(DiskCacheStrategy.ALL)
                    .into(mAvatar);
        } else {
            Glide.with(mAvatar).clear(mAvatar);
            mAvatar.setVisibility(View.GONE);
        }
    }

    private void bindReaction(ImageView icon, TextView count, int state, String text, int fallback) {
        boolean on = state == PlayerUI.BUTTON_ON;
        icon.setImageResource(on ? R.drawable.ic_thumb_up : R.drawable.ic_thumb_up_outline);
        count.setTextColor(on ? Color.WHITE : Color.parseColor("#E6FFFFFF"));
        if (!isEmptyText(text)) {
            count.setText(text);
        } else {
            count.setText(fallback);
        }
    }
}
