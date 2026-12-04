package com.liskovsoft.smartyoutubetv2.mobile;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.palette.graphics.Palette;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;
import com.bumptech.glide.RequestBuilder;
import com.bumptech.glide.load.DataSource;
import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.bumptech.glide.load.engine.GlideException;
import com.bumptech.glide.request.RequestListener;
import com.bumptech.glide.request.target.Target;
import com.google.android.exoplayer2.Player;
import com.google.android.exoplayer2.ui.PlayerControlView;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.manager.PlayerConstants;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.manager.PlayerUI;
import com.liskovsoft.smartyoutubetv2.common.prefs.PlayerData;

import java.util.ArrayList;
import java.util.List;

/**
 * Pantalla del modo Canción (solo audio con carátula) en vertical, estilo app de música.
 * Se infla la primera vez que se necesita y vive encima de la pantalla normal del reproductor, que sigue detrás
 * con el renderer de video apagado. Nada se actualiza por cuadro: la barra de tiempo es un PlayerControlView
 * (se actualiza solo mientras tiene player) y el color de fondo se calcula una vez por carátula en segundo plano.
 */
final class SongController {
    interface Host {
        void onBack();

        /** Segmento del selector: true = Canción (carátula), false = Video. */
        void onModeSelected(boolean audio);

        /** Mueve la PlayerView al hueco del video (null: la devuelve a su sitio de siempre) sin recrear el player. */
        void moveVideoTo(@Nullable ViewGroup slot);

        /** Pulsó me gusta / no me gusta: R.id.action_thumbs_up o action_thumbs_down. */
        void onThumb(int buttonId);

        void onPrevious();

        void onNext();

        /** Video elegido en la hoja: sigue el mismo camino que los recomendados de la lista normal. */
        void onVideoClicked(Video video);

        /** Menú del video de la hoja (el mismo de las sugerencias de la lista normal). */
        void onVideoLongClicked(Video video);

        /** Lista de la pestaña «Siguientes». */
        Sheet getNextSongs();

        int getButtonState(int buttonId);

        @Nullable Video getVideo();

        @Nullable String getTitle();

        @Nullable String getCoverUrl();

        @Nullable String getCoverFallbackUrl();
    }

    /**
     * Contenido de la hoja: filas en orden; current = fila de la canción en curso (-1 si no se ve);
     * queueStart/queueCount = filas de la cola del usuario intercaladas tras la actual (no cuentan en la numeración).
     */
    static final class Sheet {
        final List<Video> items;
        final int current;
        final int queueStart;
        final int queueCount;

        Sheet(List<Video> items, int current, int queueStart, int queueCount) {
            this.items = items;
            this.current = current;
            this.queueStart = queueStart;
            this.queueCount = queueCount;
        }
    }

    private static final int TOP_FALLBACK = 0xFF2A2A2A;
    private static final int BOTTOM_FALLBACK = 0xFF121212;
    private static final int ACTIVE = 0xFFFFFFFF;
    private static final int INACTIVE = 0x80FFFFFF;

    private final Activity mActivity;
    // Raíz del reproductor (la capa va encima de su contenido)
    private final ViewGroup mParent;
    private final Host mHost;

    private View mRoot;
    private TextView mModeMusic;
    private TextView mModeVideo;
    private ImageView mCover;
    private ViewGroup mVideoSlot;
    // Video cuya carátula está cargada: la pantalla sigue viva entre videos de la misma sesión de Música
    private String mCoverVideoId;
    private TextView mTitle;
    private TextView mArtist;
    private ImageButton mLike;
    private ImageButton mDislike;
    private ImageButton mShuffle;
    private ImageButton mRepeat;
    private PlayerControlView mControls;
    private TextView mTabNext;
    private View mSheet;
    private TextView mSheetTitle;
    private TextView mSheetEmpty;
    private RecyclerView mSheetList;
    private final SheetAdapter mSheetAdapter = new SheetAdapter();
    // Hoja de «Siguientes» abierta
    private boolean mSheetOpen;
    // Invalida el resultado de Palette de una carátula anterior
    private int mCoverToken;

    SongController(Activity activity, ViewGroup parent, Host host) {
        mActivity = activity;
        mParent = parent;
        mHost = host;
    }

    // ---- Ciclo ----

