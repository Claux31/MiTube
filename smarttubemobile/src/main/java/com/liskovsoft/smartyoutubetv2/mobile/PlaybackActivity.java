package com.liskovsoft.smartyoutubetv2.mobile;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.os.Build;
import android.os.Bundle;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.animation.AnimationUtils;
import android.view.animation.DecelerateInterpolator;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.recyclerview.widget.SimpleItemAnimator;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.google.android.exoplayer2.C;
import com.google.android.exoplayer2.DefaultRenderersFactory;
import com.google.android.exoplayer2.Player;
import com.google.android.exoplayer2.SimpleExoPlayer;
import com.google.android.exoplayer2.trackselection.AdaptiveTrackSelection;
import com.google.android.exoplayer2.trackselection.DefaultTrackSelector;
import com.google.android.exoplayer2.ui.PlayerView;
import com.liskovsoft.mediaserviceinterfaces.data.MediaGroup;
import com.liskovsoft.mediaserviceinterfaces.data.MediaItemFormatInfo;
import com.liskovsoft.youtubeapi.service.YouTubeServiceManager;
import io.reactivex.disposables.Disposable;
import com.liskovsoft.sharedutils.mylogger.Log;
import com.liskovsoft.smartyoutubetv2.common.app.views.ViewManager;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Playlist;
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
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.listener.PlayerEventListener;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.manager.PlayerConstants;
import com.liskovsoft.smartyoutubetv2.common.prefs.PlayerData;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashSet;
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
    // Controles de la notificación y la pantalla de bloqueo; viven con el player
    private PlaybackSession mSession;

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
    // Solo audio (videos de Música): el renderer de video se apaga y una carátula tapa la superficie, bajo los controles
    private ImageView mCover;
    private boolean mAudioOnly;
    // Selector «Música / Video»: encima de la carátula y de los controles para recibir los toques
    private View mModeSwitch;
    private TextView mModeMusic;
    private TextView mModeVideo;
    private DefaultTrackSelector mTrackSelector;
    // Barra superior del controlador: botón CC (resaltado si hay subtítulos prendidos)
    private ImageButton mCcButton;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        sInstance = this;

        setContentView(R.layout.activity_playback);
        // La ventana es translúcida (PlayerTheme): el fondo opaco lo pone el contenido, que es lo que se arrastra y se anima
        mContent = findViewById(android.R.id.content);
        mContent.setBackgroundColor(0xFF0F0F0F);
        mSlop = ViewConfiguration.get(this).getScaledTouchSlop();
        // Sin animación de ventana (no se recorta): la subida la hace slideIn() sobre la vista, por encima de la barra inferior
        mEnterPending = true;
        if (Build.VERSION.SDK_INT >= 34) {
            overrideActivityTransition(Activity.OVERRIDE_TRANSITION_OPEN, R.anim.hold, R.anim.hold);
        } else {
            overridePendingTransition(R.anim.hold, R.anim.hold);
        }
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
        // La carátula se inserta justo antes del controlador: queda sobre el video y bajo los controles
        mCover = new ImageView(this);
        mCover.setBackgroundColor(0xFF000000);
        mCover.setScaleType(ImageView.ScaleType.FIT_CENTER);
        mCover.setVisibility(View.GONE);
        View controller = mPlayerView.findViewById(com.google.android.exoplayer2.ui.R.id.exo_controller);
        mPlayerView.addView(mCover, Math.max(0, mPlayerView.indexOfChild(controller)),
                new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        mModeSwitch = getLayoutInflater().inflate(R.layout.view_mode_switch, mPlayerView, false);
        mModeMusic = mModeSwitch.findViewById(R.id.mode_music);
        mModeVideo = mModeSwitch.findViewById(R.id.mode_video);
        mModeMusic.setOnClickListener(v -> setAudioOnly(true));
        mModeVideo.setOnClickListener(v -> setAudioOnly(false));
        mPlayerView.addView(mModeSwitch);
        // En horizontal el selector baja con la barra de estado, igual que los controles
        final int modeMargin = (int) (10 * getResources().getDisplayMetrics().density);
        ViewCompat.setOnApplyWindowInsetsListener(mModeSwitch, (v, insets) -> {
            int top = isLandscape() ? insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout()).top : 0;
            ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) v.getLayoutParams();
            if (lp.topMargin != modeMargin + top) {
                lp.topMargin = modeMargin + top;
                v.setLayoutParams(lp);
            }
            return insets;
        });
        // En horizontal el selector aparece y se esconde con los controles (solo en el evento, nunca por cuadro)
        mPlayerView.setControllerVisibilityListener(visibility -> updateModeSwitchVisibility());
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
                openSuggestion(video);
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
        // Barra superior: salir (igual que atrás), CC y ajustes. Viven en el controlador, así que se esconden con él
        // y en Shorts / pantalla de música (controlador apagado) no aparecen
        mPlayerView.findViewById(R.id.playback_close).setOnClickListener(v -> onBackPressed());
        mCcButton = mPlayerView.findViewById(R.id.playback_cc);
        mCcButton.setOnClickListener(v -> toggleSubtitles());
        mPlayerView.findViewById(R.id.playback_settings).setOnClickListener(v -> new PlayerSettingsSheet(this, this::refreshCcButton).show());
        mShorts = new ShortsController(this, mPlayerView, mVideoBox, mList, mFullscreenButton);
        applyLayoutForOrientation(isLandscape());

        // Mientras se reproduce, la pantalla no se apaga
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        mPlayerInitializer = new ExoPlayerInitializer(this);
        mPlaybackPresenter.setView(this);
        mExoPlayerController = new ExoPlayerController(this, interceptSongEnd(mPlaybackPresenter));
        // Igual que TV: onViewInitialized inicia los controladores
        mPlaybackPresenter.onViewInitialized();

        // Android 13+: sin este permiso la notificación (y los controles de la pantalla de bloqueo) no se muestran
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 1);
        }
    }

    @Override
    protected void onStart() {
        super.onStart();

        // Si volvió de minimizarse, la vista quedó encogida abajo: se restablece antes de mostrarse
        resetContent();
        if (mEnterPending || mHidden) {
            slideIn();
        }

        if (mPlayer != null) {
            // Volvió de segundo plano con el player vivo: no se crea otro ni se reinicia el video.
            // PlayerView sigue enlazado al player y su superficie se recrea sola.
            mIsEngineBlocked = false;
            mPlaybackPresenter.setView(this);
            return;
        }
        initializePlayer();
    }

    @Override
    protected void onStop() {
        super.onStop();

        // Música: siempre sigue sonando. Video normal: solo con «En marcha» activado en la tuerca.
        if (mPlayer != null && !isFinishing() && (mMusicSession || MobilePlaybackService.isVideoBackgroundEnabled(this))) {
            mIsEngineBlocked = true;
        }
        if (!mIsEngineBlocked) {
            releasePlayer();
            MobilePlaybackService.stop(this);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        applyBarsForOrientation();

        mHidden = false;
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
        if (mVelocity != null) {
            mVelocity.recycle();
            mVelocity = null;
        }
        if (sInstance == this) {
            sInstance = null;
        }

        endMusicSession();

        releasePlayer();
        MobilePlaybackService.stop(this);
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
        endMusicSession(); // salir del reproductor termina la sesión de Música
        if (mHidden) {
            // Escondido (la música terminó o se cerró desde la notificación): no se trae ninguna pantalla al frente
            getViewManager().removeTop(this);
        } else {
            // Igual que TV: corrige el orden de las vistas en ViewManager
            getViewManager().startParentView(this);
        }
        super.finishReally();
        releasePlayer();
        MobilePlaybackService.stop(this); // sale la notificación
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

    /**
     * El Video que llega al reproductor ya no conserva su grupo (belongsToMusic() da falso aunque se abra desde Música),
     * por eso BrowseFragment anota de dónde se abrió: sOpenedFromMusic dice si fue la sección Música y sOriginFresh que
     * hay una apertura nueva sin consumir. Los videos que se tocan dentro del reproductor no pasan por BrowseFragment,
     * así que la sesión de Música (mMusicSession) se decide solo con la primera apertura y dura hasta salir.
     */
    /**
     * Prueba de radio automática: en sesión de Música el video se abre con la lista Mix (RD + id), así Watch Next
     * devuelve las canciones del Mix y «siguiente» avanza por ellas. Solo si el video no trae ya una lista.
     */
    /**
     * true si el playlistId es una radio/mix infinito (RD + videoId, RDAMVM, RDEM, RDMM, RDTMAK...). Todo lo que empieza
     * con "RD" lo es, salvo RDCLAK5uy_ y RDTMAK5uy_ (Replay Mix y similares): son listas curadas de YouTube Music,
     * finitas, y se tratan como una PL.
     */
    static boolean isRadioListId(String listId) {
        return listId != null && listId.startsWith("RD")
                && !listId.startsWith("RDCLAK5uy_") && !listId.startsWith("RDTMAK5uy_");
    }

    static void applyMusicMix(Video video) {
        if (video != null && video.playlistId == null && video.videoId != null) {
            video.playlistId = "RD" + video.videoId;
        }
    }

    private void openSuggestion(Video video) {
        if (mMusicSession && !video.isChapter) {
            applyMusicMix(video);
        }
        mPlaybackPresenter.onSuggestionItemClicked(video);
    }

    static boolean sOpenedFromMusic;
    static boolean sOriginFresh;
    /** Lista completa que ChannelUploadsActivity deja al abrir un tema desde Música; setVideo la toma y la pone en null. */
    static List<Video> sPendingSongList;
    static String sPendingSongListId;
    /** Grupo con la clave de la página siguiente, si la lista no terminó de paginar; se consume junto a sPendingSongList. */
    static MediaGroup sPendingSongGroup;
    private static final int SONG_MAX_PAGES = 40;
    // Páginas seguidas sin ningún tema nuevo tras las que se da por terminada la carga
    private static final int SONG_MAX_EMPTY_PAGES = 3;
    // Carga en segundo plano de las páginas que faltan de mSongList; una sola suscripción a la vez
    private Disposable mSongPager;
    private boolean mMusicSession;
    // Instancia viva (para cerrarla desde la notificación) y si está escondida con la música sonando (atrás en Música)
    private static PlaybackActivity sInstance;
    private boolean mHidden;
    // Vista raíz que se arrastra y se anima al minimizar; mLeaving = animación de salida en curso (se ignora atrás y arrastre)
    private View mContent;
    private boolean mLeaving;
    // Apertura nueva: la primera vez que se muestra sube con slideIn()
    private boolean mEnterPending;
    private int mSlop;
    private boolean mDragArmed;
    private boolean mDragging;
    private float mDownX;
    private float mDownY;
    private VelocityTracker mVelocity;
    // Lista completa de la playlist en curso (sesión de Música): no se encoge con las recargas de página del adapter
    private List<Video> mSongList;
    private String mSongListId;
    // Canción | Video elegido en esta sesión de Música; se olvida al salir (no va a ajustes)
    private boolean mMusicAudioOnly;

    // Página siguiente por pedir de mSongList (grupo con su nextPageKey); null = nada en curso
    private MediaGroup mSongNext;
    // La lista llegó a su fin o se dio por completa: no hay más que pedir
    private boolean mSongDone;
    // Cambia cada vez que mSongList se reemplaza o descarta: invalida las páginas en vuelo (no se compara la identidad
    // de la lista, que se completa en el sitio)
    private int mSongGen;
    private int mSongEmptyRun;

    private void stopSongPaging() {
        if (mSongPager != null) {
            mSongPager.dispose();
            mSongPager = null;
        }
    }

    /** Cambia la lista de la sesión (null = sin lista) y deja la paginación limpia. */
    private void setSongList(List<Video> list, String listId) {
        stopSongPaging();
        mSongGen++;
        mSongList = list;
        mSongListId = list == null ? null : listId;
        mSongNext = null;
        mSongDone = false;
        mSongEmptyRun = 0;
    }

    /**
     * Encadena página tras página agregando a mSongList los videoId que faltan. Sigue aunque una página no aporte nada
     * nuevo (puede venir toda filtrada o repetida) y para solo al terminar la lista, tras varias páginas vacías seguidas
     * o al llegar al tope. Un fallo o una página que no llega se reintenta una vez. Corre solo al llegar cada página y
     * no depende de que el reproductor esté a la vista: sigue con el mini reproductor.
     */
    private void loadMoreSongs(MediaGroup group, int page, int retry) {
        stopSongPaging();
        if (!mMusicSession || mSongList == null || group == null) {
            return;
        }
        if (group.getNextPageKey() == null) {
            mSongNext = null;
            mSongDone = true; // sin clave de página siguiente: la lista terminó
            return;
        }
        if (page >= SONG_MAX_PAGES) {
            mSongNext = null;
            mSongDone = true;
            return;
        }
        final int gen = mSongGen;
        final boolean[] got = {false};
        mSongNext = group;
        mSongPager = YouTubeServiceManager.instance().getContentService().continueGroupObserve(group)
                .subscribe(
                        next -> {
                            got[0] = true;
                            runOnUiThread(() -> onSongPage(gen, next, page));
                        },
                        error -> {
                            Log.e(TAG, "No se pudo cargar más de la lista: " + error.getMessage());
                            runOnUiThread(() -> onSongPageLost(gen, group, page, retry));
                        },
                        () -> {
                            if (!got[0]) {
                                runOnUiThread(() -> onSongPageLost(gen, group, page, retry));
                            }
                        }
                );
    }

    private void onSongPageLost(int gen, MediaGroup group, int page, int retry) {
        if (isFinishing() || isDestroyed() || gen != mSongGen || !mMusicSession) {
            return;
        }
        if (retry < 1) {
            loadMoreSongs(group, page, retry + 1);
        } else {
            // Se rinde por ahora: la siguiente lista de Watch Next de la misma playlist retoma la carga (adoptSongPaging)
            mSongNext = null;
        }
    }

    private void onSongPage(int gen, MediaGroup next, int page) {
        // La lista se reemplazó o se descartó mientras llegaba la página
        if (isFinishing() || isDestroyed() || !mMusicSession || gen != mSongGen || mSongList == null) {
            return;
        }
        final List<Video> list = mSongList;
        final String listId = mSongListId;
        HashSet<String> ids = new HashSet<>();
        for (Video v : list) {
            ids.add(v.videoId);
        }
        VideoGroup vg = VideoGroup.from(next);
        int added = 0;
        for (int i = 0; i < vg.getSize(); i++) {
            Video v = vg.get(i);
            if (v == null || v.videoId == null || (v.playlistId != null && !v.playlistId.equals(listId)) || !ids.add(v.videoId)) {
                continue;
            }
            if (v.playlistId == null) {
                v.playlistId = listId;
            }
            if (v.playlistIndex < 0) {
                v.playlistIndex = list.size();
            }
            list.add(v);
            added++;
        }
        mSongEmptyRun = added == 0 ? mSongEmptyRun + 1 : 0;
        if (added > 0 && mSong != null) {
            mSong.refreshSheet();
        }
        if (mSongEmptyRun >= SONG_MAX_EMPTY_PAGES) {
            mSongNext = null;
            mSongDone = true;
            return;
        }
        loadMoreSongs(next, page + 1, 0);
    }

    /**
     * Si la lista de la sesión no está cargándose ni terminada (ChannelUploads no pasó la clave de página, un fallo la
     * cortó...), retoma la carga desde la sección de la playlist que trae Watch Next: así el reproductor se las arregla
     * solo con el playlistId. Se llama al recibir sugerencias, no por cuadro.
     */
    private void adoptSongPaging(VideoGroup group) {
        if (mSongList == null || mSongDone || mSongPager != null || group == null || group.isEmpty()) {
            return;
        }
        MediaGroup media = group.getMediaGroup();
        Video first = group.get(0);
        if (media == null || media.getNextPageKey() == null || first == null || !mSongListId.equals(first.playlistId)) {
            return;
        }
        loadMoreSongs(media, 0, 0);
    }

    /**
     * Notificación descartada en pausa con el reproductor escondido: la música se da por cerrada y desaparece
     * también el mini reproductor. Si el reproductor está a la vista no se toca.
     */
    static void closeIfHidden() {
        if (sInstance != null && sInstance.mHidden) {
            sInstance.finishReally();
        }
    }

    /**
     * X o deslizar el mini reproductor: para la música de verdad. Termina el reproductor (sesión, player, notificación
     * y mini barra); sin instancia viva solo asegura que no quede barra ni servicio.
     */
    static void closeMusic(Context context) {
        if (sInstance != null) {
            sInstance.finishReally();
        } else {
            MiniPlayerView.publish(null);
            MobilePlaybackService.stop(context);
        }
    }

    /** El mini reproductor solo existe en sesión de Música y mientras haya player y sesión. */
    private void publishMiniPlayer() {
        boolean on = mMusicSession && mPlayer != null && mSession != null && !isFinishing();
        MiniPlayerView.publish(on ? mSession.getSession().getSessionToken() : null);
    }

    private void endMusicSession() {
        mMusicSession = false;
        MiniPlayerView.publish(null);
        mMusicAudioOnly = false;
        setSongList(null, null);
    }

    private int songIndex(Video video) {
        if (mSongList == null || video == null || video.videoId == null) {
            return -1;
        }
        for (int i = 0; i < mSongList.size(); i++) {
            if (video.videoId.equals(mSongList.get(i).videoId)) {
                return i;
            }
        }
        return -1;
    }

    /**
     * Une a mSongList lo que trae la sección de la playlist del adapter (llega por páginas de 15 y se recarga desde
     * la primera en cada cambio de tema): solo agrega al final los videoId que faltan, sin reordenar ni encoger.
     * Se llama al recibir sugerencias, no por cuadro.
     */
    private void mergeSongList(VideoGroup group) {
        String pl = mVideo == null ? null : mVideo.playlistId;
        if (!mMusicSession || pl == null || isRadioListId(pl) || (mSongList != null && !pl.equals(mSongListId))) {
            return;
        }
        List<Video> section = mAdapter.getPlaylistVideos();
        if (section == null || section.isEmpty()) {
            return;
        }
        if (mSongList == null) {
            setSongList(new ArrayList<>(), pl);
        }
        adoptSongPaging(group);
        if (section.size() <= mSongList.size()) {
            return;
        }
        HashSet<String> ids = new HashSet<>();
        for (Video v : mSongList) {
            ids.add(v.videoId);
        }
        boolean added = false;
        for (Video v : section) {
            if (v.videoId != null && ids.add(v.videoId)) {
                mSongList.add(v);
                added = true;
            }
        }
        if (added && mSong != null) {
            mSong.refreshSheet();
        }
    }

    /**
     * common decide el «siguiente» con su propio onPlayEnd (VideoLoaderController) y no hay punto de enganche ahí, así que
     * el ExoPlayerController recibe un proxy del presenter que atiende solo onPlayEnd; lo demás pasa tal cual.
     * Los eventos son por transición de estado, no por cuadro.
     */
    private PlayerEventListener interceptSongEnd(PlayerEventListener target) {
        return (PlayerEventListener) Proxy.newProxyInstance(PlayerEventListener.class.getClassLoader(),
                new Class<?>[]{PlayerEventListener.class}, (proxy, method, args) -> {
                    if ("onPlayEnd".equals(method.getName()) && onSongEnded()) {
                        return null; // ya abrimos el siguiente: common no debe saltar además
                    }
                    try {
                        return method.invoke(target, args);
                    } catch (InvocationTargetException e) {
                        throw e.getCause();
                    }
                });
    }

    /**
     * Fin de tema en sesión de Música con lista: sigue la siguiente de mSongList; tras la última, el relacionado que
     * trae el video (autoplay de watch-next). Devuelve false si debe decidir common (repetir una, aleatorio, cola
     * del usuario, sin lista, o sin relacionado).
     */
    private boolean onSongEnded() {
        if (!mMusicSession || mSongList == null || mVideo == null || mVideo.finishOnEnded) {
            return false;
        }
        int mode = PlayerData.instance(this).getPlaybackMode();
        if ((mode != PlayerConstants.PLAYBACK_MODE_LIST && mode != PlayerConstants.PLAYBACK_MODE_ALL) || Playlist.instance().getNext() != null) {
            return false;
        }
        int idx = songIndex(mVideo);
        if (idx < 0) {
            return false;
        }
        if (idx + 1 < mSongList.size()) {
            openSuggestion(mSongList.get(idx + 1));
            return true;
        }
        if (mVideo.nextMediaItem != null) {
            openSuggestion(Video.from(mVideo.nextMediaItem));
            return true;
        }
        return false;
    }

    private boolean mModeAvailable;
    private SongController mSong;
    private String mTitle;

    /** Solo horizontal, junto con los controles: en vertical el selector es el de la pantalla de música. */
    private void updateModeSwitchVisibility() {
        boolean show = mModeAvailable && isLandscape() && mPlayerView.isControllerVisible();
        int v = show ? View.VISIBLE : View.GONE;
        if (mModeSwitch.getVisibility() != v) {
            mModeSwitch.setVisibility(v);
        }
    }

    private boolean isAudioOnlyAvailable() {
        return mVideo != null && !mShorts.isActive() && (mMusicSession || mVideo.belongsToMusic());
    }

    /** Enciende o apaga solo audio sin recargar: se deshabilita el renderer de video del track selector. */
    private void setAudioOnly(boolean on) {
        if (mPlayer == null || (on && !isAudioOnlyAvailable())) {
            return;
        }

        DefaultTrackSelector selector = mTrackSelector;
        if (selector == null) {
            return;
        }

        for (int i = 0; i < mPlayer.getRendererCount(); i++) {
            if (mPlayer.getRendererType(i) == C.TRACK_TYPE_VIDEO) {
                selector.setParameters(selector.buildUponParameters().setRendererDisabled(i, on));
            }
        }

        mAudioOnly = on;
        if (mMusicSession) {
            mMusicAudioOnly = on; // el siguiente tema arranca en el mismo modo
        }
        updateAudioOnlyUi();
    }

    /**
     * Muestra la carátula y el estado del selector según mAudioOnly. Se llama solo en eventos, nunca por cuadro.
     * En vertical entra la pantalla Canción (SongController); en horizontal, la carátula sobre el video con los controles.
     */
    private void updateAudioOnlyUi() {
        boolean available = isAudioOnlyAvailable();
        boolean audio = mAudioOnly && available;
        // Sesión de Música en vertical: siempre la pantalla de música (carátula o video en el mismo hueco)
        boolean songScreen = available && !isLandscape();
        boolean landscapeCover = audio && !songScreen;
        mModeAvailable = available;
        SongController.paintModeSwitch(mModeMusic, mModeVideo, audio);
        updateModeSwitchVisibility();

        if (songScreen) {
            if (mSong == null) {
                mSong = new SongController(this, mSongHost);
            }
            mSong.show(mPlayer, audio);
        } else if (mSong != null) {
            mSong.hide();
        }

        if (landscapeCover) {
            if (mCover.getVisibility() != View.VISIBLE) {
                loadCover();
                mCover.setVisibility(View.VISIBLE);
            }
        } else if (mCover.getVisibility() == View.VISIBLE) {
            mCover.setVisibility(View.GONE);
            Glide.with(mCover).clear(mCover);
        }
    }

    /**
     * Mueve la PlayerView al hueco de la pantalla de música (o de vuelta a su caja). El player no se toca, así que
     * el audio no se corta; solo se recrea la superficie del video. En la pantalla de música los controles
     * de ExoPlayer van apagados: mandan los de SongController.
     */
    private void moveVideoTo(ViewGroup slot) {
        ViewGroup target = slot != null ? slot : mVideoBox;
        if (mPlayerView.getParent() != target) {
            ((ViewGroup) mPlayerView.getParent()).removeView(mPlayerView);
            target.addView(mPlayerView, 0, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
        mPlayerView.setUseController(slot == null);
    }

    private String coverFallbackUrl() {
        return mVideo == null ? null : mVideo.bgImageUrl != null ? mVideo.bgImageUrl : mVideo.getCardImageUrl();
    }

    /** maxres si existe; si no (404), la mejor miniatura que traiga el Video. */
    private String coverUrl() {
        return mVideo == null ? null : mVideo.videoId != null ? "https://i.ytimg.com/vi/" + mVideo.videoId + "/maxresdefault.jpg" : coverFallbackUrl();
    }

    private void loadCover() {
        Glide.with(mCover)
                .load(coverUrl())
                .error(Glide.with(mCover).load(coverFallbackUrl()))
                .diskCacheStrategy(DiskCacheStrategy.ALL)
                .fitCenter()
                .into(mCover);
    }

    private static boolean sameVideo(Video a, Video b) {
        return a != null && b != null && (a == b || (a.videoId != null && a.videoId.equals(b.videoId)));
    }

    /**
     * «Siguientes» del modo Canción. Con lista completa (mSongList): todas las canciones en orden, la actual marcada y,
     * justo después de ella, la cola del usuario. Sin lista (radio): la cola y lo que sigue a la actual en el Mix,
     * que es el orden en que las reproduce SmartTube.
     */
    private SongController.Sheet getNextSongs() {
        List<Video> result = new ArrayList<>();
        List<Video> queue = Playlist.instance().getAllAfterCurrent(); // null con la cola vacía

        if (mSongList != null && !mSongList.isEmpty()) {
            int cur = songIndex(mVideo);
            int queueCount = 0;
            for (int i = 0; i < mSongList.size(); i++) {
                result.add(mSongList.get(i));
                if (i == cur && queue != null) {
                    for (Video q : queue) {
                        result.add(q);
                        queueCount++;
                    }
                }
            }
            return new SongController.Sheet(result, cur, cur + 1, queueCount);
        }

        // El tema que suena va arriba y marcado; queueStart/queueCount quedan en 0 como antes
        int currentRow = -1;
        if (mVideo != null && mVideo.videoId != null) {
            result.add(mVideo);
            currentRow = 0;
        }
        if (queue != null) {
            for (Video q : queue) {
                if (!containsVideo(result, q)) {
                    result.add(q);
                }
            }
        }

        List<Video> mix = mAdapter.getPlaylistVideos();
        if (mix != null) {
            int current = -1;
            for (int i = 0; i < mix.size(); i++) {
                if (sameVideo(mix.get(i), mVideo)) {
                    current = i;
                    break;
                }
            }
            for (int i = current + 1; i < mix.size(); i++) {
                Video video = mix.get(i);
                if (!containsVideo(result, video)) {
                    result.add(video);
                }
            }
        }
        return new SongController.Sheet(result, currentRow, currentRow + 1, 0);
    }

    private static boolean containsVideo(List<Video> list, Video video) {
        for (Video item : list) {
            if (sameVideo(item, video)) {
                return true;
            }
        }
        return false;
    }

    /** Lo que necesita la pantalla Canción de la activity. Tocar un similar sigue el camino de los recomendados de la lista. */
    private final SongController.Host mSongHost = new SongController.Host() {
        @Override
        public void onBack() {
            onBackPressed();
        }

        @Override
        public void onModeSelected(boolean audio) {
            setAudioOnly(audio);
        }

        @Override
        public void moveVideoTo(ViewGroup slot) {
            PlaybackActivity.this.moveVideoTo(slot);
        }

        @Override
        public void onThumb(int buttonId) {
            mPlaybackPresenter.onButtonClicked(buttonId, mAdapter.getButtonState(buttonId));
        }

        @Override
        public void onPrevious() {
            mPlaybackPresenter.onPreviousClicked();
        }

        @Override
        public void onNext() {
            mPlaybackPresenter.onNextClicked();
        }

        @Override
        public void onVideoClicked(Video video) {
            openSuggestion(video);
        }

        @Override
        public void onVideoLongClicked(Video video) {
            mPlaybackPresenter.onSuggestionItemLongClicked(video);
        }

        @Override
        public SongController.Sheet getNextSongs() {
            return PlaybackActivity.this.getNextSongs();
        }

        @Override
        public int getButtonState(int buttonId) {
            return mAdapter.getButtonState(buttonId);
        }

        @Override
        public Video getVideo() {
            return mVideo;
        }

        @Override
        public String getTitle() {
            return mTitle;
        }

        @Override
        public String getCoverUrl() {
            return coverUrl();
        }

        @Override
        public String getCoverFallbackUrl() {
            return coverFallbackUrl();
        }
    };

    /**
     * Toque en CC: apaga los subtítulos o los prende según {@link #pickSubtitle}. No se usa
     * PlayerUIController.onSubtitleClicked porque la primera vez abre el diálogo de TV.
     */
    private void toggleSubtitles() {
        List<FormatItem> formats = getSubtitleFormats();
        if (mPlayer == null || formats == null || formats.size() <= 1) {
            Toast.makeText(this, R.string.player_no_subtitles, Toast.LENGTH_SHORT).show();
            return;
        }

        FormatItem current = getSubtitleFormat();
        boolean on = current != null && !current.isDefault();
        FormatItem target = null;

        if (on) {
            for (FormatItem item : formats) {
                if (item.isDefault()) {
                    target = item; // el ítem «sin subtítulos»
                    break;
                }
            }
        } else {
            target = pickSubtitle(formats);
        }

        if (target == null) {
            return;
        }

        setFormat(target);
        PlayerData.instance(this).setFormat(target);
        updateCcButton(!target.isDefault());
    }

    /**
     * Qué subtítulo prender: (a) el del idioma del teléfono (manual antes que autogenerado/traducido), (b) el del
     * historial de PlayerData, (c) el idioma original del video (la pista de audio «original»), (d) el primero manual.
     * Los idiomas se comparan por código base (es, es-419, es-US son es).
     */
    private FormatItem pickSubtitle(List<FormatItem> formats) {
        FormatItem deviceAuto = null;
        for (FormatItem item : formats) {
            if (item.isDefault() || !PlayerSettingsSheet.isDeviceLanguage(item)) {
                continue;
            }
            if (!PlayerSettingsSheet.isAutoSubtitle(item)) {
                return item;
            }
            if (deviceAuto == null) {
                deviceAuto = item;
            }
        }
        if (deviceAuto != null) {
            return deviceAuto;
        }

        for (FormatItem last : PlayerData.instance(this).getLastSubtitleFormats()) {
            if (!last.isDefault() && formats.contains(last)) {
                return formats.get(formats.indexOf(last));
            }
        }

        String original = originalLanguage();
        FormatItem firstManual = null;
        FormatItem first = null;
        FormatItem originalAuto = null;
        for (FormatItem item : formats) {
            if (item.isDefault()) {
                continue;
            }
            boolean auto = PlayerSettingsSheet.isAutoSubtitle(item);
            if (original != null && original.equals(PlayerSettingsSheet.baseLanguage(item.getLanguage()))) {
                if (!auto) {
                    return item;
                }
                if (originalAuto == null) {
                    originalAuto = item;
                }
            }
            if (first == null) {
                first = item;
            }
            if (firstManual == null && !auto) {
                firstManual = item;
            }
        }
        if (originalAuto != null) {
            return originalAuto;
        }
        return firstManual != null ? firstManual : first;
    }

    /** Idioma base de la pista de audio original del video (si no hay marcada, la que suena); null si no se sabe. */
    private String originalLanguage() {
        List<FormatItem> audio = getAudioFormats();
        if (audio != null) {
            for (FormatItem item : audio) {
                String lang = item.getLanguage();
                if (lang != null && lang.contains("(original)")) {
                    return PlayerSettingsSheet.baseLanguage(lang);
                }
            }
        }
        FormatItem current = getAudioFormat();
        return current != null ? PlayerSettingsSheet.baseLanguage(current.getLanguage()) : null;
    }

    /** Relee el subtítulo activo (tras cambiarlo desde la tuerca). */
    private void refreshCcButton() {
        FormatItem current = getSubtitleFormat();
        updateCcButton(current != null && !current.isDefault());
    }

    private void updateCcButton(boolean on) {
        if (mCcButton == null) {
            return;
        }
        mCcButton.setAlpha(on ? 1f : 0.55f);
        mCcButton.setBackgroundResource(on ? R.drawable.bg_toggle_active : 0);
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
        // Con la hoja de Siguientes abierta, atrás solo la cierra
        if (mSong != null && mSong.handleBack()) {
            return;
        }

        // Atrás en horizontal vuelve a vertical en vez de cerrar el reproductor
        if (isLandscape()) {
            exitFullscreen();
            return;
        }

        minimize();
    }

    /**
     * Atrás o arrastre hacia abajo. Música: el reproductor baja y se encoge hacia la mini barra y la música sigue.
     * Resto: baja y se cierra como siempre.
     */
    private void minimize() {
        if (mLeaving) {
            return;
        }
        if (mMusicSession && mPlayer != null) {
            animateOut(this::hideToMiniBar);
        } else {
            animateOut(() -> {
                super.onBackPressed();
                overridePendingTransition(0, 0); // ya bajó con nuestra animación
            });
        }
    }

    /**
     * Esconde el reproductor sin cerrarlo: se saca de la pila de ViewManager (para que el atrás de la pantalla de
     * debajo no lo vuelva a abrir) y se trae al frente la pantalla de la que se vino. Mismo task, así que no hay
     * transición lateral; el player queda detenido debajo (onStop lo mantiene vivo porque suena).
     */
    private void hideToMiniBar() {
        mHidden = true;
        Class<? extends Activity> below = activityBelow();
        getViewManager().removeTop(this);
        startActivity(new Intent(this, below).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT));
        overridePendingTransition(0, 0);
        // Pase lo que pase con la animación o el cambio de pantalla, de aquí en adelante este reproductor no se dibuja;
        // onStart (resetContent) lo vuelve a mostrar cuando se abra desde el mini reproductor
        mContent.setVisibility(View.INVISIBLE);
    }

    /**
     * Pantalla que está justo debajo del reproductor en la pila de ViewManager (a la que se vuelve al minimizar).
     * Sin dato fiable, MainActivity.
     */
    private Class<? extends Activity> activityBelow() {
        ViewManager vm = getViewManager();
        Class<?> topView = vm.getTopView();
        Class<? extends Activity> top = topView != null ? vm.getActivity(topView) : null;
        if (top == PlaybackActivity.class) {
            // Este reproductor aún está arriba de la pila: se saca un momento para ver quién queda debajo
            vm.removeTop(this);
            topView = vm.getTopView();
            top = topView != null ? vm.getActivity(topView) : null;
            vm.addTop(this);
        }
        return top == null || top == PlaybackActivity.class ? MainActivity.class : top;
    }

    private void resetContent() {
        mContent.animate().cancel();
        mContent.setTranslationY(0f);
        mContent.setVisibility(View.VISIBLE);
        clearClip();
        mLeaving = false;
    }

    /**
     * Recorta el dibujo en el borde superior de la barra inferior de la pantalla de atrás (medido, no estimado): lo que baja
     * se va por debajo de la barra y la barra, que se ve por la ventana translúcida, queda siempre por encima. El recorte va
     * en el contenedor padre porque el de la vista hija se trasladaría con ella. Solo se recorta si la pantalla de debajo
     * es MainActivity: la barra es suya y, con otra pantalla encima (lista, Búsqueda), mediría una posición fantasma.
     */
    private void applyClip() {
        int limit = activityBelow() == MainActivity.class ? BrowseFragment.bottomBarTopOnScreen() : -1;
        ViewGroup parent = (ViewGroup) mContent.getParent();
        if (limit < 0) {
            parent.setClipBounds(null);
            return;
        }
        int[] loc = new int[2];
        parent.getLocationOnScreen(loc);
        parent.setClipBounds(new android.graphics.Rect(0, 0, parent.getWidth(), Math.max(0, limit - loc[1])));
    }

    private void clearClip() {
        ((ViewGroup) mContent.getParent()).setClipBounds(null);
    }

    /** Entrada: antes del primer cuadro la vista se pone abajo del todo y sube desde detrás de la barra inferior. */
    private void slideIn() {
        mEnterPending = false;
        mContent.getViewTreeObserver().addOnPreDrawListener(new android.view.ViewTreeObserver.OnPreDrawListener() {
            @Override
            public boolean onPreDraw() {
                mContent.getViewTreeObserver().removeOnPreDrawListener(this);
                int h = mContent.getHeight();
                if (h > 0) {
                    applyClip();
                    mContent.setTranslationY(h);
                    mContent.animate().translationY(0f).setDuration(260)
                            .setInterpolator(AnimationUtils.loadInterpolator(PlaybackActivity.this, android.R.interpolator.decelerate_cubic))
                            .withEndAction(PlaybackActivity.this::clearClip);
                }
                return true;
            }
        });
    }

    /**
     * Baja la vista raíz desde donde esté hasta salir por abajo, rápido y acelerando (150 ms). Siempre a todo el ancho:
     * no se encoge. Después ejecuta end.
     */
    private void animateOut(Runnable end) {
        mLeaving = true;
        applyClip();
        mContent.animate().translationY(mContent.getHeight()).setDuration(150)
                .setInterpolator(AnimationUtils.loadInterpolator(this, android.R.interpolator.accelerate_cubic))
                .withEndAction(end);
    }

    /** Arrastre hacia abajo: solo en vertical, empezando sobre el video (o la carátula) y fuera de la barra de progreso. */
    private boolean canStartDrag(float rawX, float rawY) {
        if (mLeaving || isLandscape() || (mShorts != null && mShorts.isActive())) {
            return false;
        }
        int[] loc = new int[2];
        if (mSong != null && mSong.isShown()) {
            int bottom = mSong.dragZoneBottom();
            return bottom > 0 && rawY < bottom;
        }
        mVideoBox.getLocationOnScreen(loc);
        if (rawY < 0 || rawY > loc[1] + mVideoBox.getHeight()) {
            return false;
        }
        // La barra de progreso es de ExoPlayer: no se le quitan los toques (con un margen para el dedo)
        View bar = mPlayerView.findViewById(com.google.android.exoplayer2.ui.R.id.exo_progress);
        if (bar != null && bar.getVisibility() == View.VISIBLE) {
            bar.getLocationOnScreen(loc);
            int pad = (int) (16 * getResources().getDisplayMetrics().density);
            if (rawY >= loc[1] - pad && rawY <= loc[1] + bar.getHeight() + pad) {
                return false;
            }
        }
        return true;
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        if (handleMinimizeDrag(ev)) {
            return true;
        }
        return super.dispatchTouchEvent(ev);
    }

    /**
     * Detecta el arrastre hacia abajo sin quitarles los toques a los hijos hasta que es claramente vertical y hacia abajo;
     * entonces cancela el toque de los hijos y la vista raíz sigue al dedo. Devuelve true si consume el evento.
     */
    private boolean handleMinimizeDrag(MotionEvent ev) {
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                mDragging = false;
                mDragArmed = canStartDrag(ev.getRawX(), ev.getRawY());
                if (mDragArmed) {
                    mDownX = ev.getRawX();
                    mDownY = ev.getRawY();
                    if (mVelocity == null) {
                        mVelocity = VelocityTracker.obtain();
                    } else {
                        mVelocity.clear();
                    }
                    mVelocity.addMovement(ev);
                }
                return false;
            case MotionEvent.ACTION_MOVE:
                if (mDragging) {
                    mVelocity.addMovement(ev);
                    dragTo(ev.getRawY() - mDownY);
                    return true;
                }
                if (!mDragArmed) {
                    return false;
                }
                mVelocity.addMovement(ev);
                float dx = ev.getRawX() - mDownX;
                float dy = ev.getRawY() - mDownY;
                if (dy > mSlop && dy > Math.abs(dx)) {
                    mDragging = true;
                    applyClip();
                    MotionEvent cancel = MotionEvent.obtain(ev);
                    cancel.setAction(MotionEvent.ACTION_CANCEL);
                    super.dispatchTouchEvent(cancel);
                    cancel.recycle();
                    return true;
                }
                if (Math.abs(dx) > mSlop || dy < -mSlop) {
                    mDragArmed = false; // gesto horizontal o hacia arriba: no es para minimizar
                }
                return false;
            case MotionEvent.ACTION_POINTER_DOWN:
                if (!mDragging) {
                    mDragArmed = false;
                }
                return mDragging;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                boolean was = mDragging;
                if (was) {
                    mVelocity.addMovement(ev);
                    endDrag(ev.getActionMasked() == MotionEvent.ACTION_UP);
                }
                mDragging = false;
                mDragArmed = false;
                return was;
            default:
                return mDragging;
        }
    }

    /** La vista sigue al dedo solo en vertical y hacia abajo. */
    private void dragTo(float dy) {
        mContent.setTranslationY(Math.max(0f, dy));
    }

    /** Al soltar: pasó 1/3 de la altura o iba rápido = minimizar; si no, vuelve arriba. */
    private void endDrag(boolean up) {
        float density = getResources().getDisplayMetrics().density;
        mVelocity.computeCurrentVelocity(1000);
        boolean far = mContent.getTranslationY() > mContent.getHeight() / 3f;
        boolean fast = mVelocity.getYVelocity() > 700 * density;
        if (up && (far || fast)) {
            minimize();
        } else {
            mContent.animate().translationY(0f).setDuration(180)
                    .setInterpolator(new DecelerateInterpolator()).withEndAction(this::clearClip).start();
        }
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);

        // Girar no recrea la Activity (configChanges): hay que mostrar u ocultar las barras a mano
        boolean landscape = newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE;
        applyLayoutForOrientation(landscape);
        updateChatSheet();
        updateAudioOnlyUi(); // cambia entre la pantalla Canción (vertical) y la carátula (horizontal)

        if (landscape) {
            applyBarsForOrientation();
            ViewCompat.requestApplyInsets(findViewById(android.R.id.content));
        } else {
            applyBarsForOrientation(); // solo restablece el modo de recorte
            restoreSystemBars(this);
            // El padding de horizontal no siempre se recibe de vuelta por insets: se quita a mano
            mPlayerView.findViewById(R.id.playback_controls_root).setPadding(0, 0, 0, 0);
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
        mTrackSelector = trackSelector;
        mExoPlayerController.setTrackSelector(trackSelector);

        DefaultRenderersFactory renderersFactory = new CustomOverridesRenderersFactory(this);
        mPlayer = mPlayerInitializer.createPlayer(this, renderersFactory, trackSelector);
        mExoPlayerController.setPlayer(mPlayer);
        mPlayerView.setPlayer(mPlayer);
        createSession();
        if (mMusicSession && mMusicAudioOnly) {
            setAudioOnly(true); // player nuevo (restartEngine): recupera el modo Canción de la sesión
        }
        updateAudioOnlyUi(); // la barra de la pantalla de música necesita el player nuevo

        mPlaybackPresenter.setView(this); // por si otra vista (embed) la reemplazó
        mPlaybackPresenter.onEngineInitialized(); // aquí arranca la carga del video
    }

    /**
     * MediaSession + aviso al servicio en primer plano. El servicio se arranca la primera vez que el player reproduce
     * (la pantalla está visible: Android 14 no deja arrancarlo desde segundo plano) y se reflejan sus cambios por eventos.
     */
    private void createSession() {
        mSession = PlaybackSession.create(this, mPlayer, this, mPlaybackPresenter);
        if (mSession == null) {
            return;
        }
        MobilePlaybackService.setSession(mSession.getSession());
        publishMiniPlayer();
        mPlayer.addListener(new Player.EventListener() {
            @Override
            public void onPlayerStateChanged(boolean playWhenReady, int playbackState) {
                if (playWhenReady && (playbackState == Player.STATE_READY || playbackState == Player.STATE_BUFFERING)
                        && !MobilePlaybackService.isRunning()) {
                    MobilePlaybackService.start(PlaybackActivity.this);
                }
            }
        });
    }

    private void releasePlayer() {
        if (mPlayer == null) {
            return;
        }

        Log.d(TAG, "Liberando el player...");
        mPlaybackPresenter.onEngineReleased();
        // El track selector se descarta con el player: el estado de solo audio no sobrevive
        mAudioOnly = false;
        updateAudioOnlyUi();
        if (mSong != null) {
            mSong.detachPlayer();
        }
        mPlayerView.setPlayer(null);
        if (mSession != null) {
            MobilePlaybackService.setSession(null);
            MiniPlayerView.publish(null);
            mSession.release();
            mSession = null;
        }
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
        if (group != null && group.getAction() != VideoGroup.ACTION_SYNC) {
            mergeSongList(group);
        }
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
        if (buttonId == R.id.lb_control_closed_captioning) {
            updateCcButton(buttonState == PlayerUI.BUTTON_ON);
        }
        mAdapter.setButtonState(buttonId, buttonState);
        mShorts.onStateChanged(null);
        if (mSong != null) {
            mSong.updateThumbs();
        }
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
        mTitle = title;
        mAdapter.setTitle(title);
        if (mSong != null) {
            mSong.updateInfo();
        }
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
        // Solo audio no es persistente: otro video (A continuación, siguiente) vuelve a video.
        // setVideo puede llegar varias veces con el mismo video, por eso se compara el id.
        boolean sameVideo = mVideo != null && item != null && mVideo.videoId != null && mVideo.videoId.equals(item.videoId);
        MediaGroup pagingGroup = null;
        mVideo = item;
        if (sOriginFresh) {
            // Apertura nueva desde Browse (también si la activity ya estaba viva): decide la sesión de nuevo
            mMusicSession = sOpenedFromMusic;
            sOriginFresh = false;
            // La lista anterior no vale; si viene de una lista de Música, ChannelUploadsActivity dejó la completa
            setSongList(mMusicSession ? sPendingSongList : null, sPendingSongListId);
            pagingGroup = mMusicSession ? sPendingSongGroup : null;
            // La sesión de Música arranca en Canción (solo audio); pasa a Video solo si el usuario lo toca,
            // y esa elección se mantiene hasta salir de la sesión
            mMusicAudioOnly = mMusicSession;
            publishMiniPlayer();
        }
        sPendingSongList = null;
        sPendingSongListId = null;
        sPendingSongGroup = null;
        // Otra lista, o fuera de la playlist: la lista deja de valer (salvo que el tema esté en ella)
        if (mSongList != null && item != null && !(mSongListId != null && mSongListId.equals(item.playlistId)) && songIndex(item) < 0) {
            setSongList(null, null);
            pagingGroup = null;
        }
        // El tema que suena debe estar en la lista (si se tocó antes de que llegara su página, se coloca en su
        // posición): así «Siguientes» siempre lo marca
        if (mSongList != null && item != null && item.videoId != null && songIndex(item) < 0) {
            int at = item.playlistIndex >= 0 && item.playlistIndex <= mSongList.size() ? item.playlistIndex : mSongList.size();
            mSongList.add(at, item);
        }
        if (pagingGroup != null && mSongList != null) {
            loadMoreSongs(pagingGroup, 0, 0);
        }
        if (mSong != null) {
            mSong.refreshSheet(); // la marca sigue al tema que suena
        }
        // Solo audio solo persiste dentro de la sesión de Música; fuera, otro video vuelve a video
        if (mAudioOnly && !sameVideo && !mMusicSession) {
            setAudioOnly(false);
        }
        mAdapter.setVideo(item);
        mShorts.onVideo(item);
        if (mMusicSession && mMusicAudioOnly && !mAudioOnly) {
            setAudioOnly(true);
        }
        updateChatSheet(); // si entró o salió del modo Shorts
        updateAudioOnlyUi();

        if (mExoPlayerController != null) {
            mExoPlayerController.setVideo(mVideo);
        }
        if (mSession != null) {
            mSession.invalidateMetadata();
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
