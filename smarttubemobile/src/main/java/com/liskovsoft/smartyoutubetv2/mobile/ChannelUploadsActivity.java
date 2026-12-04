package com.liskovsoft.smartyoutubetv2.mobile;

import android.os.Bundle;
import android.os.SystemClock;
import android.text.TextUtils;
import android.view.View;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.liskovsoft.mediaserviceinterfaces.data.MediaGroup;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.VideoGroup;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.ChannelUploadsPresenter;
import com.liskovsoft.smartyoutubetv2.common.app.views.ChannelUploadsView;

import java.util.ArrayList;
import java.util.List;

/**
 * Pantalla móvil con la lista de videos de una playlist, Mix, álbum o canal.
 * Equivale a ChannelUploadsActivity + ChannelUploadsFragment (TV), sin Leanback.
 */
public class ChannelUploadsActivity extends MobileActivity implements ChannelUploadsView {
    // Última marca de origen consumida y cuándo: una segunda apertura muy seguida (sOriginFresh ya consumido) la reutiliza
    private static boolean sLastFromMusic;
    private static long sLastConsumedAt;
    private static final long REUSE_WINDOW_MS = 1500;
    private ChannelUploadsPresenter mPresenter;
    private final List<Video> mVideos = new ArrayList<>();
    private PlaylistVideoAdapter mAdapter;
    private TextView mTitleView;
    private View mProgress;
    private Video mLastScrollEndVideo;
    private boolean mFirstResume = true;
    private boolean mFromMusic;
    private String mListPlaylistId;
    // Último grupo recibido: trae la clave de la siguiente página (sin clave al terminar la lista)
    private MediaGroup mLastMediaGroup;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        // ¿Se llegó aquí desde la sección Música? Se consume la marca para que no quede colgada
        long now = SystemClock.uptimeMillis();
        if (PlaybackActivity.sOriginFresh) {
            mFromMusic = PlaybackActivity.sOpenedFromMusic;
            sLastFromMusic = mFromMusic;
            sLastConsumedAt = now;
        } else {
            mFromMusic = sLastConsumedAt != 0 && now - sLastConsumedAt < REUSE_WINDOW_MS && sLastFromMusic;
        }
        PlaybackActivity.sOriginFresh = false;

        setContentView(R.layout.activity_channel_uploads);

        mTitleView = findViewById(R.id.uploads_title);
        mProgress = findViewById(R.id.uploads_progress);
        findViewById(R.id.uploads_back).setOnClickListener(v -> finish());

        mPresenter = ChannelUploadsPresenter.instance(this);

        mAdapter = new PlaylistVideoAdapter(mVideos, getResources().getDisplayMetrics().widthPixels, mFromMusic, new PlaylistVideoAdapter.Listener() {
            @Override
            public void onClick(Video video) {
                if (mFromMusic) {
                    // Lista de Música: el tema sale en la playlist, no sola (así «Siguientes» sigue la lista)
                    if (TextUtils.isEmpty(video.playlistId)) {
                        video.playlistId = mListPlaylistId;
                    }
                    if (video.playlistIndex < 0) {
                        int pos = mVideos.indexOf(video);
                        if (pos >= 0) {
                            video.playlistIndex = pos;
                        }
                    }
                    shareSongList(video);
                }
                // Reproductor decide el modo (música/normal) en su próximo setVideo
                PlaybackActivity.sOpenedFromMusic = mFromMusic;
                PlaybackActivity.sOriginFresh = true;
                mPresenter.onVideoItemClicked(video);
            }

            @Override
            public void onLongClick(Video video) {
                mPresenter.onVideoItemLongClicked(video);
            }
        });

        RecyclerView list = findViewById(R.id.uploads_list);
        final LinearLayoutManager layoutManager = new LinearLayoutManager(this);
        list.setLayoutManager(layoutManager);
        list.setAdapter(mAdapter);