    /** Pinta el selector «Canción | Video»: el segmento activo claro con texto oscuro. Lo usan la píldora del reproductor y la de esta pantalla. */
    static void paintModeSwitch(TextView music, TextView video, boolean songMode) {
        music.setBackgroundResource(songMode ? R.drawable.bg_mode_segment : 0);
        video.setBackgroundResource(songMode ? 0 : R.drawable.bg_mode_segment);
        music.setTextColor(songMode ? 0xFF0F0F0F : 0xFFFFFFFF);
        video.setTextColor(songMode ? 0xFFFFFFFF : 0xFF0F0F0F);
    }

    /** Los canales de música automáticos se llaman «Artista - Topic»: solo al mostrar se quita el sufijo. */
    private static String withoutTopic(String text) {
        return text.replace(" - Topic", "");
    }

    boolean isShown() {
        return mRoot != null && mRoot.getVisibility() == View.VISIBLE;
    }

    /** audio = modo Canción (carátula); si no, modo Video (el video ocupa el lugar de la carátula). */
    void show(Player player, boolean audio) {
        ensureInflated();

        if (!isShown()) {
            mRoot.setVisibility(View.VISIBLE);
            applyBackground(TOP_FALLBACK, BOTTOM_FALLBACK);
        }

        // El color y la carátula se calculan una vez por video, en cualquiera de los dos modos
        Video video = mHost.getVideo();
        String id = video != null ? video.videoId : null;
        if (id == null || !id.equals(mCoverVideoId)) {
            mCoverVideoId = id;
            applyBackground(TOP_FALLBACK, BOTTOM_FALLBACK);
            loadCover();
        }

        mHost.moveVideoTo(mVideoSlot);
        mCover.setVisibility(audio ? View.VISIBLE : View.GONE);
        mVideoSlot.setVisibility(audio ? View.GONE : View.VISIBLE);
        paintModeSwitch(mModeMusic, mModeVideo, audio);

        mControls.setPlayer(player);
        mControls.show();
        updateInfo();
        updateThumbs();
        updatePlaybackModes();
    }

    /** Suelta el player (se está liberando): sin player el controlador deja de actualizar la barra. */
    void detachPlayer() {
        if (mControls != null) {
            mControls.setPlayer(null);
        }
    }

    void hide() {
        if (!isShown()) {
            return;
        }

        closeSheet();
        mControls.setPlayer(null);
        mCoverToken++;
        mCoverVideoId = null;
        Glide.with(mCover).clear(mCover);
        mHost.moveVideoTo(null);
        mRoot.setVisibility(View.GONE);
    }

    /**
     * Borde inferior (coordenadas de pantalla) de la zona desde la que se puede arrastrar el reproductor hacia abajo:
     * cabecera + carátula. -1 si no se puede (hoja Siguientes abierta o pantalla no visible).
     */
    int dragZoneBottom() {
        if (!isShown() || mSheetOpen) {
            return -1;
        }
        View box = mRoot.findViewById(R.id.song_cover_box);
        int[] loc = new int[2];
        box.getLocationOnScreen(loc);
        return loc[1] + box.getHeight();
    }

    /** Atrás con la hoja abierta solo la cierra. */
    boolean handleBack() {
        if (isShown() && mSheetOpen) {
            closeSheet();
            return true;
        }
        return false;
    }

    // ---- Datos ----

    void updateInfo() {
        if (!isShown()) {
            return;
        }

        Video video = mHost.getVideo();
        String title = video != null ? video.getTitle() : null;
        if (TextUtils.isEmpty(title) || "null".equals(title)) {
            title = mHost.getTitle();
        }
        mTitle.setText(title);
        String artist = video != null ? video.author : null;
        mArtist.setText(TextUtils.isEmpty(artist) || "null".equals(artist) ? null : withoutTopic(artist));
    }

    void updateThumbs() {
        if (!isShown()) {
            return;
        }

        boolean like = mHost.getButtonState(R.id.action_thumbs_up) == PlayerUI.BUTTON_ON;
        boolean dislike = mHost.getButtonState(R.id.action_thumbs_down) == PlayerUI.BUTTON_ON;
        mLike.setImageResource(like ? R.drawable.ic_thumb_up : R.drawable.ic_thumb_up_outline);
        mDislike.setImageResource(dislike ? R.drawable.ic_thumb_up : R.drawable.ic_thumb_up_outline);
    }

