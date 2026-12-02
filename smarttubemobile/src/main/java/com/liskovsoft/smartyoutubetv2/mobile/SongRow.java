package com.liskovsoft.smartyoutubetv2.mobile;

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
        }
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