        // Paginación: al acercarse al final se avisa al presenter, una vez por cada "último video"
        list.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView recyclerView, int dx, int dy) {
                if (dy <= 0 || mVideos.isEmpty()) {
                    return;
                }

                if (layoutManager.findLastVisibleItemPosition() >= mVideos.size() - 3) {
                    Video lastVideo = mVideos.get(mVideos.size() - 1);

                    if (lastVideo != mLastScrollEndVideo) {
                        mLastScrollEndVideo = lastVideo;
                        mPresenter.onScrollEnd(lastVideo);
                    }
                }
            }
        });

        // Igual que TV: setView en onCreate y onViewInitialized cuando la vista ya está armada
        mPresenter.setView(this);
        mPresenter.onViewInitialized();
    }

    /**
     * Deja al reproductor una copia de la lista que está en pantalla (todas las páginas cargadas): su «Siguientes» y el
     * paso al siguiente tema usan la lista completa. Cada tema lleva playlistId y su posición real, así tocar
     * una fila de la hoja sigue dentro de la lista. Las radios (RD) no son listas finitas: no se comparten.
     * Solo corre al tocar un tema.
     */
    private void shareSongList(Video clicked) {
        String listId = !TextUtils.isEmpty(mListPlaylistId) ? mListPlaylistId : clicked.playlistId;
        if (TextUtils.isEmpty(listId) || PlaybackActivity.isRadioListId(listId)) {
            return;
        }

        List<Video> copy = new ArrayList<>(mVideos.size());
        for (int i = 0; i < mVideos.size(); i++) {
            Video v = mVideos.get(i);
            if (v.videoId == null) {
                continue;
            }
            if (TextUtils.isEmpty(v.playlistId)) {
                v.playlistId = listId;
            }
            if (v.playlistIndex < 0) {
                v.playlistIndex = i;
            }
            copy.add(v);
        }
        PlaybackActivity.sPendingSongList = copy;
        PlaybackActivity.sPendingSongListId = listId;
        // Si la lista aún no terminó de paginar, el reproductor carga el resto en segundo plano
        MediaGroup last = mLastMediaGroup;
        PlaybackActivity.sPendingSongGroup = last != null && last.getNextPageKey() != null ? last : null;
    }

    @Override
    protected void onResume() {
        super.onResume();

        // Sin esto ViewManager no sabe que esta pantalla está arriba
        getViewManager().addTop(this);

        // La primera vez ya refrescó onViewInitialized
        if (!mFirstResume) {
            mPresenter.onViewResumed();
        }
        mFirstResume = false;
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();

        if (mPresenter != null) {
            mPresenter.onViewDestroyed();
        }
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
        // Siempre tiene padre (MainActivity, registrado en MobileApplication): volver a él
        finishReally();
    }

    @Override
    public void finishReally() {
        // Igual que SignInActivity: corrige el orden de las vistas en ViewManager
        getViewManager().startParentView(this);
        super.finishReally();

        // Igual que TV: el usuario salió a propósito, se descarta el caché del presenter
        if (mPresenter != null) {
            mPresenter.onFinish();
        }
    }

    @Override
    public void update(VideoGroup group) {
        runOnUiThread(() -> {
            if (isFinishing() || isDestroyed() || group == null) {
                return;
            }

            if (group.getMediaGroup() != null) {
                mLastMediaGroup = group.getMediaGroup();
            }

            // El título viene en el primer grupo; si no trae, queda vacío
            if (TextUtils.isEmpty(mTitleView.getText()) && group.getTitle() != null) {
                mTitleView.setText(group.getTitle());
            }

            List<Video> toAdd = new ArrayList<>();

            // NOTA: no se usa group.getVideos(): lanza NullPointerException si el grupo no tiene lista
            for (int i = 0; i < group.getSize(); i++) {
                Video video = group.get(i);

                if (video == null || video.isContinuation() || mVideos.contains(video) || toAdd.contains(video)) {
                    continue;
                }

                // Lista de Música: el tema relacionado que el reproductor abre tras la última (radio RD) se cuela
                // en el grupo de esta pantalla al volver; no pertenece a la lista
                if (mFromMusic && mListPlaylistId != null && !TextUtils.isEmpty(video.playlistId) && !mListPlaylistId.equals(video.playlistId)) {
                    continue;
                }

                if (mListPlaylistId == null && !TextUtils.isEmpty(video.playlistId)) {
                    mListPlaylistId = video.playlistId;
                }

                toAdd.add(video);
            }

            if (!toAdd.isEmpty()) {
                int start = mVideos.size();
                mVideos.addAll(toAdd);
                mAdapter.notifyItemRangeInserted(start, toAdd.size());
            }
        });
    }

    @Override
    @SuppressWarnings("NotifyDataSetChanged")
    public void clear() {
        runOnUiThread(() -> {
            mVideos.clear();
            mLastMediaGroup = null;
            mLastScrollEndVideo = null;
            mAdapter.notifyDataSetChanged();
        });
    }

    @Override
    public void showProgressBar(boolean show) {
        runOnUiThread(() -> mProgress.setVisibility(show ? View.VISIBLE : View.GONE));
    }
}
