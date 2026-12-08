package com.liskovsoft.smartyoutubetv2.mobile;

import android.app.Activity;
import android.content.Context;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.VideoGroup;
import com.liskovsoft.smartyoutubetv2.common.app.models.search.MediaServiceSearchTagProvider;
import com.liskovsoft.smartyoutubetv2.common.app.models.search.vineyard.Tag;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.ChannelUploadsPresenter;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.SearchPresenter;
import com.liskovsoft.smartyoutubetv2.common.app.views.SearchView;

import java.util.ArrayList;
import java.util.List;

/**
 * Buscador móvil estilo app de YouTube: campo de texto, sugerencias (o historial con el campo vacío) y resultados.
 * Vive dentro de BrowseFragment (hijo, en {@code search_frame}) como ChannelUploadsFragment: así el reproductor que se
 * abre desde aquí puede hacer el morph a la barrita con el buscador detrás. Antes era una Activity propia.
 * Lo abre/cierra BrowseFragment#showSearch / #closeSearch.
 */
public class SearchFragment extends Fragment implements SearchView {
    // Pausa tras la última letra antes de pedir sugerencias: evita una petición por cada tecla
    private static final long SUGGEST_DELAY_MS = 250;

    // Lo deja BrowseFragment justo antes de abrir el buscador: true si se abrió desde la sección Música.
    // Se consume al crear el fragmento; null = nadie lo pidió (modo normal)
    static Boolean sFromMusic;
    private boolean mFromMusic;
    private SearchPresenter mPresenter;
    private MediaServiceSearchTagProvider mTagsProvider;
    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private final List<Video> mVideos = new ArrayList<>();
    private final List<String> mSuggestions = new ArrayList<>();
    private PlaylistVideoAdapter mAdapter;
    private SuggestionAdapter mSuggestionAdapter;
    private EditText mInput;
    private View mClearButton;
    private View mProgress;
    private RecyclerView mSuggestionList;
    private Video mLastScrollEndVideo;
    private boolean mFirstResume = true;
    // Se está poniendo texto por código: el TextWatcher no debe pedir sugerencias
    private boolean mSettingText;
    // Consulta de la que se esperan sugerencias; null si ya no se quieren (se buscó o se cerró la lista)
    private String mWantedQuery;
    private boolean mHasResults;
    private boolean mImeOpen;

    private final Runnable mSuggestRunnable = this::requestSuggestions;

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        mFromMusic = Boolean.TRUE.equals(sFromMusic);
        sFromMusic = null;
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        View root = inflater.inflate(R.layout.fragment_search, container, false);

        mInput = root.findViewById(R.id.search_input);
        mClearButton = root.findViewById(R.id.search_clear);
        mProgress = root.findViewById(R.id.search_progress);
        mSuggestionList = root.findViewById(R.id.search_suggestions);
        root.findViewById(R.id.search_back).setOnClickListener(v -> closeSelf());

        mPresenter = SearchPresenter.instance(requireActivity());

        mAdapter = new PlaylistVideoAdapter(mVideos, getResources().getDisplayMetrics().widthPixels, false, new PlaylistVideoAdapter.Listener() {
            @Override
            public void onClick(Video video) {
                // Igual que BrowseFragment.onVideoClicked: el modo música depende de la sección desde la que se abrió el buscador
                if (!video.isChannel()) {
                    final boolean isList = video.hasPlaylist() && (!video.hasVideo() || video.isMix());
                    PlaybackFragment.sOpenedFromMusic = mFromMusic;
                    PlaybackFragment.sOriginFresh = true;
                    if (isList && mFromMusic) {
                        ChannelUploadsPresenter.instance(requireActivity()).openChannel(video);
                        return;
                    }
                    if (mFromMusic && !isList) {
                        PlaybackFragment.applyMusicMix(video);
                    }
                }
                mPresenter.onVideoItemClicked(video);
            }

            @Override
            public void onLongClick(Video video) {
                mPresenter.onVideoItemLongClicked(video);
            }
        });

        RecyclerView list = root.findViewById(R.id.search_results);
        final LinearLayoutManager layoutManager = new LinearLayoutManager(requireContext());
        list.setLayoutManager(layoutManager);
        list.setAdapter(mAdapter);

        // Más resultados: al acercarse al final, una vez por cada "último video"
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

