package com.liskovsoft.smartyoutubetv2.mobile;

import android.graphics.Typeface;
import android.graphics.Outline;
import android.view.ViewOutlineProvider;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.widget.Toast;
import android.text.TextUtils;
import android.util.Log;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.core.view.GravityCompat;
import androidx.drawerlayout.widget.DrawerLayout;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.liskovsoft.googlecommon.common.helpers.ServiceHelper;

import com.liskovsoft.smartyoutubetv2.common.app.models.data.BrowseSection;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.SettingsGroup;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.VideoGroup;
import com.liskovsoft.smartyoutubetv2.common.app.models.errors.ErrorFragmentData;
import com.liskovsoft.smartyoutubetv2.common.app.models.errors.PasswordError;
import com.liskovsoft.mediaserviceinterfaces.data.MediaGroup;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.BrowsePresenter;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.ChannelUploadsPresenter;
import com.liskovsoft.smartyoutubetv2.common.app.views.ChannelUploadsView;
import com.liskovsoft.smartyoutubetv2.common.app.views.SearchView;
import com.liskovsoft.smartyoutubetv2.common.app.views.ViewManager;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.SearchPresenter;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.YTSignInPresenter;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.settings.AccountSettingsPresenter;
import com.liskovsoft.smartyoutubetv2.common.app.views.BrowseView;
import com.liskovsoft.mediaserviceinterfaces.oauth.Account;
import com.liskovsoft.smartyoutubetv2.common.misc.MediaServiceManager;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Implementación móvil de BrowseView. Equivale a BrowseFragment (TV).<br/>
 * Barra de secciones arriba + lista vertical de videos (solo texto por ahora, sin miniaturas).<br/>
 * Primera versión: todos los grupos de una sección se muestran en una sola lista.
 */
public class BrowseFragment extends Fragment implements BrowseView {
    private static final String TAG = BrowseFragment.class.getSimpleName();
    private BrowsePresenter mBrowsePresenter;
    private final List<BrowseSection> mSections = new ArrayList<>();
    private final List<Video> mVideos = new ArrayList<>();
    // Sección Música: filas (un VideoGroup con título = una fila) con carrusel horizontal
    private final List<MusicRow> mMusicRows = new ArrayList<>();
    private final RecyclerView.RecycledViewPool mCardPool = new RecyclerView.RecycledViewPool();
    private MusicRowAdapter mMusicAdapter;

    private static class MusicRow {
        final int groupId; // las continuaciones reusan el mismo VideoGroup, así que el id empareja
        final String title;
        final List<Video> videos = new ArrayList<>();

        MusicRow(int groupId, String title) {
            this.groupId = groupId;
            this.title = title;
        }
    }

    // Fila «Tus listas» (listas propias del usuario): va siempre en la segunda posición de Música.
    // Se guarda aparte porque las filas de Música se vacían con cada carga de la sección.
    private MusicRow mUserListsRow;
    // Qué hizo el último addVideos en Música: índice de la fila nueva o de la que ganó tarjetas (-1 si ninguno).
    // Campos y no un objeto de resultado, para no asignar nada en cada continuación.
    private int mAddedRowIndex = -1;
    private int mGrewRowIndex = -1;
    private static final Object PAYLOAD_MORE_CARDS = new Object();
    private MusicRow mUserListsAll; // todas las listas cargadas; mUserListsRow es la vista filtrada
    private int mUserListsToken; // descarta respuestas de cargas viejas o de otra sección

    private boolean isMusic() {
        return mSelectedSectionId == MediaGroup.TYPE_MUSIC;
    }
    private int mSelectedSectionId = -1;
    // Última sección avisada al presenter con onSectionFocused. En el arranque el presenter llama a
    // selectSection() dos veces seguidas con la misma sección (refreshSections() y onViewInitialized()),
    // y cada aviso dispara una carga completa: sin este control la sección se cargaba dos veces.
    private int mLastFocusedSectionId = -1;
    private Video mLastScrollEndVideo;
    private boolean mIsFragmentCreated;
    private boolean mIsProgressShowing;
    private DrawerLayout mDrawer;
    private LinearLayout mBottomBar;
    // El reproductor (otra actividad, ventana translúcida) recorta su dibujo en el borde superior de esta barra
    private static java.lang.ref.WeakReference<View> sBottomBarRef;

    /** Borde superior de la barra inferior en coordenadas de pantalla, o -1 si no hay barra visible. Se mide al pedirlo. */
    static int bottomBarTopOnScreen() {
        View bar = sBottomBarRef != null ? sBottomBarRef.get() : null;
        if (bar == null || !bar.isAttachedToWindow() || bar.getVisibility() != View.VISIBLE || bar.getHeight() == 0) {
            return -1;
        }
        int[] loc = new int[2];
        bar.getLocationOnScreen(loc);
        return loc[1];
    }
    private RecyclerView mDrawerList;
    private OnBackPressedCallback mBackCallback;
    // Lista de playlist/canal (ChannelUploadsFragment, hija en uploads_frame): tapa el contenido pero no las barras de abajo
    private static final String TAG_UPLOADS = "uploads";
    private View mUploadsFrame;
    private OnBackPressedCallback mUploadsBack;
    private boolean mUploadsShown;
    // Buscador (SearchFragment, hijo en search_frame): va debajo de la lista de uploads y encima del contenido
    private static final String TAG_SEARCH = "search";
    private View mSearchFrame;
    private OnBackPressedCallback mSearchBack;
    private boolean mSearchShown;
    // Pantalla de actualización (UpdateFragment, hija en update_frame): tapa el contenido, no las barras de abajo
    private static final String TAG_UPDATE = "update";
    private View mUpdateFrame;
    private OnBackPressedCallback mUpdateBack;
    private boolean mUpdateShown;
    // Pestaña «Tú» (cuarta de la barra inferior): no es una sección, abre el diálogo de cuenta
    private View mAccountTab;
    private ImageView mAccountButton; // avatar dentro de la pestaña
    // Cuenta conectada (null = sin sesión). Alimenta el botón de la barra y la cabecera del menú lateral.
    private Account mAccount;
    private String mAccountKey = "";
    private final MediaServiceManager.AccountChangeListener mAccountListener = account -> {
        View v = mAccountButton;
        if (v != null) {
            v.post(this::refreshAccount); // el aviso puede llegar desde otro hilo
        }
    };
    // Ids de las secciones de la barra inferior, en su orden. El resto va al menú lateral.
    private static final int[] BOTTOM_BAR_IDS = {
            MediaGroup.TYPE_HOME, MediaGroup.TYPE_SHORTS, MediaGroup.TYPE_MUSIC};
    private static final int NAV_TEXT = 0xFFFFFFFF;
    // Seleccionado: rojo de la marca (R.color.nav_selected); no seleccionado: gris
    private static final int NAV_TEXT_DIM = 0xFFAAAAAA;
    private final List<BrowseSection> mBarSections = new ArrayList<>();
    private final List<BrowseSection> mDrawerSections = new ArrayList<>();
    private boolean mNavRebuildPosted;
    private RecyclerView mVideoList;
    // Tirar hacia abajo para recargar la sección. mRefreshing: se espera contenido nuevo; se apaga al llegar, al fallar o a los 15 s
    private androidx.swiperefreshlayout.widget.SwipeRefreshLayout mSwipe;
    private boolean mRefreshing;
    private final Runnable mStopRefresh = () -> setRefreshing(false);
    private View mTopSettings;
    /** Ajustes pide abrir la pantalla de actualización al volver (tras «Buscar actualizaciones»). */
    static boolean sShowUpdateOnResume;
    private ProgressBar mProgress;
    private View mErrorView;
    // El recuadro de contraseña se abre solo una vez por cada vez que aparece la sección de bloqueo
    private boolean mPasswordPromptShown;
    private boolean mPasswordErrorShown;
    private View mYouView; // pantalla vacía de «Tú» sin sesión
    private View mYouAccountView; // pantalla de «Tú» con sesión
    private View mTopBar; // barra superior; «Tú» con sesión trae la suya
    private ImageView mYouAvatar;
    private TextView mYouViewChannel;
    private YouSection mYouLiked;
    private YouSection mYouLater;
    private String mYouListsKey; // cuenta cuyas listas ya se cargaron: se piden una vez por cuenta
    private TextView mYouName;
    private TextView mYouHandle;
    private boolean mYouSelected;
    private TextView mErrorMessage;
    private Button mErrorAction;
    private DrawerAdapter mDrawerAdapter;
    private VideoAdapter mVideoAdapter;

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(null); // igual que TV

        Log.d(TAG, "onCreate context=" + (getContext() != null));

        if (getContext() == null) {
            return;
        }

