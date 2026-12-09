package com.liskovsoft.smartyoutubetv2.mobile;

import android.content.pm.PackageInfo;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.widget.SwitchCompat;

import com.liskovsoft.mediaserviceinterfaces.oauth.Account;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.manager.PlayerConstants;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.ui.OptionCategory;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.ui.OptionItem;
import com.liskovsoft.smartyoutubetv2.common.exoplayer.selector.FormatItem;
import com.liskovsoft.smartyoutubetv2.common.misc.MediaServiceManager;
import com.liskovsoft.smartyoutubetv2.common.prefs.GeneralData;
import com.liskovsoft.smartyoutubetv2.common.prefs.PlayerData;
import com.liskovsoft.smartyoutubetv2.common.prefs.SearchData;
import com.liskovsoft.smartyoutubetv2.common.utils.AppDialogUtil;

import java.util.ArrayList;
import java.util.List;

/**
 * Ajustes generales de la app móvil. Cada fila lee y escribe el mismo dato que usa la versión TV (PlayerData,
 * GeneralData, SearchData) y las listas de opciones salen de AppDialogUtil, así que no hay valores inventados.
 * Solo el tema vive en MobileSettings. Los valores se refrescan tras cada cambio con {@link #mRefreshers}.
 */
public class SettingsActivity extends MobileActivity {
    private LinearLayout mList;
    private LayoutInflater mInflater;
    private final List<Runnable> mRefreshers = new ArrayList<>();
    private PlayerData mPlayerData;
    private GeneralData mGeneralData;
    private SearchData mSearchData;
    private boolean mChecking;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        setContentView(R.layout.activity_settings);
        mList = findViewById(R.id.settings_list);
        mInflater = LayoutInflater.from(this);
        mPlayerData = PlayerData.instance(this);
        mGeneralData = GeneralData.instance(this);
        mSearchData = SearchData.instance(this);

        // La barra de estado roja del tema no pega con esta pantalla: se pinta del fondo y los íconos se adaptan
        getWindow().setStatusBarColor(getColor(R.color.mobile_background));
        boolean night = (getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                == android.content.res.Configuration.UI_MODE_NIGHT_YES;
        androidx.core.view.WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView()).setAppearanceLightStatusBars(!night);

        ImageButton back = findViewById(R.id.settings_back);
        back.setColorFilter(getColor(R.color.mobile_on_background)); // el vector es blanco: se tiñe con el tema
        back.setOnClickListener(v -> finish());

