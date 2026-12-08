package com.liskovsoft.smartyoutubetv2.mobile;

import android.app.Activity;
import android.os.Bundle;
import android.os.SystemClock;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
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
 * Lista de videos de una playlist, Mix, álbum o canal. Vive dentro de BrowseFragment (hijo, en {@code uploads_frame}),
 * así la barra inferior y la barrita del reproductor siguen visibles y, al abrir el reproductor desde aquí,
 * detrás queda esta lista (el reproductor puede hacer el morph a la barrita). Antes era ChannelUploadsActivity.
 * Lo abre/cierra BrowseFragment#showUploads / #closeUploads.
 */
public class ChannelUploadsFragment extends Fragment implements ChannelUploadsView {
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
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        // ¿Se llegó aquí desde la sección Música? Se consume la marca para que no quede colgada
        long now = SystemClock.uptimeMillis();
        if (PlaybackFragment.sOriginFresh) {
            mFromMusic = PlaybackFragment.sOpenedFromMusic;
            sLastFromMusic = mFromMusic;
            sLastConsumedAt = now;
        } else {
            mFromMusic = sLastConsumedAt != 0 && now - sLastConsumedAt < REUSE_WINDOW_MS && sLastFromMusic;
        }
        PlaybackFragment.sOriginFresh = false;
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        View root = inflater.inflate(R.layout.fragment_channel_uploads, container, false);

        mTitleView = root.findViewById(R.id.uploads_title);
        mProgress = root.findViewById(R.id.uploads_progress);
        root.findViewById(R.id.uploads_back).setOnClickListener(v -> closeSelf());

        mPresenter = ChannelUploadsPresenter.instance(requireContext());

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
                PlaybackFragment.sOpenedFromMusic = mFromMusic;
                PlaybackFragment.sOriginFresh = true;
                mPresenter.onVideoItemClicked(video);
            }

            @Override
            public void onLongClick(Video video) {
                mPresenter.onVideoItemLongClicked(video);
            }
        });

        RecyclerView list = root.findViewById(R.id.uploads_list);
        final LinearLayoutManager layoutManager = new LinearLayoutManager(requireContext());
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

        return root;
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        // Igual que TV: setView y onViewInitialized cuando la vista ya está armada
        mPresenter.setView(this);
        mPresenter.onViewInitialized();
    }

    @Override
    public void onResume() {
        super.onResume();

        // La primera vez ya refrescó onViewInitialized
        if (!mFirstResume) {
            mPresenter.onViewResumed();
        }
        mFirstResume = false;
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();

        // Se anula todo lo de la vista: los avisos tardíos del presenter se descartan en runOnUi
        mAdapter = null;
        mTitleView = null;
        mProgress = null;
        if (mPresenter != null) {
            mPresenter.onViewDestroyed();
        }
    }

    /** Cierra la lista (la anfitriona vuelve a la pantalla de origen si la hay). */
    private void closeSelf() {
        Fragment parent = getParentFragment();
        if (parent instanceof BrowseFragment) {
            ((BrowseFragment) parent).closeUploads(true);
        }
    }

    /**
     * Deja al reproductor una copia de la lista que está en pantalla (todas las páginas cargadas): su «Siguientes» y el
     * paso al siguiente tema usan la lista completa. Cada tema lleva playlistId y su posición real, así tocar
     * una fila de la hoja sigue dentro de la lista. Las radios (RD) no son listas finitas: no se comparten.
     * Solo corre al tocar un tema.
     */
    private void shareSongList(Video clicked) {
        String listId = !TextUtils.isEmpty(mListPlaylistId) ? mListPlaylistId : clicked.playlistId;
        if (TextUtils.isEmpty(listId) || PlaybackFragment.isRadioListId(listId)) {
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
        PlaybackFragment.sPendingSongList = copy;
        PlaybackFragment.sPendingSongListId = listId;
        // Si la lista aún no terminó de paginar, el reproductor carga el resto en segundo plano
        MediaGroup last = mLastMediaGroup;
        PlaybackFragment.sPendingSongGroup = last != null && last.getNextPageKey() != null ? last : null;
    }

    @Override
    public void update(VideoGroup group) {
        runOnUi(() -> {
            if (mAdapter == null || group == null) {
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
        runOnUi(() -> {
            mVideos.clear();
            mLastMediaGroup = null;
            mLastScrollEndVideo = null;
            // La misma pantalla se reutiliza para otra lista: título y playlist de la anterior no valen
            mListPlaylistId = null;
            mTitleView.setText("");
            mAdapter.notifyDataSetChanged();
        });
    }

    @Override
    public void showProgressBar(boolean show) {
        runOnUi(() -> mProgress.setVisibility(show ? View.VISIBLE : View.GONE));
    }

    /** Corre en el hilo principal y solo si la vista sigue viva (los avisos del presenter pueden llegar tarde o desde otro hilo). */
    private void runOnUi(Runnable action) {
        Activity activity = getActivity();
        if (activity == null) {
            return;
        }
        activity.runOnUiThread(() -> {
            if (mAdapter != null && mTitleView != null && mProgress != null && isAdded()) {
                action.run();
            }
        });
    }
}
