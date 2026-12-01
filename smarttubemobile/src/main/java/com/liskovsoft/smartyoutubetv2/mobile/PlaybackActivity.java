package com.liskovsoft.smartyoutubetv2.mobile;

import android.content.res.Configuration;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.content.pm.ActivityInfo;
import android.widget.ImageButton;

import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.recyclerview.widget.SimpleItemAnimator;

import com.google.android.exoplayer2.DefaultRenderersFactory;
import com.google.android.exoplayer2.SimpleExoPlayer;
import com.google.android.exoplayer2.trackselection.AdaptiveTrackSelection;
import com.google.android.exoplayer2.trackselection.DefaultTrackSelector;
import com.google.android.exoplayer2.ui.PlayerView;
import com.liskovsoft.mediaserviceinterfaces.data.MediaItemFormatInfo;
import com.liskovsoft.sharedutils.mylogger.Log;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.VideoGroup;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.manager.PlayerUI;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.ui.ChatReceiver;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.ui.SeekBarSegment;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.PlaybackPresenter;
import com.liskovsoft.smartyoutubetv2.common.app.views.PlaybackView;
import com.liskovsoft.smartyoutubetv2.common.exoplayer.controller.ExoPlayerController;
import com.liskovsoft.smartyoutubetv2.common.exoplayer.other.ExoPlayerInitializer;
import com.liskovsoft.smartyoutubetv2.common.exoplayer.selector.FormatItem;
import com.liskovsoft.smartyoutubetv2.common.exoplayer.versions.renderer.CustomOverridesRenderersFactory;
import com.liskovsoft.smartyoutubetv2.common.exoplayer.versions.selector.RestoreTrackSelector;

import java.io.InputStream;
import java.util.List;

/**
 * Reproductor móvil a pantalla completa. Equivale a PlaybackActivity + PlaybackFragment (TV), sin Leanback.<br/>
 * Implementa PlaybackView directamente (la plantilla es EmbedPlayerView) y usa el PlayerView estándar de ExoPlayer.<br/>
 * Ciclo de vida copiado de PlaybackFragment: el player se crea en onStart y se libera en onStop.
 * Los métodos de interfaz sin equivalente móvil (sugerencias, chat, overlay de TV...) son no-op.
 */
public class PlaybackActivity extends MobileActivity implements PlaybackView {
    private static final String TAG = PlaybackActivity.class.getSimpleName();

    private PlayerView mPlayerView;
    private SimpleExoPlayer mPlayer;
    private ExoPlayerInitializer mPlayerInitializer;
    private ExoPlayerController mExoPlayerController;
    private PlaybackPresenter mPlaybackPresenter;
    private Video mVideo;
    private boolean mIsEngineBlocked;