        mIsFragmentCreated = true;
        mBrowsePresenter = BrowsePresenter.instance(getContext());
        mBrowsePresenter.setView(this);
    }

    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        View root = inflater.inflate(R.layout.fragment_browse, container, false);

        mDrawer = root.findViewById(R.id.drawer);
        mBottomBar = root.findViewById(R.id.bottom_bar);
        sBottomBarRef = new java.lang.ref.WeakReference<>(mBottomBar);
        mDrawerList = root.findViewById(R.id.drawer_list);
        mVideoList = root.findViewById(R.id.video_list);
        mSwipe = root.findViewById(R.id.swipe_refresh);
        mSwipe.setColorSchemeResources(R.color.mobile_accent);
        mSwipe.setProgressBackgroundColorSchemeResource(R.color.mobile_background);
        mSwipe.setOnRefreshListener(() -> {
            if (mBrowsePresenter == null) {
                mSwipe.setRefreshing(false);
                return;
            }
            mRefreshing = true;
            mProgress.setVisibility(View.GONE); // basta con el indicador del gesto
            mSwipe.postDelayed(mStopRefresh, 15000); // tope por si no llega nada
            mBrowsePresenter.refresh(false);
        });
        mTopSettings = root.findViewById(R.id.top_settings);
        mTopSettings.setOnClickListener(v -> openSettings());
        root.findViewById(R.id.you_settings).setOnClickListener(v -> openSettings());
        mProgress = root.findViewById(R.id.progress);
        mErrorView = root.findViewById(R.id.error_view);
        mYouView = root.findViewById(R.id.you_view);
        mYouAccountView = root.findViewById(R.id.you_account_view);
        mTopBar = root.findViewById(R.id.top_bar);
        mUploadsFrame = root.findViewById(R.id.uploads_frame);
        mSearchFrame = root.findViewById(R.id.search_frame);
        mUpdateFrame = root.findViewById(R.id.update_frame);
        // Al recrearse la Activity el sistema restaura la lista hija, pero sin datos ni presenter: se descarta
        if (savedInstanceState != null) {
            Fragment staleSearch = getChildFragmentManager().findFragmentByTag(TAG_SEARCH);
            if (staleSearch != null) {
                getChildFragmentManager().beginTransaction().remove(staleSearch).commitAllowingStateLoss();
            }
            mSearchFrame.setVisibility(View.GONE);
            Fragment stale = getChildFragmentManager().findFragmentByTag(TAG_UPLOADS);
            if (stale != null) {
                getChildFragmentManager().beginTransaction().remove(stale).commitAllowingStateLoss();
            }
            mUploadsFrame.setVisibility(View.GONE);
            Fragment staleUpdate = getChildFragmentManager().findFragmentByTag(TAG_UPDATE);
            if (staleUpdate != null) {
                getChildFragmentManager().beginTransaction().remove(staleUpdate).commitAllowingStateLoss();
            }
            mUpdateFrame.setVisibility(View.GONE);
        }
        mYouAvatar = root.findViewById(R.id.you_avatar);
        mYouName = root.findViewById(R.id.you_name);
        mYouHandle = root.findViewById(R.id.you_handle);
        mYouViewChannel = root.findViewById(R.id.you_view_channel);
        mYouViewChannel.setOnClickListener(v -> openOwnChannel());
        root.findViewById(R.id.you_accounts_pill).setOnClickListener(v -> openAccountDialog());
        root.findViewById(R.id.you_search).setOnClickListener(v -> {
            SearchFragment.sFromMusic = false;
            SearchPresenter.instance(requireActivity()).startSearch(null);
        });
        mYouLiked = new YouSection(root, R.id.you_liked, "LL", R.string.mobile_you_liked);
        mYouLater = new YouSection(root, R.id.you_later, "WL", R.string.mobile_you_watch_later);
        // Abre el recuadro «Cuentas»; desde ahí se añade la cuenta
        root.findViewById(R.id.you_signin).setOnClickListener(v -> openAccountDialog());
        mErrorMessage = root.findViewById(R.id.error_message);
        mErrorAction = root.findViewById(R.id.error_action);

        mDrawerAdapter = new DrawerAdapter();
        mDrawerList.setLayoutManager(new LinearLayoutManager(requireContext()));
        mDrawerList.setAdapter(mDrawerAdapter);

        root.findViewById(R.id.menu_button).setOnClickListener(v -> mDrawer.openDrawer(GravityCompat.START));
        // Buscador: abre SearchFragment (capa) con el campo vacío (sin texto no lanza ninguna búsqueda)
        root.findViewById(R.id.search_button).setOnClickListener(v -> {
            SearchFragment.sFromMusic = isMusic();
            SearchPresenter.instance(requireActivity()).startSearch(null);
        });
        // Cuenta: el diálogo de ajustes de cuenta de :common (elegir cuenta, iniciar y cerrar sesión)
        mAccountTab = createAccountTab();
        refreshAccount();
        MediaServiceManager.instance().addAccountListener(mAccountListener);

        // Atrás en la pantalla principal, como la app de YouTube: fuera de Inicio vuelve a Inicio; en Inicio
        // pide confirmar con un segundo atrás. Se registra antes que el del menú para que este tenga prioridad
        // (el último callback activo registrado es el que atiende).
        requireActivity().getOnBackPressedDispatcher().addCallback(getViewLifecycleOwner(), new OnBackPressedCallback(true) {
            private long mLastBackTime;
            private Toast mExitToast;

            @Override
            public void handleOnBackPressed() {
                if ((mYouSelected || mSelectedSectionId != MediaGroup.TYPE_HOME) && indexOfSection(MediaGroup.TYPE_HOME) != -1) {
                    onSectionTapped(MediaGroup.TYPE_HOME);
                    return;
                }

                long now = SystemClock.elapsedRealtime();

                if (now - mLastBackTime < 2000) {
                    if (mExitToast != null) {
                        mExitToast.cancel();
                    }
                    // Segundo atrás: se cede al comportamiento por defecto (salir)
                    setEnabled(false);
                    requireActivity().getOnBackPressedDispatcher().onBackPressed();
                    setEnabled(true);
                } else {
                    mLastBackTime = now;
                    mExitToast = Toast.makeText(requireContext().getApplicationContext(),
                            R.string.press_back_again_to_exit, Toast.LENGTH_SHORT);
                    mExitToast.show();
                }
            }
        });
        // Atrás con el buscador abierto: primero oculta sus sugerencias y luego lo cierra. Se registra antes que el de la
        // lista para que una lista abierta desde el buscador atienda primero y al cerrarla se vuelva a él
        mSearchBack = new OnBackPressedCallback(false) {
            @Override
            public void handleOnBackPressed() {
                Fragment search = getChildFragmentManager().findFragmentByTag(TAG_SEARCH);
                if (search instanceof SearchFragment && ((SearchFragment) search).handleBack()) {
                    return;
                }
                closeSearch();
            }
        };
        requireActivity().getOnBackPressedDispatcher().addCallback(getViewLifecycleOwner(), mSearchBack);
        // Atrás con la pantalla de actualización abierta la cierra
        mUpdateBack = new OnBackPressedCallback(false) {
            @Override
            public void handleOnBackPressed() {
                closeUpdate();
            }
        };
        requireActivity().getOnBackPressedDispatcher().addCallback(getViewLifecycleOwner(), mUpdateBack);
        // Atrás con la lista abierta la cierra. Va antes que el del reproductor (se registra cuando se agrega la capa),
        // así con el reproductor visible atiende este primero y solo lo baja
        mUploadsBack = new OnBackPressedCallback(false) {
            @Override
            public void handleOnBackPressed() {
                closeUploads(true);
            }
        };
        requireActivity().getOnBackPressedDispatcher().addCallback(getViewLifecycleOwner(), mUploadsBack);
        // Atrás con el menú abierto solo lo cierra; el callback está activo únicamente mientras está abierto
        mBackCallback = new OnBackPressedCallback(false) {
            @Override
            public void handleOnBackPressed() {
                mDrawer.closeDrawer(GravityCompat.START);
            }
        };
        requireActivity().getOnBackPressedDispatcher().addCallback(getViewLifecycleOwner(), mBackCallback);
        mDrawer.addDrawerListener(new DrawerLayout.SimpleDrawerListener() {
            @Override
            public void onDrawerOpened(@NonNull View drawerView) {
                mBackCallback.setEnabled(true);
            }

            @Override
            public void onDrawerClosed(@NonNull View drawerView) {
                mBackCallback.setEnabled(false);
            }
        });

        mVideoAdapter = new VideoAdapter();
        mMusicAdapter = new MusicRowAdapter();
        mCardPool.setMaxRecycledViews(0, 12);
        final LinearLayoutManager videoLayoutManager = new LinearLayoutManager(requireContext());
        mVideoList.setLayoutManager(videoLayoutManager);
        mVideoList.setAdapter(mVideoAdapter);

        // Paginación: al acercarse al final, se avisa al presenter (una vez por cada "último video")
        mVideoList.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView recyclerView, int dx, int dy) {
                if (dy <= 0 || mVideos.isEmpty() || mBrowsePresenter == null) {
                    return;
                }

                int last = videoLayoutManager.findLastVisibleItemPosition();
                int count = recyclerView.getAdapter() == mMusicAdapter ? mMusicRows.size() : mVideos.size();

                if (last >= count - 3) {
                    Video lastVideo = mVideos.get(mVideos.size() - 1);

                    if (lastVideo != mLastScrollEndVideo) {
                        mLastScrollEndVideo = lastVideo;
                        Log.d(TAG, "onScrollEnd");
                        mBrowsePresenter.onScrollEnd(lastVideo);
                    }
                }
            }
        });

        return root;
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();

        MediaServiceManager.instance().removeAccountListener(mAccountListener);
        mAccountButton = null;
        mAccountTab = null;
        mLastFocusedSectionId = -1; // la vista nueva tiene que volver a pedir su sección
        // La lista hija se destruye con la vista: ViewManager ya no la tiene como capa visible
        mUploadsShown = false;
        mUploadsFrame = null;
        mUploadsBack = null;
        mSearchShown = false;
        mSearchFrame = null;
        mSearchBack = null;
        mUpdateShown = false;
        mUpdateFrame = null;
        mUpdateBack = null;
        ViewManager.instance(requireContext().getApplicationContext()).setOverlayShown(ChannelUploadsView.class, false);
        ViewManager.instance(requireContext().getApplicationContext()).setOverlayShown(SearchView.class, false);
        mDrawer = null;
        mBottomBar = null;
        mDrawerList = null;
        mBackCallback = null;
        mNavRebuildPosted = false;
        if (mSwipe != null) {
            mSwipe.removeCallbacks(mStopRefresh);
        }
        mRefreshing = false;
        mSwipe = null;
        mTopSettings = null;
        mVideoList = null;
        mProgress = null;
        mErrorView = null;
        mYouView = null;
        mYouAccountView = null;
        mTopBar = null;
        mYouAvatar = null;
        mYouViewChannel = null;
        if (mYouLiked != null) mYouLiked.dispose();
        if (mYouLater != null) mYouLater.dispose();
        mYouLiked = null;
        mYouLater = null;
        mYouListsKey = null;
        mYouName = null;
        mYouHandle = null;
        mErrorMessage = null;
        mErrorAction = null;
        mDrawerAdapter = null;
        mVideoAdapter = null;
    }

    @Override
    public void onActivityCreated(Bundle savedInstanceState) {
        super.onActivityCreated(savedInstanceState);

        if (mBrowsePresenter != null) {
            mBrowsePresenter.onViewInitialized();
        }
    }

    @Override
    public void onResume() {
        super.onResume();

        // Al volver del inicio de sesión o del diálogo de cuenta
        refreshAccount();

        if (sShowUpdateOnResume) {
            sShowUpdateOnResume = false;
            showUpdate();
        }

        if (mBrowsePresenter != null && !mIsFragmentCreated) {
            mBrowsePresenter.onViewResumed();
        }

        mIsFragmentCreated = false;
    }

    @Override
    public void onPause() {
        super.onPause();

        if (mBrowsePresenter != null && !mIsFragmentCreated) {
            mBrowsePresenter.onViewPaused();
        }
    }

    @Override
    public void onDestroy() {
        super.onDestroy();

        if (mBrowsePresenter != null) {
            mBrowsePresenter.onViewDestroyed();
        }
    }

    // ---- Cuenta ----

    /** Selecciona «Tú»: con sesión muestra su pantalla de cuenta; sin sesión, la pantalla vacía. */
    private void onAccountTabTapped() {
        closeUploads(false);
        closeSearch();
        closeUpdate();
        if (mDrawer != null) {
            mDrawer.closeDrawer(GravityCompat.START);
        }
        showYouScreen(true);
    }

    private void showYouScreen(boolean show) {
        if (mYouSelected == show) {
            return;
        }
        mYouSelected = show;
        applyYouViews();
        updateBarSelection();
        if (mAccountButton != null && TextUtils.isEmpty(mAccount != null ? mAccount.getAvatarImageUrl() : null)) {
            mAccountButton.setColorFilter(navColor(show));
        }
    }

    /** Muestra la pantalla de «Tú» que toca según haya sesión o no; con la de sesión se oculta la barra superior. */
    private void applyYouViews() {
        boolean session = mAccount != null;
        if (mYouView != null) {
            mYouView.setVisibility(mYouSelected && !session ? View.VISIBLE : View.GONE);
        }
        if (mYouAccountView != null) {
            mYouAccountView.setVisibility(mYouSelected && session ? View.VISIBLE : View.GONE);
        }
        if (mTopSettings != null) {
            mTopSettings.setVisibility(mYouSelected && !session ? View.VISIBLE : View.GONE);
        }
        if (mSwipe != null) {
            mSwipe.setEnabled(!mYouSelected); // «Tú» tapa la lista: sin gesto
        }
        if (!session) {
            mYouListsKey = null; // al volver a iniciar sesión se piden de nuevo
            if (mYouLiked != null) mYouLiked.clear();
            if (mYouLater != null) mYouLater.clear();
        } else if (mYouSelected && mYouLiked != null && mYouLater != null && !mAccountKey.equals(mYouListsKey)) {
            // Primera vez que se ve «Tú» con esta cuenta (o cambió la cuenta): solo la primera página de LL y WL
            mYouListsKey = mAccountKey;
            mYouLiked.load();
            mYouLater.load();
        }
        if (mTopBar != null) {
            // Con la lista abierta ella trae su propia cabecera (título y atrás)
            mTopBar.setVisibility(mUploadsShown || mSearchShown || (mYouSelected && session) ? View.GONE : View.VISIBLE);
        }
    }

    // ---- Lista de playlist/canal (capa hija) ----

    boolean isUploadsShown() {
        return mUploadsShown;
    }

    /** Muestra la lista (nueva): si ya había una la reemplaza, así vuelve a leer de dónde se abrió (Música o no). */
    void showUploads() {
        if (mUploadsFrame == null) {
            return;
        }
        FragmentManager fm = getChildFragmentManager();
        Fragment old = fm.findFragmentByTag(TAG_UPLOADS);
        // Primero se quita y luego se agrega (transacciones separadas): así el onDestroyView de la vieja
        // no corta la carga que arranca la nueva
        if (old != null) {
            commitSafely(fm.beginTransaction().remove(old));
        }
        closeUpdate();
        commitSafely(fm.beginTransaction().add(R.id.uploads_frame, new ChannelUploadsFragment(), TAG_UPLOADS));
        setUploadsShown(true);
    }

    /** Cierra la lista. returnToOrigin: vuelve a la pantalla desde la que se abrió (Búsqueda) si la hubo. */
    void closeUploads(boolean returnToOrigin) {
        if (!mUploadsShown) {
            return;
        }
        FragmentManager fm = getChildFragmentManager();
        Fragment current = fm.findFragmentByTag(TAG_UPLOADS);
        if (current != null) {
            commitSafely(fm.beginTransaction().remove(current));
        }
        setUploadsShown(false);
        // El usuario salió a propósito: el presenter descarta su caché (igual que al cerrar la antigua Activity)
        ChannelUploadsPresenter.instance(requireContext()).onFinish();
        if (getActivity() instanceof MainActivity) {
            ((MainActivity) getActivity()).onUploadsClosed(returnToOrigin);
        }
    }

    private void setUploadsShown(boolean shown) {
        mUploadsShown = shown;
        if (mUploadsFrame != null) {
            mUploadsFrame.setVisibility(shown ? View.VISIBLE : View.GONE);
        }
        if (mUploadsBack != null) {
            mUploadsBack.setEnabled(shown);
        }
        ViewManager.instance(requireContext().getApplicationContext()).setOverlayShown(ChannelUploadsView.class, shown);
        if (mTopBar != null) {
            mTopBar.setVisibility(shown || mSearchShown || (mYouSelected && mAccount != null) ? View.GONE : View.VISIBLE);
        }
    }

    // ---- Pantalla de actualización (capa hija) ----

    /** Abre la pantalla de actualización (desde el menú lateral). */
    void showUpdate() {
        if (mUpdateFrame == null || mUpdateShown || UpdateChecker.offer() == null) {
            return;
        }
        closeUploads(false);
        closeSearch();
        commitSafely(getChildFragmentManager().beginTransaction().add(R.id.update_frame, new UpdateFragment(), TAG_UPDATE));
        setUpdateShown(true);
    }

    void closeUpdate() {
        if (!mUpdateShown) {
            return;
        }
        FragmentManager fm = getChildFragmentManager();
        Fragment current = fm.findFragmentByTag(TAG_UPDATE);
        if (current != null) {
            commitSafely(fm.beginTransaction().remove(current));
        }
        setUpdateShown(false);
    }

    private void setUpdateShown(boolean shown) {
        mUpdateShown = shown;
        if (mUpdateFrame != null) {
            mUpdateFrame.setVisibility(shown ? View.VISIBLE : View.GONE);
        }
        if (mUpdateBack != null) {
            mUpdateBack.setEnabled(shown);
        }
        if (mTopBar != null) {
            mTopBar.setVisibility(mUploadsShown || mSearchShown || (mYouSelected && mAccount != null) ? View.GONE : View.VISIBLE);
        }
    }

    /** MainActivity: terminó la consulta en segundo plano y cambió la oferta; el menú la muestra u oculta. */
    void onUpdateOfferChanged() {
        if (mDrawerAdapter != null) {
            mDrawerAdapter.notifyDataSetChanged();
        }
    }

    // ---- Buscador (capa hija) ----

    boolean isSearchShown() {
        return mSearchShown;
    }

    /** Muestra el buscador (nuevo). Si ya estaba abierto no hace nada: conserva texto y resultados. */
    void showSearch() {
        if (mSearchFrame == null || mSearchShown) {
            return;
        }
        closeUpdate();
        commitSafely(getChildFragmentManager().beginTransaction().add(R.id.search_frame, new SearchFragment(), TAG_SEARCH));
        setSearchShown(true);
    }

    /** Cierra el buscador y vuelve a la pantalla principal. */
    void closeSearch() {
        if (!mSearchShown) {
            return;
        }
        // Una lista abierta desde el buscador no tiene sentido sin él
        closeUploads(false);
        FragmentManager fm = getChildFragmentManager();
        Fragment current = fm.findFragmentByTag(TAG_SEARCH);
        if (current instanceof SearchFragment) {
            ((SearchFragment) current).prepareClose();
        }
        if (current != null) {
            commitSafely(fm.beginTransaction().remove(current));
        }
        setSearchShown(false);
        setBottomBarHidden(false);
        // El usuario salió a propósito: el presenter descarta el texto y los filtros (como al cerrar la antigua Activity)
        SearchPresenter.instance(requireActivity()).onFinish();
    }

    private void setSearchShown(boolean shown) {
        mSearchShown = shown;
        if (mSearchFrame != null) {
            mSearchFrame.setVisibility(shown ? View.VISIBLE : View.GONE);
        }
        if (mSearchBack != null) {
            mSearchBack.setEnabled(shown);
        }
        ViewManager.instance(requireContext().getApplicationContext()).setOverlayShown(SearchView.class, shown);
        if (mTopBar != null) {
            mTopBar.setVisibility(shown || mUploadsShown || (mYouSelected && mAccount != null) ? View.GONE : View.VISIBLE);
        }
    }

    /** El buscador la esconde con el teclado abierto (sin esto subiría sobre el teclado). */
    void setBottomBarHidden(boolean hidden) {
        if (mBottomBar != null) {
            mBottomBar.setVisibility(hidden ? View.GONE : View.VISIBLE);
        }
    }

    private static void commitSafely(androidx.fragment.app.FragmentTransaction transaction) {
        try {
            transaction.commitNowAllowingStateLoss();
        } catch (IllegalStateException e) {
            // «FragmentManager is already executing transactions»: se pidió desde un ciclo de vida
            transaction.commitAllowingStateLoss();
        }
    }

    private void bindYouAccount() {
        if (mYouName == null || mYouAvatar == null || mYouHandle == null) {
            return;
        }
        Account account = mAccount;
        if (account == null) {
            return;
        }
        mYouName.setText(!TextUtils.isEmpty(account.getName()) ? account.getName() : account.getEmail());
        String handle = account.getChannelName();
        mYouHandle.setText(handle);
        mYouHandle.setVisibility(TextUtils.isEmpty(handle) ? View.GONE : View.VISIBLE);
        if (mYouViewChannel != null) {
            mYouViewChannel.setVisibility(TextUtils.isEmpty(handle) ? View.GONE : View.VISIBLE); // sin @ no hay a dónde ir
        }
        if (TextUtils.isEmpty(account.getAvatarImageUrl())) {
            Glide.with(mYouAvatar).clear(mYouAvatar);
            mYouAvatar.setImageResource(R.drawable.ic_account);
        } else {
            Glide.with(mYouAvatar)
                    .load(account.getAvatarImageUrl())
                    .override(dp(80), dp(80))
                    .circleCrop()
                    .diskCacheStrategy(DiskCacheStrategy.ALL)
                    .into(mYouAvatar);
        }
    }

    /** Abre «Videos que me gustan» (LL) o «Ver más tarde» (WL) en la pantalla de lista que ya usa la app. */
    private void openLibraryList(String playlistId, int titleRes) {
        ChannelUploadsPresenter.instance(requireContext()).openChannel(libraryList(playlistId, titleRes));
    }

    /**
     * «Ver canal»: la app móvil no tiene pantalla de canal y no se conoce el id UC… propio, así que se abren los
     * videos propios (TYPE_MY_VIDEOS) en la pantalla de lista. Si no hay ninguno, se abre el canal en el navegador.
     */
    private void openOwnChannel() {
        final String handle = mAccount != null ? mAccount.getChannelName() : null;
        if (TextUtils.isEmpty(handle) || mYouViewChannel == null) {
            return;
        }
        com.liskovsoft.youtubeapi.service.YouTubeServiceManager.instance().getContentService().getMyVideosObserve().subscribe(
                group -> mYouViewChannel.post(() -> {
                    if (group == null || group.getMediaItems() == null || group.getMediaItems().isEmpty()) {
                        openChannelInBrowser(handle);
                        return;
                    }
                    ChannelUploadsPresenter presenter = ChannelUploadsPresenter.instance(requireContext());
                    presenter.clear();
                    presenter.update(group);
                }),
                error -> mYouViewChannel.post(() -> openChannelInBrowser(handle)));
    }

    private void openChannelInBrowser(String handle) {
        String path = handle.startsWith("@") ? handle : "@" + handle;
        startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW,
                android.net.Uri.parse("https://www.youtube.com/" + path)));
    }

    private Video libraryList(String playlistId, int titleRes) {
        Video list = new Video();
        list.playlistId = playlistId;
        list.title = getString(titleRes);
        return list;
    }

    /**
     * Sección de «Tú»: encabezado con › y carrusel con la primera página de una lista (LL o WL).
     * Se oculta si la lista no trae videos. Reproducir sigue el mismo camino que onVideoClicked.
     */
    private class YouSection {
        private static final int MAX = 20;
        private final View mRoot;
        private final String mPlaylistId;
        private final int mTitleRes;
        private final List<Video> mItems = new ArrayList<>();
        private final RecyclerView.Adapter<VideoCardBinder.Holder> mAdapter = new RecyclerView.Adapter<VideoCardBinder.Holder>() {
            private final int mThumbW = dp(160);
            private final int mThumbH = mThumbW * 9 / 16;

            @NonNull
            @Override
            public VideoCardBinder.Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
                return new VideoCardBinder.Holder(LayoutInflater.from(parent.getContext())
                        .inflate(R.layout.item_you_card, parent, false));
            }

            @Override
            public void onBindViewHolder(@NonNull VideoCardBinder.Holder holder, int position) {
                Video video = mItems.get(position);
                holder.title.setText(video.getTitle());
                holder.channel.setText(video.getAuthor());
                VideoCardBinder.bindBadge(holder.badge, video);
                if (video.percentWatched > 0) {
                    holder.progress.setProgress(Math.min(100, Math.round(video.percentWatched)));
                    holder.progress.setVisibility(View.VISIBLE);
                } else {
                    holder.progress.setVisibility(View.GONE);
                }
                Glide.with(holder.thumb)
                        .load(video.getCardImageUrl())
                        .override(mThumbW, mThumbH)
                        .centerCrop()
                        .diskCacheStrategy(DiskCacheStrategy.ALL)
                        .into(holder.thumb);
                holder.itemView.setOnClickListener(v -> {
                    PlaybackFragment.sOpenedFromMusic = false;
                    PlaybackFragment.sOriginFresh = true;
                    if (mBrowsePresenter != null) {
                        mBrowsePresenter.onVideoItemClicked(video);
                    }
                });
            }

            @Override
            public void onViewRecycled(@NonNull VideoCardBinder.Holder holder) {
                Glide.with(holder.thumb).clear(holder.thumb);
            }

            @Override
            public int getItemCount() {
                return mItems.size();
            }
        };
        private io.reactivex.disposables.Disposable mAction;

        YouSection(View root, int rootId, String playlistId, int titleRes) {
            mRoot = root.findViewById(rootId);
            mPlaylistId = playlistId;
            mTitleRes = titleRes;
            RecyclerView list = mRoot.findViewById(R.id.you_carousel);
            list.setLayoutManager(new LinearLayoutManager(requireContext(), LinearLayoutManager.HORIZONTAL, false));
            list.setAdapter(mAdapter);
            ((TextView) mRoot.findViewById(R.id.you_section_title)).setText(titleRes);
            mRoot.findViewById(R.id.you_header).setOnClickListener(v -> openLibraryList(mPlaylistId, mTitleRes));
        }

        void load() {
            dispose();
            // Mismo servicio que la vista de playlist (primera página)
            mAction = ChannelUploadsPresenter.instance(requireContext())
                    .obtainUploadsObservable(libraryList(mPlaylistId, mTitleRes))
                    .subscribe(group -> mRoot.post(() -> show(group)), error -> mRoot.post(this::clear));
        }

        private void show(MediaGroup group) {
            mItems.clear();
            List<Video> videos = group != null ? VideoGroup.from(group).getVideos() : null;
            if (videos != null) {
                mItems.addAll(videos.subList(0, Math.min(MAX, videos.size())));
            }
            mAdapter.notifyDataSetChanged();
            mRoot.setVisibility(mItems.isEmpty() ? View.GONE : View.VISIBLE);
        }

        void clear() {
            dispose();
            mItems.clear();
            mAdapter.notifyDataSetChanged();
            mRoot.setVisibility(View.GONE);
        }

        void dispose() {
            if (mAction != null) {
                mAction.dispose();
                mAction = null;
            }
        }
    }

    private void openSettings() {
        startActivity(new android.content.Intent(requireContext(), SettingsActivity.class));
    }

    /** Apaga el indicador de «tirar para actualizar» (y su tope de seguridad). */
    private void setRefreshing(boolean refreshing) {
        mRefreshing = refreshing;
        if (mSwipe != null) {
            mSwipe.removeCallbacks(mStopRefresh);
            mSwipe.setRefreshing(refreshing);
        }
    }

    /** Recuadro «Cuentas» (cambiar de cuenta, añadir, cerrar sesión). */
    private void openAccountDialog() {
        new MobileAccountsDialog(requireActivity()).show();
    }

    /**
     * Lee la cuenta seleccionada (solo memoria en AccountManager, no toca red ni disco) y actualiza
     * el botón de la barra superior y la cabecera del menú lateral.
     */
    private void refreshAccount() {
        if (mAccountButton == null || mAccountTab == null || !isAdded()) {
            return;
        }

        Account account = MediaServiceManager.instance().getSelectedAccount();
        boolean hasAccount = account != null && !account.isEmpty();
        String oldKey = mAccountKey;
        mAccount = hasAccount ? account : null;
        String url = hasAccount ? account.getAvatarImageUrl() : null;
        String name = hasAccount ? account.getName() : null;
        mAccountKey = hasAccount ? name + "|" + url + "|" + account.getEmail() : "";

        // «Tú» sigue seleccionada al iniciar/cerrar sesión o cambiar de cuenta: cambia la pantalla y se refrescan sus datos
        applyYouViews();
        if (hasAccount) {
            bindYouAccount();
        }

        if (TextUtils.isEmpty(url)) {
            Glide.with(mAccountButton).clear(mAccountButton);
            mAccountButton.setPadding(0, 0, 0, 0); // ícono de 40dp
            mAccountButton.setImageResource(R.drawable.ic_account);
            mAccountButton.setColorFilter(navColor(mYouSelected)); // como las demás pestañas no seleccionadas
        } else {
            mAccountButton.setPadding(dp(3), dp(3), dp(3), dp(3)); // avatar de 34dp
            mAccountButton.setColorFilter(null);
            Glide.with(mAccountButton)
                    .load(url)
                    .override(dp(40), dp(40))
                    .circleCrop()
                    .diskCacheStrategy(DiskCacheStrategy.ALL)
                    .into(mAccountButton);
        }
        mAccountTab.setContentDescription(TextUtils.isEmpty(name) ? getString(R.string.mobile_account) : name);

        // La cabecera del menú solo se reconstruye si cambió algo visible
        if (mDrawerAdapter != null && !mAccountKey.equals(oldKey)) {
            mDrawerAdapter.notifyDataSetChanged();
        }
    }

    // ---- Utilidades ----

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private int indexOfSection(int sectionId) {
        for (int i = 0; i < mSections.size(); i++) {
            if (mSections.get(i).getId() == sectionId) {
                return i;
            }
        }

        return -1;
    }

    /**
     * La lista de secciones cambió: se rehacen la barra inferior y el menú lateral una sola vez
     * aunque el presenter agregue varias seguidas (en el arranque son ~15).
     */
    private void notifySections() {
        if (mNavRebuildPosted || mDrawer == null) {
            return;
        }

        mNavRebuildPosted = true;
        mDrawer.post(() -> {
            mNavRebuildPosted = false;
            rebuildNavigation();
        });
    }

    private boolean isBottomBarSection(int id) {
        for (int barId : BOTTOM_BAR_IDS) {
            if (barId == id) {
                return true;
            }
        }

        return false;
    }

    /**
     * Reparte la lista única de secciones en dos vistas: barra inferior (las 4 principales, en orden fijo)
     * y menú lateral (todas las demás en el orden del presenter, sin Ajustes: aún no implementado en móvil).
     */
    private void rebuildNavigation() {
        if (mBottomBar == null || mDrawerAdapter == null) {
            return;
        }

        mBarSections.clear();
        mDrawerSections.clear();

        // Contraseña de cuenta pendiente: no es una sección navegable, se muestra su botón en el contenido
        BrowseSection passwordSection = null;
        for (BrowseSection section : mSections) {
            if (section.getData() instanceof PasswordError) {
                passwordSection = section;
                break;
            }
        }
        handlePasswordSection(passwordSection);

        for (int barId : BOTTOM_BAR_IDS) {
            int index = indexOfSection(barId);
            if (index != -1) {
                mBarSections.add(mSections.get(index));
            }
        }

        // Suscripciones es la primera fila del menú lateral
        int subsIndex = indexOfSection(MediaGroup.TYPE_SUBSCRIPTIONS);
        if (subsIndex != -1) {
            mDrawerSections.add(mSections.get(subsIndex));
        }

        for (BrowseSection section : mSections) {
            if (section == passwordSection
                    || isBottomBarSection(section.getId())
                    || section.getId() == MediaGroup.TYPE_SUBSCRIPTIONS
                    || section.getId() == MediaGroup.TYPE_HISTORY
                    || section.getId() == MediaGroup.TYPE_SETTINGS
                    || section.getType() == BrowseSection.TYPE_SETTINGS_GRID) {
                continue;
            }

            mDrawerSections.add(section);
        }

        // Historial va al final del menú lateral
        int historyIndex = indexOfSection(MediaGroup.TYPE_HISTORY);
        if (historyIndex != -1) {
            mDrawerSections.add(mSections.get(historyIndex));
        }

        mBottomBar.removeAllViews();
        for (BrowseSection section : mBarSections) {
            mBottomBar.addView(createBarItem(section));
        }
        if (mAccountTab != null) {
            mBottomBar.addView(mAccountTab); // siempre la última; se reutiliza la vista
        }

        mDrawerAdapter.notifyDataSetChanged();
        updateBarSelection();
    }

    private void handlePasswordSection(BrowseSection passwordSection) {
        if (passwordSection == null) {
            mPasswordPromptShown = false;
            if (mPasswordErrorShown) {
                mPasswordErrorShown = false;
                hideError(); // contraseña aceptada: vuelven las secciones normales
            }
            return;
        }

        mPasswordErrorShown = true;
        showError((ErrorFragmentData) passwordSection.getData());

        if (!mPasswordPromptShown) {
            mPasswordPromptShown = true;
            new Handler(Looper.getMainLooper()).post(() -> {
                if (isAdded() && getActivity() != null) {
                    AccountSettingsPresenter.instance(getActivity()).showCheckPasswordDialog();
                }
            });
        }
    }

    private View createBarItem(BrowseSection section) {
        LinearLayout item = new LinearLayout(requireContext());
        item.setOrientation(LinearLayout.VERTICAL);
        item.setGravity(Gravity.CENTER);
        item.setBackgroundResource(selectableBackground());
        item.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));

        ImageView icon = new ImageView(requireContext());
        loadSectionIcon(icon, section, 40);
        item.addView(icon, new LinearLayout.LayoutParams(dp(40), dp(40)));

        TextView title = new TextView(requireContext());
        title.setText(sectionTitle(section));
        title.setTextSize(18);
        title.setMaxLines(1);
        title.setEllipsize(TextUtils.TruncateAt.END);
        title.setGravity(Gravity.CENTER);
        item.addView(title);

        item.setOnClickListener(v -> onSectionTapped(section.getId()));
        return item;
    }

    /** Pestaña «Tú»: mismo aspecto que las de sección, con el avatar arriba. No cambia la selección. */
    private View createAccountTab() {
        LinearLayout item = new LinearLayout(requireContext());
        item.setOrientation(LinearLayout.VERTICAL);
        item.setGravity(Gravity.CENTER);
        item.setBackgroundResource(selectableBackground());
        item.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));

        mAccountButton = new ImageView(requireContext());
        item.addView(mAccountButton, new LinearLayout.LayoutParams(dp(40), dp(40)));

        TextView title = new TextView(requireContext());
        title.setText(R.string.mobile_you);
        title.setTextSize(18);
        title.setMaxLines(1);
        title.setTextColor(navColor(false));
        title.setGravity(Gravity.CENTER);
        item.addView(title);

        item.setOnClickListener(v -> onAccountTabTapped());
        return item;
    }

    private int navColor(boolean selected) {
        return androidx.core.content.ContextCompat.getColor(requireContext(), selected ? R.color.nav_selected : R.color.nav_text_dim);
    }

    private int selectableBackground() {
        android.util.TypedValue out = new android.util.TypedValue();
        requireContext().getTheme().resolveAttribute(android.R.attr.selectableItemBackground, out, true);
        return out.resourceId;
    }

    private String sectionTitle(BrowseSection section) {
        String title = section.getTitle();
        return title != null && !title.isEmpty() ? title : "#" + section.getId();
    }

    /**
     * Ícono de la sección: recurso propio, si no URL con Glide, si no sin ícono.
     * Los recursos se tiñen (son monocromos, ver tintIcon); los de URL (canales, listas) se dejan a color.
     */
    private void loadSectionIcon(ImageView view, BrowseSection section, int sizeDp) {
        if (section.getResId() > 0) {
            Glide.with(view).clear(view);
            view.setImageResource(section.getResId());
            view.setVisibility(View.VISIBLE);
        } else if (!TextUtils.isEmpty(section.getIconUrl())) {
            view.setColorFilter(null);
            view.setVisibility(View.VISIBLE);
            Glide.with(view)
                    .load(section.getIconUrl())
                    .override(dp(sizeDp), dp(sizeDp))
                    .circleCrop()
                    .diskCacheStrategy(DiskCacheStrategy.ALL)
                    .into(view);
        } else {
            Glide.with(view).clear(view);
            view.setImageDrawable(null);
            view.setVisibility(View.GONE);
        }
    }

    private void tintIcon(ImageView view, BrowseSection section, int color) {
        if (section.getResId() > 0) {
            view.setColorFilter(color);
        }
    }

    /** Resalta el ítem seleccionado de la barra inferior (rojo de marca) y atenúa el resto (gris). */
    private void updateBarSelection() {
        if (mBottomBar == null) {
            return;
        }

        if (mAccountTab instanceof LinearLayout && ((LinearLayout) mAccountTab).getChildCount() > 1) {
            TextView youTitle = (TextView) ((LinearLayout) mAccountTab).getChildAt(1);
            youTitle.setTextColor(navColor(mYouSelected));
            youTitle.setTypeface(null, mYouSelected ? Typeface.BOLD : Typeface.NORMAL);
        }

        for (int i = 0; i < mBottomBar.getChildCount() && i < mBarSections.size(); i++) {
            LinearLayout item = (LinearLayout) mBottomBar.getChildAt(i);
            BrowseSection section = mBarSections.get(i);
            boolean selected = !mYouSelected && section.getId() == mSelectedSectionId;
            int color = navColor(selected);

            tintIcon((ImageView) item.getChildAt(0), section, color);
            TextView title = (TextView) item.getChildAt(1);
            title.setTextColor(color);
            title.setTypeface(null, selected ? Typeface.BOLD : Typeface.NORMAL);
        }
    }

    /** Toque explícito del usuario en una sección (barra o menú): siempre carga, aunque sea la actual. */
    private void onSectionTapped(int sectionId) {
        // Tocar una sección cierra la lista abierta (sin volver a Búsqueda: el usuario eligió quedarse aquí)
        closeUploads(false);
        closeSearch();
        closeUpdate();
        if (mDrawer != null) {
            mDrawer.closeDrawer(GravityCompat.START);
        }

        markSelectedSection(sectionId);

        if (mBrowsePresenter != null) {
            mLastFocusedSectionId = sectionId;
            mBrowsePresenter.onSectionFocused(sectionId);
        }
    }

    /** Pide las listas del usuario (misma llamada que la sección Listas). Sin sesión o vacío: no hay fila. */
    private void loadUserLists() {
        final int token = ++mUserListsToken;
        mUserListsRow = null;
        View anchor = mVideoList;
        if (anchor == null) {
            return;
        }
        // El servicio solo exige un Video no nulo; la llamada es la de la sección Listas
        MediaServiceManager.instance().loadPlaylists(new Video(), group -> anchor.post(() -> {
            if (token != mUserListsToken || !isMusic() || group == null) {
                return;
            }
            VideoGroup vg = VideoGroup.from(group);
            MusicRow row = new MusicRow(Integer.MIN_VALUE, getString(R.string.mobile_music_your_lists));
            for (int i = 0; i < vg.getSize(); i++) {
                Video v = vg.get(i);
                if (v != null && !v.isContinuation()) {
                    row.videos.add(v);
                }
            }
            mUserListsAll = row.videos.isEmpty() ? null : row;
            applyUserListsFilter();
            notifyVideos();
        }));
    }

    /**
     * Fila «Tus listas»: sin elección previa, todas; con elección, solo las guardadas
     * (si no queda ninguna, la fila se esconde). Filtra la lista ya cargada, sin red.
     */
    private void applyUserListsFilter() {
        if (mUserListsAll == null) {
            mUserListsRow = null;
            return;
        }
        MusicLists marks = MusicLists.get(requireContext());
        if (!marks.isChosen()) {
            mUserListsRow = mUserListsAll;
            return;
        }
        MusicRow filtered = new MusicRow(Integer.MIN_VALUE, mUserListsAll.title);
        for (Video v : mUserListsAll.videos) {
            if (marks.isInMusic(listKey(v))) {
                filtered.videos.add(v);
            }
        }
        mUserListsRow = filtered.videos.isEmpty() ? null : filtered;
    }

    /** Clave de una lista: su playlistId; si viene vacío, el channelId «VL…» sin el prefijo VL. */
    private static String listKey(Video v) {
        if (!TextUtils.isEmpty(v.playlistId)) {
            return v.playlistId;
        }
        String c = v.channelId;
        if (!TextUtils.isEmpty(c)) {
            return c.startsWith("VL") ? c.substring(2) : c;
        }
        return null;
    }

    /**
     * Toque largo / botón ⋯. En una lista propia del usuario muestra un menú corto con
     * marcar/quitar de música; en cualquier otra tarjeta, el menú de siempre.
     */
    private void onItemMenu(Video video, boolean userList) {
        if (mBrowsePresenter == null) {
            return;
        }
        final String key = userList ? listKey(video) : null;
        if (key == null) {
            mBrowsePresenter.onVideoItemLongClicked(video);
            return;
        }
        final MusicLists marks = MusicLists.get(requireContext());
        final CharSequence[] items = {
                getString(marks.isInMusic(key) ? R.string.mobile_music_unmark : R.string.mobile_music_mark),
                getString(R.string.mobile_music_more_options)
        };
        new android.app.AlertDialog.Builder(requireContext(), android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setItems(items, (d, which) -> {
                    if (which == 0) {
                        if (marks.isInMusic(key)) {
                            java.util.List<String> all = new java.util.ArrayList<>();
                            // Sin Música cargada (se abrió desde Listas) las listas visibles son la referencia;
                            // con lista vacía, remove() borraría todas las marcas
                            List<Video> known = mUserListsAll != null ? mUserListsAll.videos : mVideos;
                            for (Video v : known) {
                                all.add(listKey(v));
                            }
                            marks.remove(key, all);
                            // Toast sin «Deshacer»: la librería material no está en las dependencias del módulo
                            android.widget.Toast.makeText(requireContext(), R.string.mobile_music_removed,
                                    android.widget.Toast.LENGTH_SHORT).show();
                        } else {
                            marks.add(key);
                        }
                        applyUserListsFilter();
                        notifyVideos();
                    } else {
                        mBrowsePresenter.onVideoItemLongClicked(video);
                    }
                })
                .show();
    }

    /** Deja la fila de listas del usuario en la posición 1 (tras la primera fila del servidor), sin duplicar. */
    private void placeUserListsRow() {
        for (int i = mMusicRows.size() - 1; i >= 0; i--) {
            if (mMusicRows.get(i).groupId == Integer.MIN_VALUE) {
                mMusicRows.remove(i);
            }
        }
        if (isMusic() && mUserListsRow != null && !mMusicRows.isEmpty()) {
            mMusicRows.add(1, mUserListsRow);
        }
    }

    private void notifyVideos() {
        placeUserListsRow();
        if (mVideoList != null && mMusicAdapter != null) {
            // Solo Música usa filas con carrusel; el resto, las tarjetas de siempre
            RecyclerView.Adapter<?> wanted = isMusic() ? mMusicAdapter : mVideoAdapter;
            if (mVideoList.getAdapter() != wanted) {
                mVideoList.setAdapter(wanted);
                return; // setAdapter ya redibuja
            }
        }

        if (mVideoAdapter != null) {
            mVideoAdapter.notifyDataSetChanged();
        }
        if (mMusicAdapter != null) {
            mMusicAdapter.notifyDataSetChanged();
        }
    }

    private void markSelectedSection(int sectionId) {
        boolean enteringMusic = sectionId == MediaGroup.TYPE_MUSIC && mSelectedSectionId != MediaGroup.TYPE_MUSIC;
        mSelectedSectionId = sectionId;
        if (mYouSelected) {
            showYouScreen(false); // otra pestaña: se oculta la pantalla vacía de «Tú»
            if (mAccountButton != null && mAccount == null) {
                mAccountButton.setColorFilter(navColor(false));
            }
        }
        if (enteringMusic) {
            loadUserLists();
        } else if (sectionId != MediaGroup.TYPE_MUSIC) {
            mUserListsToken++; // al salir de Música, se ignora lo que llegue
        }
        hideError(); // el error era de la pestaña anterior
        updateBarSelection();

        if (mDrawerAdapter != null) {
            mDrawerAdapter.notifyDataSetChanged(); // pocas filas: más simple que rastrear la anterior
        }
    }

    /**
     * Agrega los videos del grupo a la lista (sin repetidos y sin el botón "continuar" de Home).
     */
    private void addVideos(VideoGroup group, boolean prepend) {
        List<Video> toAdd = new ArrayList<>();
        boolean music = isMusic();

        // NOTA: no se usa group.getVideos(): lanza NullPointerException si el grupo no tiene lista
        for (int i = 0; i < group.getSize(); i++) {
            Video video = group.get(i);

            if (video == null || video.isContinuation() || mVideos.contains(video) || toAdd.contains(video)) {
                continue;
            }

            // En Música las tarjetas que no son música se descartan (así no crean filas vacías: ver toAdd.isEmpty())
            if (music && !isMusicCard(video)) {
                continue;
            }

            toAdd.add(video);
        }

        mVideos.addAll(prepend ? 0 : mVideos.size(), toAdd);

        mAddedRowIndex = -1;
        mGrewRowIndex = -1;
        if (isMusic() && !toAdd.isEmpty()) {
            MusicRow row = null;
            for (int i = 0; i < mMusicRows.size(); i++) {
                if (mMusicRows.get(i).groupId == group.getId()) {
                    row = mMusicRows.get(i);
                    mGrewRowIndex = i;
                    break;
                }
            }
            if (row == null) { // sin pareja: fila nueva
                row = new MusicRow(group.getId(), group.getTitle());
                mMusicRows.add(row);
                mAddedRowIndex = mMusicRows.size() - 1;
            }
            row.videos.addAll(toAdd);
        }
    }

    // Títulos de video suelto que no son música (reacciones, reseñas, podcasts...). Minúsculas.
    private static final String[] NON_MUSIC_WORDS = {
            "reaction", "reacting", "react to", "reacción", "reaccion", "reaccionando", "first time",
            "primera vez", "listening to", "review", "reseña", "analysis", "analyzing", "análisis",
            "analisis", "podcast", "vlog"
    };
    private static final long MAX_MUSIC_VIDEO_MS = 20 * 60 * 1000;

    /**
     * Solo en Música: se queda la tarjeta "Song", o cualquier lista/mix/álbum/chart (sin videoId o mix);
     * un video suelto se descarta si su título trae palabras de reacción/reseña/podcast o dura más de 20 min.
     */
    private static boolean isMusicCard(Video video) {
        if (isSongCard(video)) {
            return true;
        }
        if (video.videoId == null || video.isMix()) {
            return true;
        }
        if (video.getDurationMs() > MAX_MUSIC_VIDEO_MS) {
            return false;
        }
        if (video.title != null) {
            String t = video.title.toLowerCase(Locale.ROOT);
            for (String w : NON_MUSIC_WORDS) {
                if (t.contains(w)) {
                    return false;
                }
            }
        }
        return true;
    }

    private static boolean isSongCard(Video video) {
        CharSequence second = video.getSecondTitle();
        if (second == null) {
            return false;
        }
        for (String part : second.toString().split(Video.TERTIARY_TEXT_DELIM)) {
            String p = part.trim();
            if (p.equalsIgnoreCase("song") || p.equalsIgnoreCase("canción") || p.equalsIgnoreCase("cancion")) {
                return true;
            }
        }
        return false;
    }

    // ---- Contrato BrowseView ----

    @Override
    public void addSection(int index, BrowseSection section) {
        if (section == null) {
            return;
        }

        // Misma regla que TV: si ya existe en esa posición, no hacer nada
        int existing = indexOfSection(section.getId());
        if (existing != -1 && (index == -1 || existing == index)) {
            return;
        }

        removeSection(section);

        if (index == -1 || mSections.size() < index) {
            mSections.add(section); // al final
        } else {
            mSections.add(index, section);
        }

        notifySections();
    }

    @Override
    public void removeSection(BrowseSection section) {
        if (section == null) {
            return;
        }

        int i = indexOfSection(section.getId());
        if (i != -1) {
            mSections.remove(i);
            notifySections();
        }
    }

    @Override
    public void removeAllSections() {
        // El presenter limpia todo (cambio de perfil, de secciones, etc.) y vuelve a seleccionar:
        // esa selección tiene que recargar aunque sea la misma sección.
        mLastFocusedSectionId = -1;
        mSections.clear();
        notifySections();
    }

    @Override
    public void selectSection(int index, boolean focusOnContent) {
        Log.d(TAG, "selectSection index=" + index);

        if (index < 0 || mSections.isEmpty()) {
            return;
        }

        // Si el índice se pasa del tamaño, se usa la última sección (igual que TV)
        int fixedIndex = index < mSections.size() ? index : mSections.size() - 1;
        final int sectionId = mSections.get(fixedIndex).getId();

        markSelectedSection(sectionId);

        // En TV el aviso llega después de la transición de la cabecera (asíncrono).
        // Se envía al hilo principal para no re-entrar en el presenter durante onViewInitialized().
        new Handler(Looper.getMainLooper()).post(() -> {
            // Solo si cambió la sección: una segunda selección de la misma (como en el arranque)
            // no vuelve a cargar. Igual que en TV, donde reseleccionar la misma cabecera no avisa.
            if (mBrowsePresenter != null && sectionId != mLastFocusedSectionId) {
                mLastFocusedSectionId = sectionId;
                mBrowsePresenter.onSectionFocused(sectionId);
            }
        });
    }

    @Override
    public void updateSection(VideoGroup group) {
        if (group == null) {
            return;
        }

        Log.d(TAG, "updateSection(VideoGroup) action=" + group.getAction() + " size=" + group.getSize());

        switch (group.getAction()) {
            case VideoGroup.ACTION_REPLACE:
                mVideos.clear();
                mMusicRows.clear();
                mLastScrollEndVideo = null;
                addVideos(group, false);
                break;
            case VideoGroup.ACTION_APPEND:
                addVideos(group, false);
                // Camino fino en Música: avisar solo lo agregado. Un notifyDataSetChanged vuelve a enlazar
                // todas las filas mientras llegan continuaciones y la pantalla salta arriba.
                if (isMusic() && mVideoList != null && mVideoList.getAdapter() == mMusicAdapter
                        && (mUserListsRow == null || mMusicRows.contains(mUserListsRow))) {
                    if (mAddedRowIndex != -1) {
                        mMusicAdapter.notifyItemInserted(mAddedRowIndex);
                    } else if (mGrewRowIndex != -1) {
                        mMusicAdapter.notifyItemChanged(mGrewRowIndex, PAYLOAD_MORE_CARDS);
                    }
                    if (!mVideos.isEmpty()) {
                        hideError();
                    }
                    return;
                }
                break;
            case VideoGroup.ACTION_PREPEND:
                addVideos(group, true);
                break;
            case VideoGroup.ACTION_REMOVE:
                for (int i = 0; i < group.getSize(); i++) {
                    mVideos.remove(group.get(i));
                    for (int r = mMusicRows.size() - 1; r >= 0; r--) {
                        mMusicRows.get(r).videos.remove(group.get(i));
                        if (mMusicRows.get(r).videos.isEmpty()) {
                            mMusicRows.remove(r);
                        }
                    }
                }
                break;
            default:
                // ACTION_SYNC y ACTION_REMOVE_AUTHOR: pendientes para una fase posterior
                break;
        }

        // Si la lista quedó con videos, el error anterior ya no corresponde
        if (!mVideos.isEmpty()) {
            hideError();
        }
        notifyVideos();
    }

    @Override
    public void updateSection(SettingsGroup group) {
        Log.d(TAG, "updateSection(SettingsGroup)"); // Ajustes: fase posterior
    }

    @Override
    public void clearSection(BrowseSection section) {
        hideError();
        mVideos.clear();
        mMusicRows.clear();
        mLastScrollEndVideo = null;
        notifyVideos();
    }

    @Override
    public void selectSectionItem(int index) {
        if (mVideoList != null && index >= 0 && index < mVideos.size()) {
            mVideoList.scrollToPosition(index);
        }
    }

    @Override
    public void selectSectionItem(Video item) {
        int index = mVideos.indexOf(item);

        if (mVideoList != null && index >= 0) {
            mVideoList.scrollToPosition(index);
        }
    }

    @Override
    public void showError(ErrorFragmentData data) {
        Log.d(TAG, "showError");

        // Puede llegar desde cualquier hilo y antes de onCreateView (vistas null): se pasa al
        // hilo principal y se comprueba ahí. Si la vista aún no existe no hay dónde mostrarlo.
        new Handler(Looper.getMainLooper()).post(() -> {
            setRefreshing(false);
            // Sin esto quedaba en pantalla la lista de la pestaña anterior, como si fuera la actual
            mVideos.clear();
            mMusicRows.clear();
            mLastScrollEndVideo = null;
            notifyVideos();

            if (mErrorView == null || mErrorMessage == null || mErrorAction == null) {
                return;
            }

            String message = data != null ? data.getMessage() : null;
            // PasswordError no trae mensaje: basta el botón «Introduzca la contraseña»
            boolean isPassword = data instanceof PasswordError;
            mErrorMessage.setVisibility(isPassword ? View.GONE : View.VISIBLE);
            mErrorMessage.setText(!TextUtils.isEmpty(message) ? message : getString(R.string.msg_cant_load_content));

            // Acción del error (p. ej. «Iniciar sesión» abre SignInActivity, registrada en MobileApplication).
            // Si el error no trae acción, el botón no se muestra.
            String actionText = data != null ? data.getActionText() : null;
            if (!TextUtils.isEmpty(actionText)) {
                mErrorAction.setText(actionText);
                mErrorAction.setOnClickListener(v -> data.onAction());
                mErrorAction.setVisibility(View.VISIBLE);
            } else {
                mErrorAction.setVisibility(View.GONE);
                mErrorAction.setOnClickListener(null);
            }
            mErrorView.setVisibility(View.VISIBLE);
        });
    }

    private void hideError() {
        if (mErrorView != null) {
            mErrorView.setVisibility(View.GONE);
        }
    }

    @Override
    public void showProgressBar(final boolean show) {
        mIsProgressShowing = show;

        new Handler(Looper.getMainLooper()).post(() -> {
            if (mProgress != null) {
                mProgress.setVisibility(show && !mRefreshing ? View.VISIBLE : View.GONE);
            }
            if (!show && mRefreshing) {
                setRefreshing(false); // llegó el contenido nuevo
            }
        });
    }

    @Override
    public boolean isProgressBarShowing() {
        return mIsProgressShowing;
    }

    @Override
    public void focusOnContent() {
        // Solo de TV (foco con mando). NOP en móvil.
    }

    @Override
    public boolean isEmpty() {
        return mVideos.isEmpty();
    }

    @Override
    public void updateBadge() {
        // Logo de esquina de TV. NOP en móvil.
    }

    // ---- Adaptadores ----

    private class DrawerAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
        private static final int TYPE_HEADER = 0;
        private static final int TYPE_SECTION = 1;
        private static final int TYPE_UPDATE = 2;

        class Holder extends RecyclerView.ViewHolder {
            final ImageView icon;
            final TextView title;

            Holder(View view, ImageView icon, TextView title) {
                super(view);
                this.icon = icon;
                this.title = title;
            }
        }

        class HeaderHolder extends RecyclerView.ViewHolder {
            final ImageView avatar;
            final TextView name;
            final TextView email;

            HeaderHolder(View view, ImageView avatar, TextView name, TextView email) {
                super(view);
                this.avatar = avatar;
                this.name = name;
                this.email = email;
            }
        }

        private boolean hasHeader() {
            return mAccount != null;
        }

        /** «Actualizar»: fila bajo la cabecera de cuenta, solo con una actualización verificada. */
        private boolean hasUpdate() {
            return UpdateChecker.offer() != null;
        }

        /** Filas fijas antes de las secciones (cabecera de cuenta y actualización). */
        private int offset() {
            return (hasUpdate() ? 1 : 0) + (hasHeader() ? 1 : 0);
        }

        @Override
        public int getItemViewType(int position) {
            // Orden: cabecera de cuenta, «Actualizar» (si hay oferta) y luego las secciones
            if (hasHeader() && position == 0) {
                return TYPE_HEADER;
            }
            return hasUpdate() && position == (hasHeader() ? 1 : 0) ? TYPE_UPDATE : TYPE_SECTION;
        }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            if (viewType == TYPE_HEADER) {
                return createHeader(parent);
            }

            LinearLayout item = new LinearLayout(parent.getContext());
            item.setOrientation(LinearLayout.HORIZONTAL);
            item.setGravity(Gravity.CENTER_VERTICAL);
            item.setPadding(dp(16), 0, dp(16), 0);
            item.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(74)));

            ImageView icon = new ImageView(parent.getContext());
            LinearLayout.LayoutParams iconParams = new LinearLayout.LayoutParams(dp(40), dp(40));
            iconParams.setMarginEnd(dp(32));
            item.addView(icon, iconParams);

            TextView title = new TextView(parent.getContext());
            title.setTextSize(21);
            title.setMaxLines(1);
            title.setEllipsize(TextUtils.TruncateAt.END);
            item.addView(title);

            return new Holder(item, icon, title);
        }

        /** Cabecera de cuenta: avatar 56dp + nombre y correo; tocarla abre el diálogo de cuenta. */
        private HeaderHolder createHeader(ViewGroup parent) {
            LinearLayout item = new LinearLayout(parent.getContext());
            item.setOrientation(LinearLayout.HORIZONTAL);
            item.setGravity(Gravity.CENTER_VERTICAL);
            item.setPadding(dp(16), dp(18), dp(16), dp(18));
            item.setBackgroundResource(selectableBackground());
            item.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            ImageView avatar = new ImageView(parent.getContext());
            LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(dp(56), dp(56));
            ap.setMarginEnd(dp(22));
            item.addView(avatar, ap);

            LinearLayout texts = new LinearLayout(parent.getContext());
            texts.setOrientation(LinearLayout.VERTICAL);
            TextView name = new TextView(parent.getContext());
            name.setTextSize(20);
            name.setTextColor(NAV_TEXT);
            name.setTypeface(null, Typeface.BOLD);
            name.setMaxLines(1);
            name.setEllipsize(TextUtils.TruncateAt.END);
            texts.addView(name);
            TextView email = new TextView(parent.getContext());
            email.setTextSize(17);
            email.setTextColor(NAV_TEXT_DIM);
            email.setMaxLines(1);
            email.setEllipsize(TextUtils.TruncateAt.END);
            texts.addView(email);
            item.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            item.setOnClickListener(v -> openAccountDialog());
            return new HeaderHolder(item, avatar, name, email);
        }

        @Override
        public void onBindViewHolder(@NonNull RecyclerView.ViewHolder viewHolder, int position) {
            if (viewHolder instanceof HeaderHolder) {
                bindHeader((HeaderHolder) viewHolder);
                return;
            }

            Holder holder = (Holder) viewHolder;
            if (getItemViewType(position) == TYPE_UPDATE) {
                bindUpdate(holder);
                return;
            }
            final BrowseSection section = mDrawerSections.get(position - offset());
            boolean selected = section.getId() == mSelectedSectionId;

            holder.title.setText(sectionTitle(section));
            holder.title.setTextColor(navColor(selected));
            holder.title.setTypeface(null, selected ? Typeface.BOLD : Typeface.NORMAL);
            holder.itemView.setBackgroundColor(selected ? androidx.core.content.ContextCompat.getColor(requireContext(), R.color.nav_selected_bg) : 0);
            boolean avatar = section.getResId() <= 0;
            LinearLayout.LayoutParams ip = (LinearLayout.LayoutParams) holder.icon.getLayoutParams();
            ip.width = ip.height = dp(avatar ? 46 : 40);
            ip.setMarginEnd(dp(avatar ? 26 : 32)); // el texto queda alineado con ambos tamaños
            holder.icon.setLayoutParams(ip);
            loadSectionIcon(holder.icon, section, 46);
            tintIcon(holder.icon, section, navColor(selected));
            holder.itemView.setOnClickListener(v -> onSectionTapped(section.getId()));
        }

        /** Misma fila que una sección (74dp, icono 40dp, texto 21sp), con icono y texto celestes. */
        private void bindUpdate(Holder holder) {
            UpdateChecker.Offer offer = UpdateChecker.offer();
            if (offer == null) {
                return;
            }
            final int accent = 0xFF3EA6FF;
            holder.title.setText(getString(R.string.mobile_update_drawer_short));
            holder.title.setTextColor(accent);
            holder.title.setTypeface(null, Typeface.NORMAL);
            holder.itemView.setBackgroundColor(0);
            LinearLayout.LayoutParams ip = (LinearLayout.LayoutParams) holder.icon.getLayoutParams();
            ip.width = ip.height = dp(40);
            ip.setMarginEnd(dp(32));
            holder.icon.setLayoutParams(ip);
            Glide.with(holder.icon).clear(holder.icon);
            holder.icon.setImageResource(R.drawable.ic_system_update);
            holder.icon.setColorFilter(accent);
            holder.itemView.setOnClickListener(v -> {
                if (mDrawer != null) {
                    mDrawer.closeDrawer(GravityCompat.START);
                }
                showUpdate();
            });
        }

        private void bindHeader(HeaderHolder h) {
            Account account = mAccount;
            if (account == null) {
                return;
            }

            h.name.setText(account.getName());
            String email = account.getEmail();
            h.email.setText(email);
            h.email.setVisibility(TextUtils.isEmpty(email) ? View.GONE : View.VISIBLE);

            if (TextUtils.isEmpty(account.getAvatarImageUrl())) {
                Glide.with(h.avatar).clear(h.avatar);
                h.avatar.setImageResource(R.drawable.ic_account);
            } else {
                Glide.with(h.avatar)
                        .load(account.getAvatarImageUrl())
                        .override(dp(56), dp(56))
                        .circleCrop()
                        .diskCacheStrategy(DiskCacheStrategy.ALL)
                        .into(h.avatar);
            }
        }

        @Override
        public void onViewRecycled(@NonNull RecyclerView.ViewHolder holder) {
            super.onViewRecycled(holder);
            if (holder instanceof Holder) {
                Glide.with(((Holder) holder).icon).clear(((Holder) holder).icon);
            } else if (holder instanceof HeaderHolder) {
                Glide.with(((HeaderHolder) holder).avatar).clear(((HeaderHolder) holder).avatar);
            }
        }

        @Override
        public int getItemCount() {
            return mDrawerSections.size() + offset();
        }
    }

    private void onVideoClicked(Video video) {
        Log.d(TAG, "click video id=" + video.videoId);
        // Lista o mix: sin video, o con video pero con insignia «Mix» y sin duración (los mixes de Música traen el primer
        // tema y la lista; sin esto el presenter abre ese tema suelto). Las canciones sueltas tienen duración y no son mix.
        final boolean isList = video.hasPlaylist() && (!video.hasVideo() || video.isMix());
        // Lo decide la sección, no el contenido: todo lo de Música suena como música (también «Tus listas» y videos
        // colados); las listas de otras secciones van al reproductor de video
        PlaybackFragment.sOpenedFromMusic = mSelectedSectionId == MediaGroup.TYPE_MUSIC;
        PlaybackFragment.sOriginFresh = true;
        if (isList && PlaybackFragment.sOpenedFromMusic && video.hasVideo()) {
            // Mix de Música: pantalla de lista (ChannelUploadsFragment) en modo música, no el primer tema suelto
            ChannelUploadsPresenter.instance(requireContext()).openChannel(video);
            return;
        }
        if (PlaybackFragment.sOpenedFromMusic && !isList) {
            PlaybackFragment.applyMusicMix(video);
        }
        if (mBrowsePresenter != null) {
            mBrowsePresenter.onVideoItemClicked(video);
        }
    }

    /** Fila de Música: título + carrusel horizontal que comparte el pool de vistas con las demás filas. */
    private class MusicRowAdapter extends RecyclerView.Adapter<MusicRowAdapter.Holder> {
        class Holder extends RecyclerView.ViewHolder {
            final TextView title;
            final RecyclerView list;
            final CardAdapter cards = new CardAdapter();
            MusicRow row;
            int shown; // tarjetas ya avisadas al carrusel

            Holder(View view) {
                super(view);
                title = view.findViewById(R.id.music_row_title);
                list = view.findViewById(R.id.music_row_list);
                LinearLayoutManager lm = new LinearLayoutManager(view.getContext(), LinearLayoutManager.HORIZONTAL, false);
                lm.setInitialPrefetchItemCount(4);
                list.setLayoutManager(lm);
                list.setRecycledViewPool(mCardPool);
                list.setAdapter(cards);
            }
        }

        @NonNull
        @Override
        public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            return new Holder(LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.item_music_row, parent, false));
        }

        @Override
        public void onBindViewHolder(@NonNull Holder holder, int position) {
            MusicRow row = mMusicRows.get(position);
            holder.title.setText(row.title);
            holder.title.setVisibility(TextUtils.isEmpty(row.title) ? View.GONE : View.VISIBLE);

            // Misma fila con más tarjetas (continuación): se conserva el desplazamiento del carrusel
            boolean sameRow = holder.row == row;
            holder.row = row;
            holder.cards.videos = row.videos;
            holder.cards.userLists = row.groupId == Integer.MIN_VALUE;
            holder.cards.notifyDataSetChanged();
            holder.shown = row.videos.size();
            if (!sameRow) {
                holder.list.scrollToPosition(0);
            }
        }

        @Override
        public void onBindViewHolder(@NonNull Holder holder, int position, @NonNull List<Object> payloads) {
            // Solo llegaron tarjetas a la misma fila: se avisa el rango nuevo y no se toca el desplazamiento
            if (payloads.contains(PAYLOAD_MORE_CARDS) && position < mMusicRows.size()
                    && holder.row == mMusicRows.get(position)) {
                int size = holder.row.videos.size(); // misma lista que usa holder.cards, ya crecida
                if (size > holder.shown) {
                    holder.cards.notifyItemRangeInserted(holder.shown, size - holder.shown);
                    holder.shown = size;
                }
                return;
            }
            onBindViewHolder(holder, position);
        }

        @Override
        public int getItemCount() {
            return mMusicRows.size();
        }
    }

    private class CardAdapter extends RecyclerView.Adapter<CardAdapter.Holder> {
        // Tarjeta cuadrada de ~37 % del ancho: se ven 2 y media, la tercera cortada. Se calcula una vez.
        private final int mCardSize = Math.round(getResources().getDisplayMetrics().widthPixels * 0.37f);
        private final int mGap = Math.round(getResources().getDisplayMetrics().density * 10);
        private final float mRadius = getResources().getDisplayMetrics().density * 8;
        List<Video> videos = new ArrayList<>();
        boolean userLists; // true en la fila «Tus listas»

        class Holder extends RecyclerView.ViewHolder {
            final ImageView thumb;
            final TextView title;
            final TextView subtitle;

            Holder(View view) {
                super(view);
                thumb = view.findViewById(R.id.music_card_thumb);
                title = view.findViewById(R.id.music_card_title);
                subtitle = view.findViewById(R.id.music_card_subtitle);
            }
        }

        @NonNull
        @Override
        public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View view = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_music_card, parent, false);
            RecyclerView.LayoutParams lp = new RecyclerView.LayoutParams(mCardSize, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMarginEnd(mGap);
            view.setLayoutParams(lp);
            Holder holder = new Holder(view);
            holder.thumb.getLayoutParams().height = mCardSize;
            // Esquinas redondeadas también sobre la imagen cargada
            holder.thumb.setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View v, Outline outline) {
                    outline.setRoundRect(0, 0, v.getWidth(), v.getHeight(), mRadius);
                }
            });
            holder.thumb.setClipToOutline(true);
            return holder;
        }

        @Override
        public void onBindViewHolder(@NonNull Holder holder, int position) {
            final Video video = videos.get(position);

            holder.title.setText(video.getTitle());
            holder.subtitle.setText(video.getSecondTitle());

            Glide.with(holder.thumb)
                    .load(video.getCardImageUrl())
                    .override(mCardSize, mCardSize)
                    .centerCrop()
                    .diskCacheStrategy(DiskCacheStrategy.ALL)
                    .into(holder.thumb);

            holder.itemView.setOnClickListener(v -> onVideoClicked(video));
            holder.itemView.setOnLongClickListener(v -> {
                if (mBrowsePresenter == null) {
                    return false;
                }
                onItemMenu(video, userLists);
                return true;
            });
        }

        @Override
        public int getItemCount() {
            return videos.size();
        }
    }

    private class VideoAdapter extends RecyclerView.Adapter<VideoCardBinder.Holder> {
        // Tamaño de la miniatura para Glide: ancho de pantalla, 16:9. Se calcula una vez.
        private final int mThumbWidth = getResources().getDisplayMetrics().widthPixels;
        private final int mThumbHeight = mThumbWidth * 9 / 16;

        @NonNull
        @Override
        public VideoCardBinder.Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            return new VideoCardBinder.Holder(LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.item_video_card, parent, false));
        }

        @Override
        public void onBindViewHolder(@NonNull VideoCardBinder.Holder holder, int position) {
            final Video video = mVideos.get(position);

            // Botón de tres puntos: mismo menú que el toque largo
            VideoCardBinder.bind(holder, video, mThumbWidth, mThumbHeight,
                    () -> onItemMenu(video, mSelectedSectionId == MediaGroup.TYPE_USER_PLAYLISTS));

            holder.itemView.setOnClickListener(v -> onVideoClicked(video));

            // Menú del video (igual que el clic largo en TV)
            holder.itemView.setOnLongClickListener(v -> {
                if (mBrowsePresenter == null) {
                    return false;
                }

                onItemMenu(video, mSelectedSectionId == MediaGroup.TYPE_USER_PLAYLISTS);
                return true;
            });
        }

        @Override
        public void onViewRecycled(@NonNull VideoCardBinder.Holder holder) {
            VideoCardBinder.recycle(holder);
        }

        @Override
        public int getItemCount() {
            return mVideos.size();
        }
    }
}
