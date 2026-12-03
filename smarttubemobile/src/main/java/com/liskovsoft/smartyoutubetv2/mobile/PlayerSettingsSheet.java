package com.liskovsoft.smartyoutubetv2.mobile;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.google.android.exoplayer2.Format;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.controllers.HQDialogController;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.manager.PlayerConstants;
import com.liskovsoft.smartyoutubetv2.common.exoplayer.selector.FormatItem;
import com.liskovsoft.smartyoutubetv2.common.exoplayer.selector.TrackSelectorUtil;
import com.liskovsoft.smartyoutubetv2.common.prefs.PlayerData;
import com.liskovsoft.smartyoutubetv2.common.prefs.PlayerTweaksData;
import com.liskovsoft.smartyoutubetv2.common.utils.Utils;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.List;
import java.util.Map;

/**
 * Hoja inferior de ajustes del reproductor (tuerca): Calidad, Velocidad, Subtítulos, Pista de audio y «En marcha» (audio en segundo plano).
 * No tiene lógica propia de reproducción: las listas salen de PlaybackActivity (ExoPlayerController) y se aplican como en
 * los diálogos de TV (HQDialogController.selectFormat, AppDialogUtil.createSpeedListCategory). Solo trabaja al tocar.
 */
class PlayerSettingsSheet {
    /** Una opción de lista: texto, si está marcada y qué hacer al elegirla. */
    private static class Option {
        final String label;
        final boolean selected;
        final Runnable apply;

        Option(String label, boolean selected, Runnable apply) {
            this.label = label;
            this.selected = selected;
            this.apply = apply;
        }
    }

    private final PlaybackActivity mActivity;
    private final Runnable mOnSubtitleChanged;
    private final Dialog mDialog;
    private final TextView mHeader;
    private final LinearLayout mRows;
    private final LayoutInflater mInflater;