    private RatioFrameLayout mVideoBox;
    private RecyclerView mList;
    private ImageButton mFullscreenButton;
    private PlaybackListAdapter mAdapter;
    // Tras salir de pantalla completa se suelta el bloqueo de orientación en cuanto llega el giro a vertical
    private boolean mReleaseOrientationLock;
    private ShortsController mShorts;
    // Chat en vivo (solo lectura): receptor activo, hoja y si el usuario la cerró con la X
    private ChatReceiver mChatReceiver;
    private ChatAdapter mChatAdapter;
    private View mChatSheet;
    private boolean mChatClosedByUser;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        setContentView(R.layout.activity_playback);
        // Reemplaza el listener de insets de MobileActivity: en horizontal el video va sin padding
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(android.R.id.content), (v, insets) -> {
            if (isLandscape()) {
                v.setPadding(0, 0, 0, 0);
            } else {
                Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
                v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            }
            return insets;
        });
        mPlayerView = findViewById(R.id.playback_player_view);
        // Solo los controles se apartan del borde curvo / recorte de cámara (el fondo translúcido y el video no se mueven).
        // En vertical el contenido ya lleva padding de barras, así que aquí no se suma nada.
        ViewCompat.setOnApplyWindowInsetsListener(mPlayerView.findViewById(R.id.playback_controls_root), (v, insets) -> {
            if (isLandscape()) {
                Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
                v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            } else {
                v.setPadding(0, 0, 0, 0);
            }
            return insets;
        });
        mVideoBox = findViewById(R.id.playback_video_box);
        mList = findViewById(R.id.playback_list);
        // El botón vive dentro del controlador de ExoPlayer: aparece y se esconde con los controles
        mFullscreenButton = mPlayerView.findViewById(R.id.playback_fullscreen);

        mPlaybackPresenter = PlaybackPresenter.instance(this);
        mAdapter = new PlaybackListAdapter((int) (160 * getResources().getDisplayMetrics().density), new PlaybackListAdapter.Listener() {
            @Override
            public void onButton(int buttonId, int currentState) {
                mPlaybackPresenter.onButtonClicked(buttonId, currentState);
            }

            @Override
            public void onVideoClicked(Video video) {
                mPlaybackPresenter.onSuggestionItemClicked(video);
                // Un capítulo solo salta dentro del video: la lista no se mueve
                if (!video.isChapter) {
                    mList.scrollToPosition(0);
                }
            }

            @Override
            public void onVideoLongClicked(Video video) {
                mPlaybackPresenter.onSuggestionItemLongClicked(video);
            }

            @Override
            public void onChatClicked() {
                if (mChatReceiver != null) {
                    mChatClosedByUser = false;
                    updateChatSheet();
                } else {
                    // Sin receptor el chat está apagado (PlayerData.isLiveChatEnabled viene falso por defecto): se activa como el botón de TV
                    mPlaybackPresenter.onButtonClicked(R.id.action_chat, PlayerUI.BUTTON_OFF);
                }
            }
        });
        mList.setLayoutManager(new LinearLayoutManager(this));
        mList.setAdapter(mAdapter);
        // La cabecera se reenlaza varias veces al llegar los datos: sin animación de cambio para que no parpadee
        if (mList.getItemAnimator() instanceof SimpleItemAnimator) {
            ((SimpleItemAnimator) mList.getItemAnimator()).setSupportsChangeAnimations(false);
        }

        mChatSheet = findViewById(R.id.live_chat_sheet);
        mChatAdapter = new ChatAdapter();
        RecyclerView chatList = findViewById(R.id.live_chat_list);
        chatList.setLayoutManager(new LinearLayoutManager(this));
        chatList.setAdapter(mChatAdapter);
        chatList.setItemAnimator(null); // mensajes rápidos: sin animaciones
        findViewById(R.id.live_chat_close).setOnClickListener(v -> {
            mChatClosedByUser = true; // sigue recibiendo mensajes
            updateChatSheet();
        });

        mFullscreenButton.setOnClickListener(v -> toggleFullscreen());
        mShorts = new ShortsController(this, mPlayerView, mVideoBox, mList, mFullscreenButton);
        applyLayoutForOrientation(isLandscape());

        // Mientras se reproduce, la pantalla no se apaga
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        mPlayerInitializer = new ExoPlayerInitializer(this);
        mPlaybackPresenter.setView(this);
        mExoPlayerController = new ExoPlayerController(this, mPlaybackPresenter);
        // Igual que TV: onViewInitialized inicia los controladores
        mPlaybackPresenter.onViewInitialized();
    }

    @Override
    protected void onStart() {
        super.onStart();

        initializePlayer();
    }

    @Override
    protected void onStop() {
        super.onStop();

        if (!mIsEngineBlocked) {
            releasePlayer();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        applyBarsForOrientation();

        // Sin esto ViewManager no sabe que esta pantalla está arriba
        getViewManager().addTop(this);
        mPlaybackPresenter.onViewResumed();
        mShorts.onResume();
    }

    @Override
    protected void onPause() {
        super.onPause();

        mPlaybackPresenter.onViewPaused();
        mShorts.onPause();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();

        releasePlayer();
        mPlaybackPresenter.onViewDestroyed();
    }

    /**
     * MotherActivity fuerza aquí el tema de color de TV. En móvil no se usa.
     */
    @Override
    protected void initTheme() {
        // NOP
    }

    @Override
    public void finish() {
        // Siempre tiene padre (MainActivity): volver a él
        finishReally();
    }

    @Override
    public void finishReally() {
        // Igual que TV: corrige el orden de las vistas en ViewManager
        getViewManager().startParentView(this);
        super.finishReally();
        releasePlayer();
        mPlaybackPresenter.onFinish();
    }

    /**
     * En vertical las barras quedan visibles (MobileActivity ya pone padding con los insets, así los controles
     * no quedan bajo la barra de navegación). En horizontal: inmersivo como YouTube, las barras
     * se esconden y reaparecen al deslizar desde el borde; al aparecer, el padding de MobileActivity
     * mueve los controles para que no queden tapados.
     */
    @SuppressWarnings("deprecation")
    private void applyBarsForOrientation() {
        boolean landscape = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;

        // El video usa también la zona del recorte de cámara solo en horizontal
        if (Build.VERSION.SDK_INT >= 28) {
            getWindow().getAttributes().layoutInDisplayCutoutMode = landscape
                    ? WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                    : WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT;
            getWindow().setAttributes(getWindow().getAttributes());
        }

        if (!landscape) {
            return; // MobileActivity ya las dejó visibles
        }

        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController controller = getWindow().getInsetsController();
            // Sin esto el sistema reserva el espacio de las barras ocultas
            getWindow().setDecorFitsSystemWindows(false);
            if (controller != null) {
                controller.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                controller.hide(WindowInsets.Type.systemBars());
            }
        } else {
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        }
    }

    private boolean isLandscape() {
        return getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
    }

    /**
     * Horizontal: solo el video a pantalla completa. Vertical: video 16:9 y lista debajo.
     */
    private void applyLayoutForOrientation(boolean landscape) {
        if (mShorts != null && mShorts.isActive()) {
            mShorts.applyLayout(); // modo Shorts: siempre a pantalla completa
            return;
        }
        mList.setVisibility(landscape ? View.GONE : View.VISIBLE);
        mVideoBox.setRatioEnabled(!landscape);
        ViewGroup.LayoutParams params = mVideoBox.getLayoutParams();
        params.height = landscape ? ViewGroup.LayoutParams.MATCH_PARENT : ViewGroup.LayoutParams.WRAP_CONTENT;
        mVideoBox.setLayoutParams(params);
        mFullscreenButton.setImageResource(landscape ? R.drawable.ic_fullscreen_exit : R.drawable.ic_fullscreen);
    }

    /** Lo llama ShortsController al salir del modo Shorts. */
    void restoreNormalLayout() {
        applyLayoutForOrientation(isLandscape());
    }

    /**
     * La hoja se ve solo con receptor, en vertical, sin Shorts y si el usuario no la cerró.
     * En horizontal se oculta y al volver a vertical reaparece (mChatClosedByUser no cambia).
     */
    private void updateChatSheet() {
        boolean show = mChatReceiver != null && !mChatClosedByUser && !isLandscape() && !(mShorts != null && mShorts.isActive());
        mChatSheet.setVisibility(show ? View.VISIBLE : View.GONE);
        mAdapter.setChatSheetShown(show);
    }

    private void toggleFullscreen() {
        if (isLandscape()) {
            exitFullscreen();
        } else {
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
        }
    }

    private void exitFullscreen() {
        mReleaseOrientationLock = true;
        setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
    }

    @Override
    public void onBackPressed() {
        // Atrás en horizontal vuelve a vertical en vez de cerrar el reproductor
        if (isLandscape()) {
            exitFullscreen();
            return;
        }

        super.onBackPressed();
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);

        // Girar no recrea la Activity (configChanges): hay que mostrar u ocultar las barras a mano
        boolean landscape = newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE;
        applyLayoutForOrientation(landscape);
        updateChatSheet();

        if (landscape) {
            applyBarsForOrientation();
            ViewCompat.requestApplyInsets(findViewById(android.R.id.content));
        } else {
            applyBarsForOrientation(); // solo restablece el modo de recorte
            restoreSystemBars(this);
            ViewCompat.requestApplyInsets(findViewById(android.R.id.content));

            if (mReleaseOrientationLock) {
                // Ya en vertical: de nuevo que siga al sensor
                mReleaseOrientationLock = false;
                setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
            }
        }
    }

    private void initializePlayer() {
        if (mPlayer != null) {
            return;
        }

        // Mismo orden que PlaybackFragment#createPlayer
        DefaultTrackSelector trackSelector = new RestoreTrackSelector(new AdaptiveTrackSelection.Factory());
        mExoPlayerController.setTrackSelector(trackSelector);

        DefaultRenderersFactory renderersFactory = new CustomOverridesRenderersFactory(this);
        mPlayer = mPlayerInitializer.createPlayer(this, renderersFactory, trackSelector);
        mExoPlayerController.setPlayer(mPlayer);
        mPlayerView.setPlayer(mPlayer);

        mPlaybackPresenter.setView(this); // por si otra vista (embed) la reemplazó
        mPlaybackPresenter.onEngineInitialized(); // aquí arranca la carga del video
    }

    private void releasePlayer() {
        if (mPlayer == null) {
            return;
        }

        Log.d(TAG, "Liberando el player...");
        mPlaybackPresenter.onEngineReleased();
        mPlayerView.setPlayer(null);
        mPlayerInitializer.release();
        // Evita llamadas al controlador cuando el player ya no existe
        mExoPlayerController.release();
        mPlayer = null;
    }

    // ---- Interfaz PlaybackView / PlayerManager ----

    // Sugerencias: sin equivalente móvil todavía

    @Override
    public void updateSuggestions(VideoGroup group) {
        mAdapter.updateSuggestions(group);
    }

    @Override
    public void removeSuggestions(VideoGroup group) {
        mAdapter.removeSuggestions(group);
    }

    @Override
    public int getSuggestionsIndex(VideoGroup group) {
        return mAdapter.getSuggestionsIndex(group);
    }

    @Override
    public VideoGroup getSuggestionsByIndex(int index) {
        return mAdapter.getSuggestionsByIndex(index);
    }

    // Sin foco de control remoto en móvil
    @Override
    public void focusSuggestedItem(int index) {
    }

    @Override
    public void focusSuggestedItem(Video video) {
    }

    @Override
    public void resetSuggestedPosition() {
        mList.scrollToPosition(0);
    }

    @Override
    public boolean isSuggestionsEmpty() {
        return mAdapter.isSuggestionsEmpty();
    }

    @Override
    public void clearSuggestions() {
        mAdapter.clearSuggestions();
    }

    @Override
    public void showSuggestions(boolean show) {
        // Las sugerencias siempre están en la lista inferior
    }

    @Override
    public boolean isSuggestionsShown() {
        // Siempre falso: SuggestionsController no recarga las sugerencias de un video nuevo si cree que el usuario las está viendo
        return false;
    }

    // Overlay y controles de TV: los controles estándar de PlayerView se manejan solos

    @Override
    public void showOverlay(boolean show) {
        showControls(show);
    }

    @Override
    public boolean isOverlayShown() {
        return isControlsShown();
    }

    @Override
    public void showControls(boolean show) {
        if (mPlayerView == null) {
            return;
        }

        if (show) {
            mPlayerView.showController();
        } else {
            mPlayerView.hideController();
        }
    }

    @Override
    public boolean isControlsShown() {
        return mPlayerView != null && mPlayerView.isControllerVisible();
    }

    @Override
    public int getButtonState(int buttonId) {
        return mAdapter.getButtonState(buttonId);
    }

    @Override
    public void setButtonState(int buttonId, int buttonState) {
        mAdapter.setButtonState(buttonId, buttonState);
        mShorts.onStateChanged(null);
    }

    @Override
    public void setChannelIcon(String iconUrl) {
        mAdapter.setChannelIcon(iconUrl);
        mShorts.onStateChanged(iconUrl);
    }

    @Override
    public void setSeekPreviewTitle(String title) {
    }

    @Override
    public void setNextTitle(Video nextVideo) {
    }

    @Override
    public void showDebugInfo(boolean show) {
    }

    @Override
    public void showSubtitles(boolean show) {
    }

    @Override
    public void loadStoryboard() {
    }

    @Override
    public void setTitle(String title) {
        mAdapter.setTitle(title);
    }

    @Override
    public void showProgressBar(boolean show) {
        // PlayerView ya muestra su propio indicador de carga (show_buffering)
    }

    @Override
    public void setSeekBarSegments(List<SeekBarSegment> segments) {
    }

    @Override
    public void updateEndingTime() {
    }

    @Override
    public void setChatReceiver(ChatReceiver chatReceiver) {
        if (mChatReceiver == chatReceiver) {
            return;
        }
        if (mChatReceiver != null) {
            mChatReceiver.setCallback(null);
        }
        mChatReceiver = chatReceiver;
        mChatAdapter.clear();
        mChatClosedByUser = false;
        if (chatReceiver != null) {
            chatReceiver.setCallback(item -> mChatAdapter.add(item));
        }
        updateChatSheet();
    }

    @Override
    public void showBackground(String url) {
    }

    @Override
    public void showBackgroundColor(int colorResId) {
    }

    @Override
    public void resetPlayerState() {
    }

    // Video actual

    @Override
    public void setVideo(Video item) {
        mVideo = item;
        mAdapter.setVideo(item);
        mShorts.onVideo(item);
        updateChatSheet(); // si entró o salió del modo Shorts

        if (mExoPlayerController != null) {
            mExoPlayerController.setVideo(mVideo);
        }
    }

    @Override
    public Video getVideo() {
        return mVideo;
    }

    @Override
    public boolean isEmbed() {
        return false;
    }

    // Apertura de medios: delegan en ExoPlayerController

    @Override
    public void openSabr(MediaItemFormatInfo formatInfo) {
        mExoPlayerController.openSabr(formatInfo);
    }

    @Override
    public void openDash(MediaItemFormatInfo formatInfo) {
        mExoPlayerController.openDash(formatInfo);
    }

    @Override
    public void openDash(InputStream dashManifest) {
        mExoPlayerController.openDash(dashManifest);
    }

    @Override
    public void openDashUrl(String dashManifestUrl) {
        mExoPlayerController.openDashUrl(dashManifestUrl);
    }

    @Override
    public void openHlsUrl(String hlsPlaylistUrl) {
        mExoPlayerController.openHlsUrl(hlsPlaylistUrl);
    }

    @Override
    public void openUrlList(List<String> urlList) {
        mExoPlayerController.openUrlList(urlList);
    }

    @Override
    public void openMerged(MediaItemFormatInfo formatInfo, String hlsPlaylistUrl) {
        mExoPlayerController.openMerged(formatInfo, hlsPlaylistUrl);
    }

    @Override
    public void openMerged(InputStream dashManifest, String hlsPlaylistUrl) {
        mExoPlayerController.openMerged(dashManifest, hlsPlaylistUrl);
    }

    // Estado del motor

    @Override
    public long getPositionMs() {
        return mPlayer != null ? mExoPlayerController.getPositionMs() : 0;
    }

    @Override
    public void setPositionMs(long positionMs) {
        if (mPlayer != null) {
            mExoPlayerController.setPositionMs(positionMs);
        }
    }

    @Override
    public long getDurationMs() {
        return mPlayer != null ? mExoPlayerController.getDurationMs() : 0;
    }

    @Override
    public void setPlayWhenReady(boolean play) {
        if (mPlayer != null) {
            mExoPlayerController.setPlayWhenReady(play);
        }
    }

    @Override
    public boolean getPlayWhenReady() {
        return mPlayer != null && mExoPlayerController.getPlayWhenReady();
    }

    @Override
    public boolean isPlaying() {
        return mPlayer != null && mExoPlayerController.isPlaying();
    }

    @Override
    public boolean isLoading() {
        return mPlayer != null && mExoPlayerController.isLoading();
    }

    @Override
    public List<FormatItem> getVideoFormats() {
        return mExoPlayerController.getVideoFormats();
    }

    @Override
    public List<FormatItem> getAudioFormats() {
        return mExoPlayerController.getAudioFormats();
    }

    @Override
    public List<FormatItem> getSubtitleFormats() {
        return mExoPlayerController.getSubtitleFormats();
    }

    @Override
    public void setFormat(FormatItem option) {
        if (mPlayer != null) {
            mExoPlayerController.selectFormat(option);
        }
    }

    @Override
    public FormatItem getVideoFormat() {
        return mExoPlayerController.getVideoFormat();
    }

    @Override
    public FormatItem getAudioFormat() {
        return mExoPlayerController.getAudioFormat();
    }

    @Override
    public FormatItem getSubtitleFormat() {
        return mExoPlayerController.getSubtitleFormat();
    }

    @Override
    public boolean isEngineInitialized() {
        return mPlayer != null;
    }

    @Override
    public void restartEngine() {
        releasePlayer();
        initializePlayer();
    }

    @Override
    public void reloadPlayback() {
        if (mPlayer != null) {
            mPlaybackPresenter.onEngineReleased();
            mPlaybackPresenter.onEngineInitialized();
        }
    }

    @Override
    public void blockEngine(boolean block) {
        mIsEngineBlocked = block;
    }

    @Override
    public boolean isEngineBlocked() {
        return mIsEngineBlocked;
    }

    @Override
    public boolean isInPIPMode() {
        return false;
    }

    @Override
    public boolean containsMedia() {
        return mExoPlayerController != null && mExoPlayerController.containsMedia();
    }

    @Override
    public void setSpeed(float speed) {
        if (mExoPlayerController != null) {
            mExoPlayerController.setSpeed(speed);
        }
    }

    @Override
    public float getSpeed() {
        return mExoPlayerController != null ? mExoPlayerController.getSpeed() : 1f;
    }

    @Override
    public void setPitch(float pitch) {
        if (mExoPlayerController != null) {
            mExoPlayerController.setPitch(pitch);
        }
    }

    @Override
    public float getPitch() {
        return mExoPlayerController != null ? mExoPlayerController.getPitch() : 1f;
    }

    @Override
    public void setVolume(float volume) {
        if (mExoPlayerController != null) {
            mExoPlayerController.setVolume(volume);
        }
    }

    @Override
    public float getVolume() {
        return mExoPlayerController != null ? mExoPlayerController.getVolume() : 1f;
    }

    // Geometría del video: sin ajustes por ahora

    @Override
    public void setZoomPercents(int percents) {
    }

    @Override
    public int getResizeMode() {
        return mPlayerView != null ? mPlayerView.getResizeMode() : 0;
    }

    @Override
    public void setResizeMode(int mode) {
        if (mPlayerView != null) {
            mPlayerView.setResizeMode(mode);
        }
    }

    @Override
    public void setAspectRatio(float ratio) {
    }

    @Override
    public void setRotationAngle(int angle) {
    }

    @Override
    public void setVideoFlipEnabled(boolean enabled) {
    }

    @Override
    public void setVideoGravity(int gravity) {
    }

    @Override
    public Throwable getUnthrownError() {
        return mPlayer != null ? mExoPlayerController.getUnthrownError() : null;
    }
}