    /**
     * Aleatorio = PLAYBACK_MODE_SHUFFLE. Repetir cicla sin repetir (LIST: sigue la lista y para al final)
     * → repetir lista (ALL: sigue indefinidamente) → repetir una (ONE).
     */
    private void updatePlaybackModes() {
        int mode = PlayerData.instance(mActivity).getPlaybackMode();
        boolean shuffle = mode == PlayerConstants.PLAYBACK_MODE_SHUFFLE;
        boolean repeat = mode == PlayerConstants.PLAYBACK_MODE_ALL || mode == PlayerConstants.PLAYBACK_MODE_ONE;
        mShuffle.setColorFilter(shuffle ? ACTIVE : INACTIVE);
        mShuffle.setBackgroundResource(shuffle ? R.drawable.bg_toggle_active : 0);
        mRepeat.setImageResource(mode == PlayerConstants.PLAYBACK_MODE_ONE ? R.drawable.ic_repeat_one : R.drawable.ic_repeat);
        mRepeat.setColorFilter(repeat ? ACTIVE : INACTIVE);
        mRepeat.setBackgroundResource(repeat ? R.drawable.bg_toggle_active : 0);
    }

    private void onShuffleClicked() {
        PlayerData data = PlayerData.instance(mActivity);
        data.setPlaybackMode(data.getPlaybackMode() == PlayerConstants.PLAYBACK_MODE_SHUFFLE
                ? PlayerConstants.PLAYBACK_MODE_ALL : PlayerConstants.PLAYBACK_MODE_SHUFFLE);
        updatePlaybackModes();
    }

    private void onRepeatClicked() {
        PlayerData data = PlayerData.instance(mActivity);
        int mode = data.getPlaybackMode();
        int next;
        if (mode == PlayerConstants.PLAYBACK_MODE_ALL) {
            next = PlayerConstants.PLAYBACK_MODE_ONE;
        } else if (mode == PlayerConstants.PLAYBACK_MODE_ONE) {
            next = PlayerConstants.PLAYBACK_MODE_LIST;
        } else {
            next = PlayerConstants.PLAYBACK_MODE_ALL;
        }
        data.setPlaybackMode(next);
        updatePlaybackModes();
    }

    // ---- Carátula y color ----

    private void loadCover() {
        String url = mHost.getCoverUrl();
        String fallback = mHost.getCoverFallbackUrl();
        if (url == null) {
            url = fallback;
        }
        if (url == null) {
            return;
        }

        final int token = ++mCoverToken;
        RequestListener<Bitmap> listener = new RequestListener<Bitmap>() {
            @Override
            public boolean onLoadFailed(@Nullable GlideException e, Object model, Target<Bitmap> target, boolean isFirstResource) {
                return false;
            }

            @Override
            public boolean onResourceReady(Bitmap resource, Object model, Target<Bitmap> target, DataSource dataSource, boolean isFirstResource) {
                // Copia pequeña: Palette trabaja en segundo plano y Glide puede reciclar el bitmap original
                Bitmap small = Bitmap.createScaledBitmap(resource, 48, 48, true);
                Palette.from(small).generate(palette -> {
                    if (token == mCoverToken && palette != null && isShown()) {
                        applyPalette(palette);
                    }
                });
                return false;
            }
        };

        RequestBuilder<Bitmap> request = Glide.with(mCover).asBitmap().load(url).listener(listener);
        if (fallback != null && !fallback.equals(url)) {
            request = request.error(Glide.with(mCover).asBitmap().load(fallback).listener(listener));
        }
        // override: la vista puede estar oculta (modo Video) y sin tamaño, y aun así hace falta el bitmap para el color
        request.diskCacheStrategy(DiskCacheStrategy.ALL).override(512, 512).centerCrop().into(mCover);
    }

    /** Color vibrante/dominante oscurecido para que el texto blanco se lea; abajo, aún más oscuro. */
    private void applyPalette(Palette palette) {
        Palette.Swatch swatch = palette.getDarkVibrantSwatch();
        if (swatch == null) swatch = palette.getVibrantSwatch();
        if (swatch == null) swatch = palette.getDominantSwatch();
        if (swatch == null) swatch = palette.getMutedSwatch();
        if (swatch == null) {
            return;
        }

        float[] hsv = new float[3];
        Color.colorToHSV(swatch.getRgb(), hsv);
        hsv[1] = Math.min(hsv[1], 0.8f);
        hsv[2] = Math.min(hsv[2], 0.40f);
        int top = Color.HSVToColor(hsv);
        hsv[2] = hsv[2] * 0.4f;
        applyBackground(top, Color.HSVToColor(hsv));
    }