        buildGeneral();
        buildAppearance();
        buildQuality();
        buildPlayback();
        buildSubtitles();
        buildLiveChat();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshAll(); // al volver del diálogo de cuentas o del inicio de sesión
    }

    /** MotherActivity fuerza aquí el tema de color de TV. En móvil no se usa. */
    @Override
    protected void initTheme() {
        // NOP
    }

    // ---- Grupos ----

    private void buildGeneral() {
        addGroup(R.string.set_group_general);
        addRow(R.string.set_accounts, this::accountLabel, () -> new MobileAccountsDialog(this).show());
        addRow(R.string.set_check_updates, () -> getString(R.string.set_version, versionName()), this::checkUpdates);

        addGroup(R.string.set_history);
        addSwitch(R.string.set_pause_watch_history, () -> mGeneralData.getHistoryState() == GeneralData.HISTORY_DISABLED, on -> {
            mGeneralData.setHistoryState(on ? GeneralData.HISTORY_DISABLED : GeneralData.HISTORY_AUTO);
            if (!on) {
                MediaServiceManager.instance().enableHistory(true); // igual que la versión TV
            }
        });
        addSwitch(R.string.set_pause_search_history, mSearchData::isSearchHistoryDisabled, mSearchData::setSearchHistoryDisabled);
        addRow(R.string.set_clear_search_history, null, () -> new AlertDialog.Builder(this)
                .setMessage(R.string.set_clear_search_history_confirm)
                .setNegativeButton(R.string.mobile_update_cancel, null)
                .setPositiveButton(R.string.set_confirm_delete, (d, w) -> {
                    MediaServiceManager.instance().clearSearchHistory();
                    Toast.makeText(this, R.string.set_clear_search_history_done, Toast.LENGTH_SHORT).show();
                })
                .show());
        // Aquí irá «Idioma y región» (otra tarea)
    }

    private void buildAppearance() {
        addGroup(R.string.set_group_appearance);
        final int[] modes = {MobileSettings.THEME_LIGHT, MobileSettings.THEME_DARK, MobileSettings.THEME_SYSTEM};
        final int[] names = {R.string.set_theme_light, R.string.set_theme_dark, R.string.set_theme_system};
        addRow(R.string.set_theme, () -> getString(names[indexOf(modes, MobileSettings.getThemeMode(this))]), () -> {
            String[] labels = new String[names.length];
            for (int i = 0; i < names.length; i++) {
                labels[i] = getString(names[i]);
            }
            new AlertDialog.Builder(this).setTitle(R.string.set_theme)
                    .setSingleChoiceItems(labels, indexOf(modes, MobileSettings.getThemeMode(this)), (d, which) -> {
                        d.dismiss();
                        if (modes[which] != MobileSettings.getThemeMode(this)) {
                            MobileSettings.setThemeMode(this, modes[which]);
                            recreate(); // las demás pantallas se recrean solas al volver (MobileActivity#onResume)
                        }
                    }).show();
        });
    }

    private void buildQuality() {
        addGroup(R.string.set_group_quality);
        addRow(R.string.set_video_quality, () -> selectedTitle(videoPresets(), getString(R.string.set_audio_auto)),
                () -> showOptions(R.string.set_video_quality, videoPresets(), getString(R.string.set_audio_auto)));

        // TV no ofrece presets de audio (las pistas salen de cada video): aquí se elige el códec preferido por defecto
        addRow(R.string.set_audio_quality, () -> selectedTitle(audioOptions(), getString(R.string.set_audio_auto)),
                () -> showOptions(R.string.set_audio_quality, audioOptions(), null));
    }

    private void buildPlayback() {
        addGroup(R.string.set_group_playback);
        // Mismo dato y misma lógica que PlayerSettingsSheet («En marcha»)
        addSwitch(R.string.set_background_play, () -> MobilePlaybackService.isVideoBackgroundEnabled(this), on ->
                mPlayerData.setBackgroundMode(on ? PlayerConstants.BACKGROUND_MODE_SOUND : PlayerConstants.BACKGROUND_MODE_DEFAULT));

        addRow(R.string.set_video_fit, () -> selectedTitle(fitOptions(), getString(R.string.set_fit_fit)),
                () -> showOptions(R.string.set_video_fit, fitOptions(), null));
    }

    private void buildSubtitles() {
        addGroup(R.string.set_group_subtitles);
        addRow(R.string.set_subtitle_style, () -> selectedTitle(AppDialogUtil.createSubtitleStylesCategory(this)),
                () -> showOptions(R.string.set_subtitle_style, AppDialogUtil.createSubtitleStylesCategory(this).options, null));
        addRow(R.string.set_subtitle_size, () -> selectedTitle(AppDialogUtil.createSubtitleSizeCategory(this)),
                () -> showOptions(R.string.set_subtitle_size, AppDialogUtil.createSubtitleSizeCategory(this).options, null));
        addRow(R.string.set_subtitle_position, () -> selectedTitle(AppDialogUtil.createSubtitlePositionCategory(this)),
                () -> showOptions(R.string.set_subtitle_position, AppDialogUtil.createSubtitlePositionCategory(this).options, null));
    }

    private void buildLiveChat() {
        addGroup(R.string.set_group_live_chat);
        addSwitch(R.string.set_live_chat, mPlayerData::isLiveChatEnabled, mPlayerData::setLiveChatEnabled);
    }

    // ---- Listas de opciones ----

    private List<OptionItem> videoPresets() {
        return AppDialogUtil.createVideoPresetsCategory(this).options;
    }

    private List<OptionItem> audioOptions() {
        // Automática = el defecto de common (getDefaultAudioFormat); las demás fijan el códec
        final FormatItem[] formats = {mPlayerData.getDefaultAudioFormat(), FormatItem.AUDIO_HQ_MP4A, FormatItem.AUDIO_51_AC3};
        final int[] names = {R.string.set_audio_auto, R.string.set_audio_aac, R.string.set_audio_ac3};
        FormatItem current = mPlayerData.getFormat(FormatItem.TYPE_AUDIO);
        List<OptionItem> result = new ArrayList<>();
        int selected = 0;
        // El primero que coincide gana: «Automática» solo si ningún códec fijo es el actual
        for (int i = 1; i < formats.length; i++) {
            if (formats[i].equals(current)) {
                selected = i;
                break;
            }
        }
        for (int i = 0; i < formats.length; i++) {
            final FormatItem format = formats[i];
            result.add(com.liskovsoft.smartyoutubetv2.common.app.models.playback.ui.UiOptionItem.from(getString(names[i]),
                    option -> mPlayerData.setFormat(format), i == selected));
        }
        return result;
    }

    private List<OptionItem> fitOptions() {
        final int[] names = {R.string.set_fit_fit, R.string.set_fit_fill, R.string.set_fit_zoom};
        final int[] modes = {PlayerData.RESIZE_MODE_DEFAULT, PlayerData.RESIZE_MODE_STRETCH, PlayerData.RESIZE_MODE_FIT_BOTH};
        List<OptionItem> result = new ArrayList<>();
        // Zoom porcentual de TV (setZoomPercents) no se aplica en el móvil: se deja en -1 como hace TV al elegir un modo
        boolean noPercent = mPlayerData.getZoomPercents() == -1;
        for (int i = 0; i < names.length; i++) {
            final int mode = modes[i];
            result.add(com.liskovsoft.smartyoutubetv2.common.app.models.playback.ui.UiOptionItem.from(getString(names[i]),
                    option -> {
                        mPlayerData.setResizeMode(mode);
                        mPlayerData.setZoomPercents(-1);
                    }, noPercent && mPlayerData.getResizeMode() == mode));
        }
        return result;
    }

    /** Diálogo de opción única. {@code firstLabel}, si no es null, reemplaza el título de la primera opción. */
    private void showOptions(int title, List<OptionItem> options, String firstLabel) {
        String[] labels = new String[options.size()];
        int checked = -1;
        for (int i = 0; i < labels.length; i++) {
            labels[i] = i == 0 && firstLabel != null ? firstLabel : String.valueOf(options.get(i).getTitle());
            if (checked == -1 && options.get(i).isSelected()) {
                checked = i;
            }
        }
        new AlertDialog.Builder(this).setTitle(title)
                .setSingleChoiceItems(labels, checked, (d, which) -> {
                    options.get(which).onSelect(true);
                    d.dismiss();
                    refreshAll();
                }).show();
    }

    private String selectedTitle(OptionCategory category) {
        return selectedTitle(category.options, "");
    }

    /** Título de la opción marcada; la primera se muestra como {@code firstLabel} si ese texto no es null y vacío. */
    private String selectedTitle(List<OptionItem> options, String firstLabel) {
        for (int i = 0; i < options.size(); i++) {
            if (options.get(i).isSelected()) {
                return i == 0 && firstLabel != null && !firstLabel.isEmpty() ? firstLabel : String.valueOf(options.get(i).getTitle());
            }
        }
        return firstLabel != null ? firstLabel : "";
    }

    // ---- Filas ----

    private void addGroup(int title) {
        TextView header = (TextView) mInflater.inflate(R.layout.item_set_group, mList, false);
        header.setText(title);
        mList.addView(header);
    }

    private interface Label {
        String get();
    }

    private interface Flag {
        boolean get();
    }

    private interface OnFlag {
        void set(boolean on);
    }

    /** Fila con título, valor opcional y una acción al tocar. */
    private TextView addRow(int title, Label value, Runnable onClick) {
        View row = mInflater.inflate(R.layout.item_set_row, mList, false);
        ((TextView) row.findViewById(R.id.set_title)).setText(title);
        TextView valueView = row.findViewById(R.id.set_value);
        if (value == null) {
            valueView.setVisibility(View.GONE);
        } else {
            mRefreshers.add(() -> valueView.setText(value.get()));
            valueView.setText(value.get());
        }
        row.setOnClickListener(v -> onClick.run());
        mList.addView(row);
        return valueView;
    }

    /** Fila con interruptor: tocar cualquier parte la cambia; el valor de debajo es Activado/Desactivado. */
    private void addSwitch(int title, Flag state, OnFlag onChange) {
        View row = mInflater.inflate(R.layout.item_set_row, mList, false);
        ((TextView) row.findViewById(R.id.set_title)).setText(title);
        TextView valueView = row.findViewById(R.id.set_value);
        SwitchCompat sw = row.findViewById(R.id.set_switch);
        sw.setVisibility(View.VISIBLE);
        Runnable refresh = () -> {
            boolean on = state.get();
            sw.setChecked(on);
            valueView.setText(on ? R.string.set_on : R.string.set_off);
        };
        mRefreshers.add(refresh);
        refresh.run();
        row.setOnClickListener(v -> {
            onChange.set(!state.get());
            refreshAll();
        });
        mList.addView(row);
    }

    private void refreshAll() {
        for (Runnable r : mRefreshers) {
            r.run();
        }
    }

    // ---- Datos ----

    private String accountLabel() {
        Account account = MediaServiceManager.instance().getSelectedAccount();
        return account != null && !account.isEmpty() ? account.getName() : getString(R.string.set_no_session);
    }

    private String versionName() {
        try {
            PackageInfo info = getPackageManager().getPackageInfo(getPackageName(), 0);
            return info.versionName;
        } catch (Exception e) {
            return "";
        }
    }

    private void checkUpdates() {
        if (mChecking) {
            return;
        }
        mChecking = true;
        Toast.makeText(this, R.string.set_checking, Toast.LENGTH_SHORT).show();
        UpdateChecker.checkNow(this, () -> {
            mChecking = false;
            if (isFinishing() || isDestroyed()) {
                return;
            }
            if (UpdateChecker.offer() != null) {
                // Se abre la pantalla de actualización de la principal
                BrowseFragment.sShowUpdateOnResume = true;
                finish();
            } else {
                Toast.makeText(this, R.string.set_up_to_date, Toast.LENGTH_SHORT).show();
            }
        }, () -> {
            mChecking = false;
            if (!isFinishing() && !isDestroyed()) {
                Toast.makeText(this, R.string.set_check_failed, Toast.LENGTH_SHORT).show();
            }
        });
    }

    private static int indexOf(int[] array, int value) {
        for (int i = 0; i < array.length; i++) {
            if (array[i] == value) {
                return i;
            }
        }
        return array.length - 1;
    }
}
