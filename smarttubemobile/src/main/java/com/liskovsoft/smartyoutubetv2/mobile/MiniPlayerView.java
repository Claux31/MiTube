package com.liskovsoft.smartyoutubetv2.mobile;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.support.v4.media.MediaMetadataCompat;
import android.support.v4.media.session.MediaControllerCompat;
import android.support.v4.media.session.MediaSessionCompat;
import android.support.v4.media.session.PlaybackStateCompat;
import android.util.AttributeSet;
import android.view.View;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.ViewConfiguration;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.bumptech.glide.Glide;
import com.liskovsoft.smartyoutubetv2.common.app.views.PlaybackView;
import com.liskovsoft.smartyoutubetv2.common.app.views.ViewManager;

import java.util.ArrayList;
import java.util.List;

/**
 * Mini reproductor de la sesión de Música: va justo encima de la barra inferior de cada pantalla. Se refleja de la
 * MediaSession de PlaybackFragment (por MediaControllerCompat, sin tocar el player) y solo trabaja mientras su
 * ventana es visible: al parar la pantalla se desconecta y se detiene el reloj del progreso.<br/>
 * PlaybackFragment publica el token con {@link #publish}: null = no hay música (la barra se oculta).
 */
public class MiniPlayerView extends FrameLayout {
    private static final long TICK_MS = 1000;

    private static MediaSessionCompat.Token sToken;
    /** Barras con ventana visible (normalmente una). */
    private static final List<MiniPlayerView> sActive = new ArrayList<>();

    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private final ImageView mArt;
    private final TextView mTitle;
    private final TextView mArtist;
    private final ImageButton mToggle;
    private final ProgressBar mProgress;

    private MediaControllerCompat mController;
    private MediaSessionCompat.Token mControllerToken;
    private String mArtUrl;
    private boolean mPlaying;
    // Teclado abierto (buscador): la barra se esconde para no quitar espacio a los resultados
    private boolean mImeOpen;
    private final int mOpenSlop;
    private float mDownY;
    private float mDownX;
    private boolean mSwiping;
    private VelocityTracker mVelocity;
    private final ImageButton mClose;
    private boolean mOpenedByDrag;

    private final MediaControllerCompat.Callback mCallback = new MediaControllerCompat.Callback() {
        @Override
        public void onPlaybackStateChanged(PlaybackStateCompat state) {
            applyState(state);
        }

        @Override
        public void onMetadataChanged(MediaMetadataCompat metadata) {
            applyMetadata(metadata);
        }

        @Override
        public void onSessionDestroyed() {
            sync();
        }
    };

    private final Runnable mTick = new Runnable() {
        @Override
        public void run() {
            updateProgress();
            if (mPlaying) {
                mHandler.postDelayed(this, TICK_MS);
            }
        }
    };

    public MiniPlayerView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        setBackgroundColor(0xFF212121);
        setVisibility(GONE);
        inflate(context, R.layout.view_mini_player, this);
        mArt = findViewById(R.id.mini_art);
        mTitle = findViewById(R.id.mini_title);
        mArtist = findViewById(R.id.mini_artist);
        mToggle = findViewById(R.id.mini_toggle);
        mProgress = findViewById(R.id.mini_progress);
        mClose = findViewById(R.id.mini_close);

        mOpenSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        // Tocar la barra: vuelve la instancia viva del reproductor, sin pasar por setVideo (no recarga nada)
        setOnClickListener(v -> openPlayer());
        mClose.setOnClickListener(v -> PlaybackFragment.closeMusic(getContext()));
        mToggle.setOnClickListener(v -> {
            if (mController == null) {
                return;
            }
            if (mPlaying) {
                mController.getTransportControls().pause();
            } else {
                mController.getTransportControls().play();
            }
        });
    }

    /**
     * Trae el reproductor al frente (muestra la capa de MainActivity) y sube desde abajo.
     */
    private void openPlayer() {
        Context context = getContext();
        // El reproductor es una capa de MainActivity: ViewManager la abre con el extra (y recuerda de dónde se vino)
        ViewManager.instance(context).startView(PlaybackView.class);
        Activity activity = findActivity(context);
        if (activity != null) {
            activity.overridePendingTransition(R.anim.hold, R.anim.hold); // la subida la hace el reproductor sobre su vista
        }
    }

    @Nullable
    private static Activity findActivity(Context context) {
        while (context instanceof ContextWrapper) {
            if (context instanceof Activity) {
                return (Activity) context;
            }
            context = ((ContextWrapper) context).getBaseContext();
        }
        return null;
    }

    /**
     * Gestos de la barra, decididos por la dirección dominante pasado el slop: hacia arriba abre el reproductor igual que
     * tocarla; hacia un lado la barra sigue al dedo y, si pasa el 40 % del ancho o va rápido, sale y cierra la música.
     */
    @Override
    public boolean onTouchEvent(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                mDownY = event.getRawY();
                mDownX = event.getRawX();
                mOpenedByDrag = false;
                mSwiping = false;
                if (mVelocity == null) {
                    mVelocity = VelocityTracker.obtain();
                } else {
                    mVelocity.clear();
                }
                mVelocity.addMovement(event);
                animate().cancel();
                break;
            case MotionEvent.ACTION_MOVE:
                if (mVelocity != null) {
                    mVelocity.addMovement(event);
                }
                float dx = event.getRawX() - mDownX;
                float dy = event.getRawY() - mDownY;
                if (mSwiping) {
                    setTranslationX(dx);
                } else if (!mOpenedByDrag) {
                    if (Math.abs(dx) > mOpenSlop && Math.abs(dx) > Math.abs(dy)) {
                        mSwiping = true;
                        setPressed(false);
                        if (getParent() != null) {
                            getParent().requestDisallowInterceptTouchEvent(true); // el menú lateral no debe quitarnos el gesto
                        }
                        setTranslationX(dx);
                    } else if (-dy > mOpenSlop * 2 && -dy > Math.abs(dx)) {
                        mOpenedByDrag = true;
                        setPressed(false);
                        openPlayer();
                    }
                }
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (mSwiping) {
                    mVelocity.addMovement(event);
                    endSwipe(event.getActionMasked() == MotionEvent.ACTION_UP);
                    mSwiping = false;
                    return true;
                }
                break;
            default:
                break;
        }
        // Tras abrir con el arrastre o al deslizar, el resto del gesto no debe contar como toque
        return mOpenedByDrag || mSwiping || super.onTouchEvent(event);
    }

    /** Al soltar: pasó el 40 % del ancho o iba rápido hacia ese lado = sale y cierra; si no, vuelve a su lugar. */
    private void endSwipe(boolean up) {
        float density = getResources().getDisplayMetrics().density;
        mVelocity.computeCurrentVelocity(1000);
        float tx = getTranslationX();
        float vx = mVelocity.getXVelocity();
        boolean far = Math.abs(tx) > getWidth() * 0.4f;
        boolean fast = Math.abs(vx) > 800 * density && vx * tx > 0;
        if (up && (far || fast)) {
            float target = tx < 0 ? -getWidth() : getWidth();
            animate().translationX(target).setDuration(150).withEndAction(() -> {
                PlaybackFragment.closeMusic(getContext());
                setTranslationX(0f); // la barra queda oculta; lista para la próxima música
            }).start();
        } else {
            animate().translationX(0f).setDuration(180).start();
        }
    }

    /**
     * Borde superior en pantalla de la barrita visible de la misma ventana que ref (-1 si no hay): el reproductor baja
     * hasta quedar justo ahí y se funde en ella.
     */
    static int visibleTopOnScreen(View ref) {
        for (MiniPlayerView view : sActive) {
            if (view.getVisibility() == VISIBLE && view.isAttachedToWindow() && view.getHeight() > 0
                    && view.getRootView() == ref.getRootView()) {
                int[] loc = new int[2];
                view.getLocationOnScreen(loc);
                return loc[1];
            }
        }
        return -1;
    }

    /** null = ya no hay música: todas las barras visibles se ocultan. */
    static void publish(@Nullable MediaSessionCompat.Token token) {
        if (token == null ? sToken == null : token.equals(sToken)) {
            return;
        }
        sToken = token;
        for (MiniPlayerView view : new ArrayList<>(sActive)) {
            view.sync();
        }
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        ViewCompat.setOnApplyWindowInsetsListener(this, (v, insets) -> {
            boolean open = insets.isVisible(WindowInsetsCompat.Type.ime());
            if (open != mImeOpen) {
                mImeOpen = open;
                if (mController != null) {
                    setVisibility(open ? GONE : VISIBLE);
                }
            }
            return insets;
        });
        ViewCompat.requestApplyInsets(this);
    }

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        if (visibility == VISIBLE) {
            if (!sActive.contains(this)) {
                sActive.add(this);
            }
            sync();
        } else {
            sActive.remove(this);
            disconnect();
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        if (mVelocity != null) {
            mVelocity.recycle();
            mVelocity = null;
        }
        sActive.remove(this);
        disconnect();
        super.onDetachedFromWindow();
    }

    private void sync() {
        if (sToken == null) {
            disconnect();
            setVisibility(GONE);
            return;
        }
        if (mController == null || !sToken.equals(mControllerToken)) {
            disconnect();
            try {
                mController = new MediaControllerCompat(getContext(), sToken);
            } catch (Exception e) {
                setVisibility(GONE);
                return;
            }
            mControllerToken = sToken;
            mController.registerCallback(mCallback);
        }
        setVisibility(mImeOpen ? GONE : VISIBLE);
        applyMetadata(mController.getMetadata());
        applyState(mController.getPlaybackState());
    }

    private void disconnect() {
        mHandler.removeCallbacks(mTick);
        mPlaying = false;
        if (mController != null) {
            mController.unregisterCallback(mCallback);
            mController = null;
            mControllerToken = null;
        }
    }

    private void applyMetadata(@Nullable MediaMetadataCompat md) {
        if (md == null) {
            return;
        }
        mTitle.setText(md.getString(MediaMetadataCompat.METADATA_KEY_TITLE));
        mArtist.setText(md.getString(MediaMetadataCompat.METADATA_KEY_ARTIST));
        String url = md.getString(MediaMetadataCompat.METADATA_KEY_ALBUM_ART_URI);
        // La carátula se baja una vez por canción
        if (url != null && !url.equals(mArtUrl)) {
            mArtUrl = url;
            Glide.with(getContext().getApplicationContext()).load(url).centerCrop().into(mArt);
        }
        updateProgress();
    }

    private void applyState(@Nullable PlaybackStateCompat state) {
        int s = state != null ? state.getState() : PlaybackStateCompat.STATE_NONE;
        boolean playing = s == PlaybackStateCompat.STATE_PLAYING || s == PlaybackStateCompat.STATE_BUFFERING;
        mPlaying = playing;
        mToggle.setImageResource(playing ? R.drawable.ic_mini_pause : R.drawable.ic_mini_play);
        mToggle.setContentDescription(getContext().getString(playing ? R.string.playback_pause : R.string.playback_play));
        updateProgress();
        // El reloj corre solo mientras suena y la barra es visible
        mHandler.removeCallbacks(mTick);
        if (playing) {
            mHandler.postDelayed(mTick, TICK_MS);
        }
    }

    private void updateProgress() {
        if (mController == null) {
            return;
        }
        MediaMetadataCompat md = mController.getMetadata();
        PlaybackStateCompat state = mController.getPlaybackState();
        long duration = md != null ? md.getLong(MediaMetadataCompat.METADATA_KEY_DURATION) : 0;
        if (state == null || duration <= 0) {
            mProgress.setProgress(0);
            return;
        }
        long position = state.getPosition();
        if (mPlaying) {
            // La posición publicada es la del último evento: se extrapola con el reloj
            position += (long) ((SystemClock.elapsedRealtime() - state.getLastPositionUpdateTime()) * state.getPlaybackSpeed());
        }
        mProgress.setProgress((int) Math.max(0, Math.min(1000, position * 1000 / duration)));
    }
}
