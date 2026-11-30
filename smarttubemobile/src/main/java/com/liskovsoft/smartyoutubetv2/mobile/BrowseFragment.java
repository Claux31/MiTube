package com.liskovsoft.smartyoutubetv2.mobile;

import android.graphics.Typeface;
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
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.engine.DiskCacheStrategy;

import com.liskovsoft.smartyoutubetv2.common.app.models.data.BrowseSection;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.SettingsGroup;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.VideoGroup;
import com.liskovsoft.smartyoutubetv2.common.app.models.errors.ErrorFragmentData;
import com.liskovsoft.mediaserviceinterfaces.data.MediaGroup;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.BrowsePresenter;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.settings.AccountSettingsPresenter;
import com.liskovsoft.smartyoutubetv2.common.app.views.BrowseView;

import java.util.ArrayList;
import java.util.List;

/**
 * Implementación móvil de BrowseView. Equivale a BrowseFragment (TV).<br/>
 * Barra de secciones arriba + lista vertical de videos (solo texto por ahora, sin miniaturas).<br/>
 * Primera versión: todos los grupos de una sección se muestran en una sola lista.
 */
public class BrowseFragment extends Fragment implements BrowseView {
    private static final String TAG = BrowseFragment.class.getSimpleName();
    private static final int THUMB_WIDTH_DP = 160;
    private static final int THUMB_HEIGHT_DP = 90;
    private BrowsePresenter mBrowsePresenter;
    private final List<BrowseSection> mSections = new ArrayList<>();
    private final List<Video> mVideos = new ArrayList<>();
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
    private RecyclerView mDrawerList;
    private OnBackPressedCallback mBackCallback;
    // Ids de las secciones de la barra inferior, en su orden. El resto va al menú lateral.
    private static final int[] BOTTOM_BAR_IDS = {
            MediaGroup.TYPE_HOME, MediaGroup.TYPE_SHORTS, MediaGroup.TYPE_SUBSCRIPTIONS, MediaGroup.TYPE_HISTORY};
    private static final int NAV_TEXT = 0xFFFFFFFF;
    private static final int NAV_TEXT_DIM = 0xFFAAAAAA;
    private final List<BrowseSection> mBarSections = new ArrayList<>();
    private final List<BrowseSection> mDrawerSections = new ArrayList<>();
    private boolean mNavRebuildPosted;
    private RecyclerView mVideoList;
    private ProgressBar mProgress;
    private View mErrorView;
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
        mDrawerList = root.findViewById(R.id.drawer_list);
        mVideoList = root.findViewById(R.id.video_list);
        mProgress = root.findViewById(R.id.progress);
        mErrorView = root.findViewById(R.id.error_view);
        mErrorMessage = root.findViewById(R.id.error_message);
        mErrorAction = root.findViewById(R.id.error_action);

        mDrawerAdapter = new DrawerAdapter();
        mDrawerList.setLayoutManager(new LinearLayoutManager(requireContext()));
        mDrawerList.setAdapter(mDrawerAdapter);

        root.findViewById(R.id.menu_button).setOnClickListener(v -> mDrawer.openDrawer(GravityCompat.START));
        // Cuenta: el diálogo de ajustes de cuenta de :common (elegir cuenta, iniciar y cerrar sesión)
        root.findViewById(R.id.account_button).setOnClickListener(v ->
                AccountSettingsPresenter.instance(requireActivity()).show());