        mSuggestionAdapter = new SuggestionAdapter();
        mSuggestionList.setLayoutManager(new LinearLayoutManager(requireContext()));
        mSuggestionList.setAdapter(mSuggestionAdapter);
        // Al arrastrar las sugerencias el teclado estorba
        mSuggestionList.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrollStateChanged(@NonNull RecyclerView rv, int newState) {
                if (newState == RecyclerView.SCROLL_STATE_DRAGGING) {
                    hideKeyboard();
                }
            }
        });

        mInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                if (mClearButton == null) {
                    return;
                }
                mClearButton.setVisibility(s.length() > 0 ? View.VISIBLE : View.GONE);

                if (!mSettingText) {
                    scheduleSuggestions();
                }
            }
        });

        mInput.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                doSearch(mInput.getText().toString());
                return true;
            }
            return false;
        });

        // Tocar el campo con resultados en pantalla: vuelve a las sugerencias
        mInput.setOnClickListener(v -> {
            if (mHasResults && mSuggestionList.getVisibility() != View.VISIBLE) {
                scheduleSuggestions();
            }
            showKeyboard();
        });

        mClearButton.setOnClickListener(v -> {
            mInput.setText("");
            mInput.requestFocus();
            showKeyboard();
        });

        // Con el teclado abierto la barra inferior de la principal sobra (adjustResize la subiría sobre el teclado).
        // El DrawerLayout de la principal se queda los insets: se lee el estado del teclado cuando cambia el tamaño
        root.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (b - t == ob - ot) {
                return;
            }
            WindowInsetsCompat insets = ViewCompat.getRootWindowInsets(v);
            boolean open = insets != null && insets.isVisible(WindowInsetsCompat.Type.ime());
            if (open != mImeOpen) {
                mImeOpen = open;
                Fragment parent = getParentFragment();
                if (parent instanceof BrowseFragment) {
                    ((BrowseFragment) parent).setBottomBarHidden(open);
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

        mHandler.removeCallbacks(mSuggestRunnable);
        mWantedQuery = null;
        // Se anula todo lo de la vista: los avisos tardíos del presenter se descartan en runOnUi
        mAdapter = null;
        mSuggestionAdapter = null;
        mInput = null;
        mClearButton = null;
        mProgress = null;
        mSuggestionList = null;
        if (mPresenter != null) {
            mPresenter.onViewDestroyed();
        }
    }

    /** Cierra el buscador (la anfitriona vuelve a la pantalla principal). */
    private void closeSelf() {
        Fragment parent = getParentFragment();
        if (parent instanceof BrowseFragment) {
            ((BrowseFragment) parent).closeSearch();
        }
    }

    /** Atrás: con sugerencias sobre los resultados solo se ocultan (true); si no, el que llama cierra el buscador. */
    boolean handleBack() {
        if (mSuggestionList != null && mHasResults && mSuggestionList.getVisibility() == View.VISIBLE) {
            hideSuggestions();
            hideKeyboard();
            return true;
        }
        return false;
    }

    /** Lo llama BrowseFragment justo antes de quitar el fragmento: con la vista aún puesta se puede esconder el teclado. */
    void prepareClose() {
        hideKeyboard();
    }

    @Override
    public void finishReally() {
        closeSelf();
    }

    // ---- Sugerencias ----

    /** Pide las sugerencias de lo escrito tras una pausa; cada tecla cancela la petición pendiente. */
    private void scheduleSuggestions() {
        if (mInput == null) {
            return;
        }
        mHandler.removeCallbacks(mSuggestRunnable);
        mWantedQuery = mInput.getText().toString();
        mHandler.postDelayed(mSuggestRunnable, SUGGEST_DELAY_MS);
    }

    private void requestSuggestions() {
        final String query = mWantedQuery;
        if (query == null || mTagsProvider == null) {
            return;
        }

        // Con el campo vacío el proveedor devuelve el historial de búsquedas
        mTagsProvider.search(query, results -> runOnUi(() -> {
            // Respuesta tardía: ya se buscó, se cerró la lista o se siguió escribiendo
            if (!query.equals(mWantedQuery)) {
                return;
            }
            showSuggestions(results, TextUtils.isEmpty(query));
        }));
    }

    @SuppressWarnings("NotifyDataSetChanged")
    private void showSuggestions(List<Tag> tags, boolean history) {
        mSuggestions.clear();
        if (tags != null) {
            for (Tag tag : tags) {
                if (tag != null && !TextUtils.isEmpty(tag.tag)) {
                    mSuggestions.add(tag.tag);
                }
            }
        }
        mSuggestionAdapter.mHistory = history;
        mSuggestionAdapter.notifyDataSetChanged();

        mSuggestionList.setVisibility(!mSuggestions.isEmpty() ? View.VISIBLE : View.GONE);
    }

    private void hideSuggestions() {
        mHandler.removeCallbacks(mSuggestRunnable);
        mWantedQuery = null;
        if (mSuggestionList != null) {
            mSuggestionList.setVisibility(View.GONE);
        }
    }

    private void doSearch(String text) {
        if (mInput == null || TextUtils.isEmpty(text) || TextUtils.isEmpty(text.trim())) {
            return;
        }

        hideSuggestions();
        hideKeyboard();
        mHasResults = true;
        mPresenter.onSearch(text.trim());
    }

    private void setInputText(String text) {
        mSettingText = true;
        mInput.setText(text);
        mInput.setSelection(mInput.length());
        mSettingText = false;
    }

    private void showKeyboard() {
        if (mInput == null) {
            return;
        }
        mInput.requestFocus();
        InputMethodManager imm = (InputMethodManager) mInput.getContext().getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) {
            imm.showSoftInput(mInput, InputMethodManager.SHOW_IMPLICIT);
        }
    }

    private void hideKeyboard() {
        if (mInput == null) {
            return;
        }
        InputMethodManager imm = (InputMethodManager) mInput.getContext().getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) {
            imm.hideSoftInputFromWindow(mInput.getWindowToken(), 0);
        }
    }

    /** Corre en el hilo principal y solo si la vista sigue viva (los avisos del presenter pueden llegar tarde o desde otro hilo). */
    private void runOnUi(Runnable action) {
        Activity activity = getActivity();
        if (activity == null) {
            return;
        }
        activity.runOnUiThread(() -> {
            if (mAdapter != null && mInput != null && isAdded()) {
                action.run();
            }
        });
    }

    // ---- SearchView ----

    @Override
    public void updateSearch(VideoGroup group) {
        runOnUi(() -> {
            if (group == null) {
                return;
            }

            List<Video> toAdd = new ArrayList<>();

            // NOTA: no se usa group.getVideos(): lanza NullPointerException si el grupo no tiene lista
            for (int i = 0; i < group.getSize(); i++) {
                Video video = group.get(i);

                if (video == null || video.isContinuation() || mVideos.contains(video) || toAdd.contains(video)) {
                    continue;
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
    public void clearSearch() {
        runOnUi(() -> {
            mVideos.clear();
            mLastScrollEndVideo = null;
            mAdapter.notifyDataSetChanged();
        });
    }

    @Override
    @SuppressWarnings("NotifyDataSetChanged")
    public void clearSearchTags() {
        runOnUi(() -> {
            mSuggestions.clear();
            mSuggestionAdapter.notifyDataSetChanged();
            mSuggestionList.setVisibility(View.GONE);
        });
    }

    @Override
    public void removeSearchTag(Tag tag) {
        runOnUi(() -> {
            int pos = tag == null ? -1 : mSuggestions.indexOf(tag.tag);
            if (pos >= 0) {
                mSuggestions.remove(pos);
                mSuggestionAdapter.notifyItemRemoved(pos);
            }
        });
    }

    @Override
    public void setTagsProvider(MediaServiceSearchTagProvider provider) {
        mTagsProvider = provider;
    }

    @Override
    public void showProgressBar(boolean show) {
        runOnUi(() -> mProgress.setVisibility(show ? View.VISIBLE : View.GONE));
    }

    @Override
    public void startSearch(String searchText) {
        if (mInput == null) {
            return;
        }

        if (TextUtils.isEmpty(searchText)) {
            // Pantalla recién abierta: campo enfocado, teclado y el historial de búsquedas
            startVoiceRecognition();
            return;
        }

        setInputText(searchText);
        doSearch(searchText);
    }

    @Override
    public String getSearchText() {
        return mInput != null ? mInput.getText().toString() : "";
    }

    @Override
    public void startVoiceRecognition() {
        if (mInput == null) {
            return;
        }
        // Sin voz por ahora: solo se deja el campo listo para escribir
        mInput.requestFocus();
        // El teclado se pide ya con la ventana armada
        mInput.post(this::showKeyboard);
        scheduleSuggestions();
    }

    /** Lista de sugerencias o historial: una fila por texto, con la flecha para copiarlo al campo sin buscar. */
    private class SuggestionAdapter extends RecyclerView.Adapter<SuggestionAdapter.Holder> {
        boolean mHistory;

        @NonNull
        @Override
        public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            return new Holder(LayoutInflater.from(parent.getContext()).inflate(R.layout.item_search_suggestion, parent, false));
        }

        @Override
        public void onBindViewHolder(@NonNull Holder h, int position) {
            h.text.setText(mSuggestions.get(position));
            h.icon.setImageResource(mHistory ? R.drawable.ic_history : R.drawable.ic_search);
        }

        @Override
        public int getItemCount() {
            return mSuggestions.size();
        }

        class Holder extends RecyclerView.ViewHolder {
            final ImageView icon;
            final TextView text;

            Holder(View v) {
                super(v);
                icon = v.findViewById(R.id.suggestion_icon);
                text = v.findViewById(R.id.suggestion_text);

                v.setOnClickListener(x -> {
                    int pos = getBindingAdapterPosition();
                    if (pos != RecyclerView.NO_POSITION) {
                        String s = mSuggestions.get(pos);
                        setInputText(s);
                        doSearch(s);
                    }
                });
                v.findViewById(R.id.suggestion_fill).setOnClickListener(x -> {
                    int pos = getBindingAdapterPosition();
                    if (pos != RecyclerView.NO_POSITION) {
                        // Copia al campo y sigue sugiriendo a partir de ahí, sin buscar
                        setInputText(mSuggestions.get(pos));
                        mInput.requestFocus();
                        scheduleSuggestions();
                    }
                });
            }
        }
    }
}