    PlayerSettingsSheet(PlaybackActivity activity, Runnable onSubtitleChanged) {
        mActivity = activity;
        mOnSubtitleChanged = onSubtitleChanged;
        mInflater = LayoutInflater.from(activity);
        mDialog = new Dialog(activity, R.style.PlayerSheetDialog);
        mDialog.setContentView(mInflater.inflate(R.layout.dialog_player_settings, null));
        mHeader = mDialog.findViewById(R.id.settings_header);
        mRows = mDialog.findViewById(R.id.settings_rows);

        Window window = mDialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            window.setGravity(Gravity.BOTTOM);
            window.setDimAmount(0.5f);
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        }
    }

    void show() {
        showMain();
        mDialog.show();
    }

    // ---- Pantalla principal ----

    private void showMain() {
        mHeader.setVisibility(View.GONE);
        mRows.removeAllViews();

        addMainRow(R.drawable.ic_quality, R.string.player_quality, currentVideoLabel(), this::showQuality);
        addMainRow(R.drawable.ic_speed, R.string.player_speed, speedLabel(mActivity.getSpeed()), this::showSpeed);
        addMainRow(R.drawable.ic_cc, R.string.player_subtitles, currentSubtitleLabel(), this::showSubtitles);
        addMainRow(R.drawable.ic_audiotrack, R.string.player_audio_track, currentAudioLabel(), this::showAudio);
        // Interruptor: toca y cambia en el sitio (sin submenú), por eso sin chevron
        boolean background = MobilePlaybackService.isVideoBackgroundEnabled(mActivity);
        View row = addMainRow(R.drawable.ic_headphones, R.string.player_background,
                mActivity.getString(background ? R.string.player_background_on : R.string.player_background_off), () -> {
                    // Mismo ajuste de common que usa TV; solo se lee al salir del reproductor (onStop)
                    PlayerData.instance(mActivity).setBackgroundMode(background
                            ? PlayerConstants.BACKGROUND_MODE_DEFAULT : PlayerConstants.BACKGROUND_MODE_SOUND);
                    showMain();
                });
        row.findViewById(R.id.row_chevron).setVisibility(View.GONE);
    }

    private View addMainRow(int icon, int title, String value, Runnable onClick) {
        View row = mInflater.inflate(R.layout.item_settings_row, mRows, false);
        ((ImageView) row.findViewById(R.id.row_icon)).setImageResource(icon);
        ((TextView) row.findViewById(R.id.row_title)).setText(title);
        ((TextView) row.findViewById(R.id.row_value)).setText(value);
        row.setOnClickListener(v -> onClick.run());
        mRows.addView(row);
        return row;
    }

    // ---- Listas de opciones ----

    private void showOptions(int title, List<Option> options) {
        mHeader.setText(title);
        mHeader.setVisibility(View.VISIBLE);
        mHeader.setOnClickListener(v -> showMain());
        mRows.removeAllViews();

        if (options == null || options.isEmpty()) {
            return;
        }

        for (Option option : options) {
            View row = mInflater.inflate(R.layout.item_settings_row, mRows, false);
            ImageView icon = row.findViewById(R.id.row_icon);
            // Check a la izquierda en la elegida; el hueco se conserva para que los textos queden alineados
            icon.setImageResource(R.drawable.ic_check);
            icon.setVisibility(option.selected ? View.VISIBLE : View.INVISIBLE);
            ((TextView) row.findViewById(R.id.row_title)).setText(option.label);
            row.findViewById(R.id.row_value).setVisibility(View.GONE);
            row.findViewById(R.id.row_chevron).setVisibility(View.GONE);
            row.setOnClickListener(v -> {
                option.apply.run();
                mDialog.dismiss();
            });
            mRows.addView(row);
        }
    }

    private void showQuality() {
        List<FormatItem> formats = mActivity.getVideoFormats();
        List<Option> options = new ArrayList<>();

        if (formats != null) {
            List<String> labels = dedupe(formats, PlayerSettingsSheet::videoLabel);
            for (int i = 0; i < formats.size(); i++) {
                FormatItem format = formats.get(i);
                options.add(new Option(labels.get(i), format.isSelected(),
                        () -> HQDialogController.selectFormat(mActivity, mActivity, format)));
            }
        }

        showOptions(R.string.player_quality, options);
    }

    private void showSpeed() {
        PlayerTweaksData tweaks = PlayerTweaksData.instance(mActivity);
        // Mismas listas que AppDialogUtil.createSpeedListCategory
        float[] speeds = tweaks.isLongSpeedListEnabled() ? Utils.SPEED_LIST_LONG :
                tweaks.isExtraLongSpeedListEnabled() ? Utils.SPEED_LIST_EXTRA_LONG : Utils.SPEED_LIST_SHORT;
        float current = mActivity.getSpeed();
        List<Option> options = new ArrayList<>();

        for (float speed : speeds) {
            // setSpeed dispara onSpeedChanged y VideoStateController guarda la velocidad (por canal si está activo)
            options.add(new Option(speedLabel(speed), speed == current, () -> mActivity.setSpeed(speed)));
        }

        showOptions(R.string.player_speed, options);
    }

    /**
     * Los subtítulos de common vienen en orden alfabético (decenas de idiomas traducidos): el del idioma del teléfono
     * se sube al principio, justo tras «Desactivados».
     */
    static boolean isDeviceLanguage(FormatItem format) {
        CharSequence title = format.getTitle();
        String device = Locale.getDefault().getDisplayLanguage(Locale.ENGLISH);
        return title != null && !format.isDefault() && title.toString().toLowerCase(Locale.ENGLISH).startsWith(device.toLowerCase(Locale.ENGLISH));
    }

    private void showSubtitles() {
        List<FormatItem> formats = mActivity.getSubtitleFormats();
        List<Option> options = new ArrayList<>();

        if (formats != null) {
            formats = new ArrayList<>(formats);
            int insert = 0;
            for (int i = 0; i < formats.size(); i++) {
                FormatItem f = formats.get(i);
                if (f.isDefault()) {
                    insert = i + 1;
                } else if (isDeviceLanguage(f) && i > insert) {
                    formats.add(insert++, formats.remove(i));
                }
            }
        }

        if (formats != null) {
            List<String> labels = dedupe(formats, PlayerSettingsSheet::subtitleLabel);
            for (int i = 0; i < formats.size(); i++) {
                FormatItem format = formats.get(i);
                options.add(new Option(labels.get(i), format.isSelected(), () -> {
                    // Igual que el diálogo de TV (PlayerUIController.onSubtitleLongClicked)
                    mActivity.setFormat(format);
                    PlayerData.instance(mActivity).setFormat(format);
                    mOnSubtitleChanged.run();
                }));
            }
        }

        showOptions(R.string.player_subtitles, options);
    }

    /**
     * Una fila por idioma/tipo (original, doblado...) con la pista de mayor bitrate: la lista de common trae una por
     * cada códec y bitrate, y eso solo confunde. Al elegir se aplica esa pista y common conserva el idioma.
     */
    private void showAudio() {
        List<FormatItem> formats = mActivity.getAudioFormats();
        List<Option> options = new ArrayList<>();

        if (formats != null) {
            Map<String, FormatItem> best = new LinkedHashMap<>();
            Map<String, Boolean> selected = new HashMap<>();

            for (FormatItem format : formats) {
                String label = audioLabel(mActivity, format);
                FormatItem prev = best.get(label);
                if (prev == null || bitrate(format) > bitrate(prev)) {
                    best.put(label, format);
                }
                if (format.isSelected()) {
                    selected.put(label, true);
                }
            }

            for (Map.Entry<String, FormatItem> entry : best.entrySet()) {
                FormatItem format = entry.getValue();
                options.add(new Option(entry.getKey(), selected.containsKey(entry.getKey()),
                        () -> HQDialogController.selectFormat(mActivity, mActivity, format)));
            }
        }

        showOptions(R.string.player_audio_track, options);
    }

    private static int bitrate(FormatItem format) {
        Format exo = format.getTrack() != null ? format.getTrack().format : null;
        return exo != null ? exo.bitrate : -1;
    }

    // ---- Textos ----

    private interface Labeler {
        String label(Context context, FormatItem format);
    }

    /**
     * Etiqueta corta de cada formato; si dos salen iguales (mismo idioma o resolución con distinto códec/bitrate)
     * esos usan el título completo de common para poder distinguirlos.
     */
    private List<String> dedupe(List<FormatItem> formats, Labeler labeler) {
        List<String> labels = new ArrayList<>();
        Map<String, Integer> count = new HashMap<>();

        for (FormatItem format : formats) {
            String label = labeler.label(mActivity, format);
            labels.add(label);
            Integer n = count.get(label);
            count.put(label, n == null ? 1 : n + 1);
        }

        for (int i = 0; i < labels.size(); i++) {
            CharSequence title = formats.get(i).getTitle();
            String label = labels.get(i);
            if (count.get(label) > 1 && title != null) {
                // El título de common suele empezar por el mismo idioma/resolución: se deja solo el resto (bitrate, códec)
                String detail = title.toString();
                if (detail.startsWith(label)) {
                    detail = detail.substring(label.length()).replaceFirst("^[\\s·,]+", "");
                }
                if (!detail.isEmpty() && !detail.equals(label)) {
                    labels.set(i, label + " · " + detail);
                }
            }
        }

        return labels;
    }

    private static String videoLabel(Context context, FormatItem format) {
        if (format == null || format.isDefault()) {
            return context.getString(R.string.player_auto);
        }

        Format exo = format.getTrack() != null ? format.getTrack().format : null;
        String label = exo != null ? TrackSelectorUtil.getResolutionLabel(exo) : null;

        if (label == null) {
            return String.valueOf(format.getTitle());
        }

        float fps = format.getFrameRate();
        // 1080p60 pero 720p a 30 fps queda solo «720p»
        return fps > 30.5f ? label + Math.round(fps) : label;
    }

    private static String audioLabel(Context context, FormatItem format) {
        if (format == null || format.isDefault()) {
            return context.getString(R.string.player_auto);
        }

        // MediaServiceCore arma el idioma como «es-us (original)» / «en-us (dubbed-auto)»: se muestra legible
        String language = format.getLanguage();
        if (language == null || language.isEmpty() || "und".equals(language)) {
            return String.valueOf(format.getTitle());
        }

        int paren = language.indexOf('(');
        String code = paren > 0 ? language.substring(0, paren).trim() : language.trim();
        String kind = paren > 0 ? language.substring(paren + 1).replace(")", "").trim() : "";
        String name = Locale.forLanguageTag(code).getDisplayName();
        if (name.isEmpty() || name.equals(code)) {
            return language; // no es un código de idioma: tal cual
        }

        name = name.substring(0, 1).toUpperCase(Locale.getDefault()) + name.substring(1);
        switch (kind) {
            case "original":
                return name + " · " + context.getString(R.string.player_audio_original);
            case "dubbed-auto":
                return name + " · " + context.getString(R.string.player_audio_dubbed_auto);
            case "dubbed":
                return name + " · " + context.getString(R.string.player_audio_dubbed);
            case "descriptive":
                return name + " · " + context.getString(R.string.player_audio_descriptive);
            default:
                return kind.isEmpty() ? name : name + " · " + kind;
        }
    }

    private static String subtitleLabel(Context context, FormatItem format) {
        if (format == null || format.isDefault()) {
            return context.getString(R.string.player_subtitles_off);
        }

        return String.valueOf(format.getTitle());
    }

    private static String speedLabel(float speed) {
        // 1 -> «1x», 1.5 -> «1.5x», 0.25 -> «0.25x»
        String text = speed == (int) speed ? String.valueOf((int) speed) : String.valueOf(Math.round(speed * 100) / 100f);
        return text + "x";
    }

    private String currentVideoLabel() {
        return videoLabel(mActivity, mActivity.getVideoFormat());
    }

    private String currentSubtitleLabel() {
        return subtitleLabel(mActivity, mActivity.getSubtitleFormat());
    }

    private String currentAudioLabel() {
        return audioLabel(mActivity, mActivity.getAudioFormat());
    }
}