        // Atrás en la pantalla principal, como la app de YouTube: fuera de Inicio vuelve a Inicio; en Inicio
        // pide confirmar con un segundo atrás. Se registra antes que el del menú para que este tenga prioridad
        // (el último callback activo registrado es el que atiende).
        requireActivity().getOnBackPressedDispatcher().addCallback(getViewLifecycleOwner(), new OnBackPressedCallback(true) {
            private long mLastBackTime;
            private Toast mExitToast;

            @Override
            public void handleOnBackPressed() {
                if (mSelectedSectionId != MediaGroup.TYPE_HOME && indexOfSection(MediaGroup.TYPE_HOME) != -1) {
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

                if (last >= mVideos.size() - 3) {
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

        mLastFocusedSectionId = -1; // la vista nueva tiene que volver a pedir su sección
        mDrawer = null;
        mBottomBar = null;
        mDrawerList = null;
        mBackCallback = null;
        mNavRebuildPosted = false;
        mVideoList = null;
        mProgress = null;
        mErrorView = null;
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

        for (int barId : BOTTOM_BAR_IDS) {
            int index = indexOfSection(barId);
            if (index != -1) {
                mBarSections.add(mSections.get(index));
            }
        }

        for (BrowseSection section : mSections) {
            if (isBottomBarSection(section.getId())
                    || section.getId() == MediaGroup.TYPE_SETTINGS
                    || section.getType() == BrowseSection.TYPE_SETTINGS_GRID) {
                continue;
            }

            mDrawerSections.add(section);
        }

        mBottomBar.removeAllViews();
        for (BrowseSection section : mBarSections) {
            mBottomBar.addView(createBarItem(section));
        }

        mDrawerAdapter.notifyDataSetChanged();
        updateBarSelection();
    }

    private View createBarItem(BrowseSection section) {
        LinearLayout item = new LinearLayout(requireContext());
        item.setOrientation(LinearLayout.VERTICAL);
        item.setGravity(Gravity.CENTER);
        item.setBackgroundResource(selectableBackground());
        item.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));

        ImageView icon = new ImageView(requireContext());
        loadSectionIcon(icon, section);
        item.addView(icon, new LinearLayout.LayoutParams(dp(24), dp(24)));

        TextView title = new TextView(requireContext());
        title.setText(sectionTitle(section));
        title.setTextSize(11);
        title.setMaxLines(1);
        title.setEllipsize(TextUtils.TruncateAt.END);
        title.setGravity(Gravity.CENTER);
        item.addView(title);

        item.setOnClickListener(v -> onSectionTapped(section.getId()));
        return item;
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
    private void loadSectionIcon(ImageView view, BrowseSection section) {
        if (section.getResId() > 0) {
            Glide.with(view).clear(view);
            view.setImageResource(section.getResId());
            view.setVisibility(View.VISIBLE);
        } else if (!TextUtils.isEmpty(section.getIconUrl())) {
            view.setColorFilter(null);
            view.setVisibility(View.VISIBLE);
            Glide.with(view)
                    .load(section.getIconUrl())
                    .override(dp(24), dp(24))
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

    /** Resalta el ítem seleccionado de la barra inferior (blanco) y atenúa el resto (gris). */
    private void updateBarSelection() {
        if (mBottomBar == null) {
            return;
        }

        for (int i = 0; i < mBottomBar.getChildCount() && i < mBarSections.size(); i++) {
            LinearLayout item = (LinearLayout) mBottomBar.getChildAt(i);
            BrowseSection section = mBarSections.get(i);
            boolean selected = section.getId() == mSelectedSectionId;
            int color = selected ? NAV_TEXT : NAV_TEXT_DIM;

            tintIcon((ImageView) item.getChildAt(0), section, color);
            TextView title = (TextView) item.getChildAt(1);
            title.setTextColor(color);
            title.setTypeface(null, selected ? Typeface.BOLD : Typeface.NORMAL);
        }
    }

    /** Toque explícito del usuario en una sección (barra o menú): siempre carga, aunque sea la actual. */
    private void onSectionTapped(int sectionId) {
        if (mDrawer != null) {
            mDrawer.closeDrawer(GravityCompat.START);
        }

        markSelectedSection(sectionId);

        if (mBrowsePresenter != null) {
            mLastFocusedSectionId = sectionId;
            mBrowsePresenter.onSectionFocused(sectionId);
        }
    }

    private void notifyVideos() {
        if (mVideoAdapter != null) {
            mVideoAdapter.notifyDataSetChanged();
        }
    }

    private void markSelectedSection(int sectionId) {
        mSelectedSectionId = sectionId;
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

        // NOTA: no se usa group.getVideos(): lanza NullPointerException si el grupo no tiene lista
        for (int i = 0; i < group.getSize(); i++) {
            Video video = group.get(i);

            if (video == null || video.isContinuation() || mVideos.contains(video) || toAdd.contains(video)) {
                continue;
            }

            toAdd.add(video);
        }

        mVideos.addAll(prepend ? 0 : mVideos.size(), toAdd);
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
                mLastScrollEndVideo = null;
                addVideos(group, false);
                break;
            case VideoGroup.ACTION_APPEND:
                addVideos(group, false);
                break;
            case VideoGroup.ACTION_PREPEND:
                addVideos(group, true);
                break;
            case VideoGroup.ACTION_REMOVE:
                for (int i = 0; i < group.getSize(); i++) {
                    mVideos.remove(group.get(i));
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
            // Sin esto quedaba en pantalla la lista de la pestaña anterior, como si fuera la actual
            mVideos.clear();
            mLastScrollEndVideo = null;
            notifyVideos();

            if (mErrorView == null || mErrorMessage == null || mErrorAction == null) {
                return;
            }

            String message = data != null ? data.getMessage() : null;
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
                mProgress.setVisibility(show ? View.VISIBLE : View.GONE);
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

    private class DrawerAdapter extends RecyclerView.Adapter<DrawerAdapter.Holder> {
        class Holder extends RecyclerView.ViewHolder {
            final ImageView icon;
            final TextView title;

            Holder(View view, ImageView icon, TextView title) {
                super(view);
                this.icon = icon;
                this.title = title;
            }
        }

        @NonNull
        @Override
        public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            LinearLayout item = new LinearLayout(parent.getContext());
            item.setOrientation(LinearLayout.HORIZONTAL);
            item.setGravity(Gravity.CENTER_VERTICAL);
            item.setPadding(dp(16), 0, dp(16), 0);
            item.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)));

            ImageView icon = new ImageView(parent.getContext());
            LinearLayout.LayoutParams iconParams = new LinearLayout.LayoutParams(dp(24), dp(24));
            iconParams.setMarginEnd(dp(20));
            item.addView(icon, iconParams);

            TextView title = new TextView(parent.getContext());
            title.setTextSize(14);
            title.setMaxLines(1);
            title.setEllipsize(TextUtils.TruncateAt.END);
            item.addView(title);

            return new Holder(item, icon, title);
        }

        @Override
        public void onBindViewHolder(@NonNull Holder holder, int position) {
            final BrowseSection section = mDrawerSections.get(position);
            boolean selected = section.getId() == mSelectedSectionId;

            holder.title.setText(sectionTitle(section));
            holder.title.setTextColor(selected ? NAV_TEXT : NAV_TEXT_DIM);
            holder.title.setTypeface(null, selected ? Typeface.BOLD : Typeface.NORMAL);
            holder.itemView.setBackgroundColor(selected ? 0xFF272727 : 0);
            loadSectionIcon(holder.icon, section);
            tintIcon(holder.icon, section, selected ? NAV_TEXT : NAV_TEXT_DIM);
            holder.itemView.setOnClickListener(v -> onSectionTapped(section.getId()));
        }

        @Override
        public void onViewRecycled(@NonNull Holder holder) {
            super.onViewRecycled(holder);
            Glide.with(holder.icon).clear(holder.icon);
        }

        @Override
        public int getItemCount() {
            return mDrawerSections.size();
        }
    }

    private class VideoAdapter extends RecyclerView.Adapter<VideoAdapter.Holder> {
        class Holder extends RecyclerView.ViewHolder {
            final ImageView thumb;
            final TextView title;
            final TextView subtitle;

            Holder(View view, ImageView thumb, TextView title, TextView subtitle) {
                super(view);
                this.thumb = thumb;
                this.title = title;
                this.subtitle = subtitle;
            }
        }

        @NonNull
        @Override
        public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            // Fila: miniatura 16:9 a la izquierda + título y subtítulo a la derecha
            LinearLayout item = new LinearLayout(parent.getContext());
            item.setOrientation(LinearLayout.HORIZONTAL);
            item.setPadding(dp(12), dp(8), dp(12), dp(8));
            item.setLayoutParams(new RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            ImageView thumb = new ImageView(parent.getContext());
            thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
            thumb.setBackgroundColor(0xFF222222); // fondo mientras carga
            item.addView(thumb, new LinearLayout.LayoutParams(dp(THUMB_WIDTH_DP), dp(THUMB_HEIGHT_DP)));

            LinearLayout texts = new LinearLayout(parent.getContext());
            texts.setOrientation(LinearLayout.VERTICAL);
            texts.setPadding(dp(12), 0, 0, 0);
            item.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView title = new TextView(parent.getContext());
            title.setTextSize(15);
            title.setTextColor(NAV_TEXT);
            title.setTypeface(null, Typeface.BOLD);
            title.setMaxLines(3);
            title.setEllipsize(TextUtils.TruncateAt.END);

            TextView subtitle = new TextView(parent.getContext());
            subtitle.setTextSize(12);
            subtitle.setTextColor(NAV_TEXT_DIM);
            subtitle.setMaxLines(2);
            subtitle.setEllipsize(TextUtils.TruncateAt.END);

            texts.addView(title);
            texts.addView(subtitle);

            return new Holder(item, thumb, title, subtitle);
        }

        @Override
        public void onBindViewHolder(@NonNull Holder holder, int position) {
            final Video video = mVideos.get(position);

            holder.title.setText(video.getTitle());
            holder.subtitle.setText(video.getSecondTitle());

            // Igual que VideoCardPresenter (TV): cardImageUrl "siempre funciona".
            // override() baja la imagen al tamaño de la vista para gastar menos memoria.
            Glide.with(holder.thumb)
                    .load(video.cardImageUrl)
                    .override(dp(THUMB_WIDTH_DP), dp(THUMB_HEIGHT_DP))
                    .centerCrop()
                    .diskCacheStrategy(DiskCacheStrategy.ALL)
                    .into(holder.thumb);

            holder.itemView.setOnClickListener(v -> {
                Log.d(TAG, "click video id=" + video.videoId);
                if (mBrowsePresenter != null) {
                    mBrowsePresenter.onVideoItemClicked(video);
                }
            });

            // Menú del video (igual que el clic largo en TV)
            holder.itemView.setOnLongClickListener(v -> {
                if (mBrowsePresenter == null) {
                    return false;
                }

                mBrowsePresenter.onVideoItemLongClicked(video);
                return true;
            });
        }

        @Override
        public void onViewRecycled(@NonNull Holder holder) {
            super.onViewRecycled(holder);
            // Libera la imagen de la fila reciclada (igual que onUnbindViewHolder en TV)
            Glide.with(holder.thumb).clear(holder.thumb);
        }

        @Override
        public int getItemCount() {
            return mVideos.size();
        }
    }
}
