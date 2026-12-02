package com.liskovsoft.smartyoutubetv2.mobile;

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

import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.VideoGroup;
import com.liskovsoft.smartyoutubetv2.common.app.models.search.MediaServiceSearchTagProvider;
import com.liskovsoft.smartyoutubetv2.common.app.models.search.vineyard.Tag;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.SearchPresenter;
import com.liskovsoft.smartyoutubetv2.common.app.views.SearchView;

import java.util.ArrayList;
import java.util.List;

/**
 * Buscador móvil estilo app de YouTube: campo de texto, sugerencias (o historial con el campo vacío) y resultados.
 * Equivale a SearchActivity + SearchTagsFragment (TV), sin Leanback.
 */
public class SearchActivity extends MobileActivity implements SearchView {
    // Pausa tras la última letra antes de pedir sugerencias: evita una petición por cada tecla
    private static final long SUGGEST_DELAY_MS = 250;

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
    private OnBackPressedCallback mBackCallback;
    private Video mLastScrollEndVideo;
    private boolean mFirstResume = true;
    // Se está poniendo texto por código: el TextWatcher no debe pedir sugerencias
    private boolean mSettingText;
    // Consulta de la que se esperan sugerencias; null si ya no se quieren (se buscó o se cerró la lista)
    private String mWantedQuery;
    private boolean mHasResults;

    private final Runnable mSuggestRunnable = this::requestSuggestions;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        setContentView(R.layout.activity_search);

        mInput = findViewById(R.id.search_input);
        mClearButton = findViewById(R.id.search_clear);
        mProgress = findViewById(R.id.search_progress);
        mSuggestionList = findViewById(R.id.search_suggestions);
        findViewById(R.id.search_back).setOnClickListener(v -> finish());

        mPresenter = SearchPresenter.instance(this);

        mAdapter = new PlaylistVideoAdapter(mVideos, getResources().getDisplayMetrics().widthPixels, false, new PlaylistVideoAdapter.Listener() {
            @Override
            public void onClick(Video video) {
                mPresenter.onVideoItemClicked(video);
            }

            @Override
            public void onLongClick(Video video) {
                mPresenter.onVideoItemLongClicked(video);
            }
        });

        RecyclerView list = findViewById(R.id.search_results);
        final LinearLayoutManager layoutManager = new LinearLayoutManager(this);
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
        mSuggestionList.setLayoutManager(new LinearLayoutManager(this));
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

        // Atrás: si hay sugerencias sobre resultados solo se ocultan; si no, se cierra la pantalla
        mBackCallback = new OnBackPressedCallback(false) {
            @Override
            public void handleOnBackPressed() {
                hideSuggestions();
                hideKeyboard();
            }
        };
        getOnBackPressedDispatcher().addCallback(this, mBackCallback);

        // Igual que TV: setView en onCreate y onViewInitialized cuando la vista ya está armada
        mPresenter.setView(this);
        mPresenter.onViewInitialized();
    }

    @Override
    protected void onResume() {
        super.onResume();

        // Sin esto ViewManager no sabe que esta pantalla está arriba
        getViewManager().addTop(this);

        if (!mFirstResume) {
            mPresenter.onViewResumed();
        }
        mFirstResume = false;
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();

        mHandler.removeCallbacks(mSuggestRunnable);
        mWantedQuery = null;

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
        hideKeyboard();
        // Igual que SignInActivity: corrige el orden de las vistas en ViewManager
        getViewManager().startParentView(this);
        super.finishReally();

        // El usuario salió a propósito: el presenter descarta el texto y los filtros
        if (mPresenter != null) {
            mPresenter.onFinish();
        }
    }

    // ---- Sugerencias ----

    /** Pide las sugerencias de lo escrito tras una pausa; cada tecla cancela la petición pendiente. */
    private void scheduleSuggestions() {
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
        mTagsProvider.search(query, results -> runOnUiThread(() -> {
            // Respuesta tardía: ya se buscó, se cerró la lista o se siguió escribiendo
            if (isFinishing() || isDestroyed() || !query.equals(mWantedQuery)) {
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

        boolean show = !mSuggestions.isEmpty();
        mSuggestionList.setVisibility(show ? View.VISIBLE : View.GONE);
        mBackCallback.setEnabled(show && mHasResults);
    }

    private void hideSuggestions() {
        mHandler.removeCallbacks(mSuggestRunnable);
        mWantedQuery = null;
        mSuggestionList.setVisibility(View.GONE);
        mBackCallback.setEnabled(false);
    }

    private void doSearch(String text) {
        if (TextUtils.isEmpty(text) || TextUtils.isEmpty(text.trim())) {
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
        mInput.requestFocus();
        InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) {
            imm.showSoftInput(mInput, InputMethodManager.SHOW_IMPLICIT);
        }
    }

    private void hideKeyboard() {
        InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) {
            imm.hideSoftInputFromWindow(mInput.getWindowToken(), 0);
        }
    }

    // ---- SearchView ----

    @Override
    public void updateSearch(VideoGroup group) {
        runOnUiThread(() -> {
            if (isFinishing() || isDestroyed() || group == null) {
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
        runOnUiThread(() -> {
            mVideos.clear();
            mLastScrollEndVideo = null;
            mAdapter.notifyDataSetChanged();
        });
    }

    @Override
    @SuppressWarnings("NotifyDataSetChanged")
    public void clearSearchTags() {
        runOnUiThread(() -> {
            mSuggestions.clear();
            mSuggestionAdapter.notifyDataSetChanged();
            mSuggestionList.setVisibility(View.GONE);
            mBackCallback.setEnabled(false);
        });
    }

    @Override
    public void removeSearchTag(Tag tag) {
        runOnUiThread(() -> {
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
        runOnUiThread(() -> mProgress.setVisibility(show ? View.VISIBLE : View.GONE));
    }

    @Override
    public void startSearch(String searchText) {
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
        return mInput.getText().toString();
    }

    @Override
    public void startVoiceRecognition() {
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