    private void applyBackground(int top, int bottom) {
        mRoot.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{top, bottom}));
    }

    // ---- Hoja inferior ----

    private void openSheet() {
        if (mSheetOpen) {
            closeSheet();
            return;
        }

        mSheetOpen = true;
        Sheet sheet = mHost.getNextSongs();
        List<Video> items = sheet.items;
        mSheetAdapter.set(sheet);
        mSheetEmpty.setText(R.string.song_queue_empty);
        mSheetEmpty.setVisibility(items.isEmpty() ? View.VISIBLE : View.GONE);
        mSheetList.setVisibility(items.isEmpty() ? View.GONE : View.VISIBLE);
        // La canción en curso queda arriba; sin lista completa (radio) se empieza por el principio
        ((LinearLayoutManager) mSheetList.getLayoutManager()).scrollToPositionWithOffset(Math.max(sheet.current, 0), 0);
        mSheet.setVisibility(View.VISIBLE);
        paintTabs();
    }

    /** Con la hoja abierta, vuelve a pedir la lista (llegaron canciones); el scroll no se mueve. Solo al llegar una página. */
    void refreshSheet() {
        if (!mSheetOpen) {
            return;
        }
        Sheet sheet = mHost.getNextSongs();
        mSheetAdapter.update(sheet);
        boolean empty = sheet.items.isEmpty();
        mSheetEmpty.setVisibility(empty ? View.VISIBLE : View.GONE);
        mSheetList.setVisibility(empty ? View.GONE : View.VISIBLE);
    }

    private void closeSheet() {
        if (!mSheetOpen) {
            return;
        }

        mSheetOpen = false;
        mSheet.setVisibility(View.GONE);
        mSheetAdapter.set(null); // suelta las imágenes pedidas
        paintTabs();
    }

    private void paintTabs() {
        mTabNext.setTextColor(mSheetOpen ? ACTIVE : 0xB3FFFFFF);
    }

    // ---- Vistas ----

    private void ensureInflated() {
        if (mRoot != null) {
            return;
        }

        mRoot = LayoutInflater.from(mActivity).inflate(R.layout.view_song, mParent, false);
        mParent.addView(mRoot);

        mCover = mRoot.findViewById(R.id.song_cover);
        mVideoSlot = mRoot.findViewById(R.id.song_video_slot);
        mTitle = mRoot.findViewById(R.id.song_title);
        mArtist = mRoot.findViewById(R.id.song_artist);
        mLike = mRoot.findViewById(R.id.song_like);
        mDislike = mRoot.findViewById(R.id.song_dislike);
        mControls = mRoot.findViewById(R.id.song_controls);
        mShuffle = mControls.findViewById(R.id.song_shuffle);
        mRepeat = mControls.findViewById(R.id.song_repeat);
        mTabNext = mRoot.findViewById(R.id.song_tab_next);
        mSheet = mRoot.findViewById(R.id.song_sheet);
        mSheetTitle = mRoot.findViewById(R.id.song_sheet_title);
        mSheetEmpty = mRoot.findViewById(R.id.song_sheet_empty);
        mSheetList = mRoot.findViewById(R.id.song_sheet_list);
        mSheetTitle.setText(R.string.song_tab_next);

        // Carátula cuadrada con esquinas redondeadas, de ancho = caja - márgenes de 24dp (o el alto si es menor)
        final float density = mActivity.getResources().getDisplayMetrics().density;
        final int margin = (int) (24 * density);
        final float radius = 12 * density;
        mCover.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), radius);
            }
        });
        mCover.setClipToOutline(true);
        View box = mRoot.findViewById(R.id.song_cover_box);
        box.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            int width = Math.max(0, (r - l) - 2 * margin);
            int size = Math.max(0, Math.min(width, (b - t) - margin));
            ViewGroup.LayoutParams lp = mCover.getLayoutParams();
            if (lp.width != size || lp.height != size) {
                lp.width = size;
                lp.height = size;
                mCover.setLayoutParams(lp); // se pide dentro del diseño: se aplica en la pasada siguiente
            }
            // El video va en el mismo lugar, mismo ancho y 16:9 (la PlayerView ajusta la proporción real con bandas negras)
            ViewGroup.MarginLayoutParams vp = (ViewGroup.MarginLayoutParams) mVideoSlot.getLayoutParams();
            int height = Math.min(width * 9 / 16, (b - t) - margin);
            if (vp.width != width || vp.height != height || vp.leftMargin != margin) {
                vp.width = width;
                vp.height = height;
                vp.leftMargin = margin;
                vp.rightMargin = margin;
                mVideoSlot.setLayoutParams(vp);
            }
        });

        mRoot.findViewById(R.id.song_back).setOnClickListener(v -> mHost.onBack());
        mModeMusic = mRoot.findViewById(R.id.mode_music);
        mModeVideo = mRoot.findViewById(R.id.mode_video);
        mModeMusic.setOnClickListener(v -> mHost.onModeSelected(true));
        mModeVideo.setOnClickListener(v -> mHost.onModeSelected(false));
        mLike.setOnClickListener(v -> mHost.onThumb(R.id.action_thumbs_up));
        mDislike.setOnClickListener(v -> mHost.onThumb(R.id.action_thumbs_down));
        mShuffle.setOnClickListener(v -> onShuffleClicked());
        mRepeat.setOnClickListener(v -> onRepeatClicked());
        mControls.findViewById(R.id.song_prev).setOnClickListener(v -> mHost.onPrevious());
        mControls.findViewById(R.id.song_next).setOnClickListener(v -> mHost.onNext());
        mTabNext.setOnClickListener(v -> openSheet());
        mRoot.findViewById(R.id.song_sheet_close).setOnClickListener(v -> closeSheet());

        // Alto de la hoja: 60% de la pantalla
        mSheet.getLayoutParams().height = (int) (mActivity.getResources().getDisplayMetrics().heightPixels * 0.6f);

        mSheetList.setLayoutManager(new LinearLayoutManager(mActivity));
        mSheetList.setAdapter(mSheetAdapter);
    }

    private final class SheetAdapter extends RecyclerView.Adapter<SongRow.Holder> {
        private final List<Video> mItems = new ArrayList<>();
        private int mCurrent = -1;
        private int mQueueStart;
        private int mQueueCount;

        /**
         * Actualiza con la hoja abierta: si solo se agregaron filas al final (llegó una página) o cambió la fila
         * marcada, notifica solo eso en vez de recargar todo. Cualquier otro cambio recarga entera.
         */
        void update(Sheet sheet) {
            int old = mItems.size();
            boolean append = sheet.items.size() >= old && sheet.queueStart == mQueueStart && sheet.queueCount == mQueueCount;
            for (int i = 0; append && i < old; i++) {
                append = mItems.get(i) == sheet.items.get(i);
            }
            if (!append) {
                set(sheet);
                return;
            }
            int oldCurrent = mCurrent;
            mCurrent = sheet.current;
            for (int i = old; i < sheet.items.size(); i++) {
                mItems.add(sheet.items.get(i));
            }
            if (sheet.items.size() > old) {
                notifyItemRangeInserted(old, sheet.items.size() - old);
            }
            if (oldCurrent != mCurrent) {
                if (oldCurrent >= 0 && oldCurrent < old) {
                    notifyItemChanged(oldCurrent);
                }
                if (mCurrent >= 0 && mCurrent < old) {
                    notifyItemChanged(mCurrent);
                }
            }
        }

        /** null vacía la lista. */
        void set(@Nullable Sheet sheet) {
            mItems.clear();
            if (sheet != null) {
                mItems.addAll(sheet.items);
            }
            mCurrent = sheet == null ? -1 : sheet.current;
            mQueueStart = sheet == null ? 0 : sheet.queueStart;
            mQueueCount = sheet == null ? 0 : sheet.queueCount;
            notifyDataSetChanged();
        }

        private final SongRow.Listener mRowListener = new SongRow.Listener() {
            @Override
            public void onClick(Video video) {
                closeSheet();
                mHost.onVideoClicked(video);
            }

            @Override
            public void onMore(Video video) {
                mHost.onVideoLongClicked(video);
            }
        };

        @NonNull
        @Override
        public SongRow.Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            return SongRow.create(parent);
        }

        @Override
        public void onBindViewHolder(@NonNull SongRow.Holder holder, int position) {
            boolean queued = mQueueCount > 0 && position >= mQueueStart && position < mQueueStart + mQueueCount;
            // Número real en la lista: las filas de la cola no cuentan; ellas llevan «+»
            String label = queued ? "+" : String.valueOf(position + 1 - (mQueueCount > 0 && position >= mQueueStart + mQueueCount ? mQueueCount : 0));
            SongRow.bind(holder, mItems.get(position), label, position == mCurrent, mRowListener);
        }

        @Override
        public int getItemCount() {
            return mItems.size();
        }
    }
}
