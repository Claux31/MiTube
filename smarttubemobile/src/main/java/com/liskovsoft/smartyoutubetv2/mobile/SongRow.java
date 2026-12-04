package com.liskovsoft.smartyoutubetv2.mobile;

import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.liskovsoft.googlecommon.common.helpers.ServiceHelper;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;


/**
 * Fila compacta de canción (item_song_row), compartida por la lista de Música y la hoja «Siguientes».
 * Reúne el ViewHolder y el enlace de datos, para que los dos adaptadores no dupliquen nada.
 */
final class SongRow {
    interface Listener {
        void onClick(Video video);

        /** Menú del video; el botón ⋯ se muestra siempre; también se llama con pulsación larga en la fila. */
        void onMore(Video video);
    }

    private SongRow() {
    }

    /**
     * Si la densidad actual no es con la que se infló la fila, vuelve a fijar en px todas las medidas del layout
     * (item_song_row.xml: mismas cifras en dp/sp) con la actual, para que todas las filas queden iguales.
     * Con la densidad igual no hace nada: solo compara dos floats por fila enlazada.
     */
    private static void refit(Holder h) {
        DisplayMetrics dm = h.itemView.getResources().getDisplayMetrics();
        if (dm.density == h.density && dm.scaledDensity == h.scaledDensity) {
            return;
        }
        h.density = dm.density;
        h.scaledDensity = dm.scaledDensity;

        h.number.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        h.title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        h.subtitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        h.duration.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);

        ViewGroup.LayoutParams root = h.itemView.getLayoutParams();
        root.height = dp(64, dm);
        h.itemView.setLayoutParams(root);
        h.itemView.setPaddingRelative(dp(4, dm), 0, dp(4, dm), 0);
        h.number.getLayoutParams().width = dp(32, dm);
        ((ViewGroup.MarginLayoutParams) ((View) h.title.getParent()).getLayoutParams()).setMarginStart(dp(8, dm));
        ((ViewGroup.MarginLayoutParams) h.subtitle.getLayoutParams()).topMargin = dp(2, dm);
        ((ViewGroup.MarginLayoutParams) h.duration.getLayoutParams()).setMarginStart(dp(8, dm));
        ViewGroup.LayoutParams more = h.more.getLayoutParams();
        more.width = dp(40, dm);
        more.height = dp(40, dm);
    }

    private static int dp(float value, DisplayMetrics dm) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, dm));
    }

    static final class Holder extends RecyclerView.ViewHolder {
        final TextView number;
        final TextView title;
        final TextView subtitle;
        final TextView duration;
        final ImageButton more;

        Holder(View view) {
            super(view);
            number = view.findViewById(R.id.song_number);
            title = view.findViewById(R.id.song_title);
            subtitle = view.findViewById(R.id.song_subtitle);
            duration = view.findViewById(R.id.song_duration);
            more = view.findViewById(R.id.song_row_more);
            // Con qué densidad se infló esta fila (ver refit)
            DisplayMetrics dm = view.getResources().getDisplayMetrics();
            density = dm.density;
            scaledDensity = dm.scaledDensity;
        }

        // MotherActivity reemplaza la densidad de los Resources por la suya (2,30 en vez de 2,625 del sistema) y el
        // sistema la restituye en cambios de configuración hasta que MotherActivity la vuelve a poner: las filas
        // infladas en una u otra ventana salían con dp/sp distintos (unas grandes y otras chicas en la misma lista).
        float density;
        float scaledDensity;
    }

    static Holder create(@NonNull ViewGroup parent) {
        return new Holder(LayoutInflater.from(parent.getContext()).inflate(R.layout.item_song_row, parent, false));
    }

    private static final int NUMBER_COLOR = 0xFFAAAAAA;
    private static final int TITLE_COLOR = 0xFFFFFFFF;
    private static final int ACCENT = 0xFFFF5252; // acento legible sobre el fondo oscuro de la hoja

    /** position: índice base 0; se muestra desde 1. */
    static void bind(@NonNull Holder h, Video video, int position, Listener listener) {
        bind(h, video, String.valueOf(position + 1), false, listener);
    }

    /** label: lo que va en lugar del número; current: canción en curso (▶ y título en color de acento). */
    static void bind(@NonNull Holder h, Video video, String label, boolean current, Listener listener) {
        refit(h);
        h.number.setText(current ? "▶" : label);
        h.number.setTextColor(current ? ACCENT : NUMBER_COLOR); // las filas se reciclan: siempre se fija el color
        h.title.setTextColor(current ? ACCENT : TITLE_COLOR);
        h.title.setText(video.getTitle());
        bindSubtitle(h.subtitle, video);

        long ms = video.getDurationMs();
        h.duration.setText(ms > 0 ? ServiceHelper.millisToTimeText(ms) : null);

        h.itemView.setOnClickListener(v -> listener.onClick(video));
        h.more.setOnClickListener(v -> listener.onMore(video));
        h.itemView.setOnLongClickListener(v -> {
            listener.onMore(video);
            return true;
        });
    }

    // Artista y, si el texto secundario trae las vistas, " · N reproducciones" tal como las da YouTube (ya traducidas)
    private static void bindSubtitle(TextView view, Video video) {
        String artist = video.getAuthor();
        if (artist != null) {
            artist = artist.replace(" - Topic", ""); // canales automáticos de música: «Artista - Topic»
        }

        String views = null;
        CharSequence second = video.getSecondTitle();
        if (second != null) {
            String text = second.toString();
            int from = 0;
            while (from <= text.length()) {
                int end = text.indexOf(Video.TERTIARY_TEXT_DELIM, from);
                if (end < 0) {
                    end = text.length();
                }
                String part = text.substring(from, end).trim();
                if (isViews(part)) {
                    views = part;
                    break;
                }
                from = end + 1;
            }
        }

        String line;
        if (artist == null || artist.isEmpty() || "null".equals(artist)) {
            line = views;
        } else {
            line = views != null ? artist + " · " + views : artist;
        }
        view.setText(line);
    }

    // Empieza en dígito y nombra «vistas» en los idiomas habituales (sin regex: corre en cada fila)
    private static boolean isViews(String part) {
        if (part.isEmpty() || !Character.isDigit(part.charAt(0))) {
            return false;
        }
        String p = part.toLowerCase();
        return p.contains("view") || p.contains("reprod") || p.contains("visualiz") || p.contains("vues") || p.contains("aufruf");
    }
}
