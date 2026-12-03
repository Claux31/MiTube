package com.liskovsoft.smartyoutubetv2.mobile;

import android.content.Context;
import android.os.Bundle;
import android.os.ResultReceiver;
import android.support.v4.media.MediaMetadataCompat;
import android.support.v4.media.session.MediaSessionCompat;
import android.support.v4.media.session.PlaybackStateCompat;

import androidx.annotation.Nullable;

import com.google.android.exoplayer2.ControlDispatcher;
import com.google.android.exoplayer2.Player;
import com.google.android.exoplayer2.ext.mediasession.MediaSessionConnector;
import com.liskovsoft.sharedutils.helpers.Helpers;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.PlaybackPresenter;
import com.liskovsoft.smartyoutubetv2.common.app.views.PlaybackView;

/**
 * MediaSession del reproductor móvil: es lo que muestran la notificación y la pantalla de bloqueo, y recibe los botones
 * de auriculares. Adaptada de PlaybackFragment#createMediaSession (TV). Vive igual que el player: se crea con él y se
 * libera con él. El estado (play/pausa, posición) lo publica el connector escuchando al player, sin sondeos.
 */
final class PlaybackSession {
    private final MediaSessionCompat mSession;
    private final MediaSessionConnector mConnector;

    private PlaybackSession(MediaSessionCompat session, MediaSessionConnector connector) {
        mSession = session;
        mConnector = connector;
    }

    /** Devuelve null si el sistema no deja crear la sesión (algunos Android 9, ver TV): entonces no hay controles. */
    @Nullable
    static PlaybackSession create(Context context, Player player, PlaybackView view, PlaybackPresenter presenter) {
        MediaSessionCompat session = new MediaSessionCompat(context.getApplicationContext(), context.getPackageName());
        // Siempre activa: así sale en la pantalla de bloqueo
        session.setActive(true);
        MediaSessionConnector connector = new MediaSessionConnector(session);

        try {
            connector.setPlayer(player);
        } catch (NoSuchMethodError e) {
            // PlaybackState.Builder.setState(IJFJ) falta en algunos Android 9 (Sony)
            session.release();
            return null;
        }

        // No poner null: la notificación quedaría vacía
        connector.setMediaMetadataProvider(p -> {
            Video video = view.getVideo();
            if (video == null) {
                return null;
            }

            MediaMetadataCompat.Builder md = new MediaMetadataCompat.Builder();
            md.putString(MediaMetadataCompat.METADATA_KEY_MEDIA_ID, video.videoId);
            md.putString(MediaMetadataCompat.METADATA_KEY_TITLE, video.getTitleFull());
            md.putString(MediaMetadataCompat.METADATA_KEY_DISPLAY_TITLE, video.getTitleFull());
            // Canales automáticos de música: «Artista - Topic» (igual que SongRow)
            String artist = video.getAuthor() != null ? video.getAuthor().replace(" - Topic", "") : null;
            md.putString(MediaMetadataCompat.METADATA_KEY_ARTIST, artist);
            md.putString(MediaMetadataCompat.METADATA_KEY_DISPLAY_SUBTITLE, Helpers.toString(video.getSecondTitleFull()));
            md.putString(MediaMetadataCompat.METADATA_KEY_ALBUM_ART_URI, video.getCardImageUrl());
            // Sin duración (en vivo o aún sin cargar) la barra de progreso no aparece. El connector vuelve a
            // pedir los metadatos cuando cambia la línea de tiempo, así que se actualiza al conocerse la duración.
            long duration = view.getDurationMs();
            if (duration > 0 && !video.isLive) {
                md.putLong(MediaMetadataCompat.METADATA_KEY_DURATION, duration);
            }
            return md.build();
        });

        // Anterior / siguiente siempre disponibles: la decisión es de common (lista, cola, Mix...)
        connector.setQueueNavigator(new MediaSessionConnector.QueueNavigator() {
            @Override
            public long getSupportedQueueNavigatorActions(Player p) {
                return PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS | PlaybackStateCompat.ACTION_SKIP_TO_NEXT;
            }

            @Override
            public void onTimelineChanged(Player p) {
            }

            @Override
            public void onCurrentWindowIndexChanged(Player p) {
            }

            @Override
            public long getActiveQueueItemId(@Nullable Player p) {
                return 0;
            }

            @Override
            public void onSkipToPrevious(Player p, ControlDispatcher dispatcher) {
                presenter.onPreviousClicked();
            }

            @Override
            public void onSkipToQueueItem(Player p, ControlDispatcher dispatcher, long id) {
            }

            @Override
            public void onSkipToNext(Player p, ControlDispatcher dispatcher) {
                presenter.onNextClicked();
            }

            @Override
            public boolean onCommand(Player p, ControlDispatcher dispatcher, String command, Bundle extras, ResultReceiver cb) {
                return false;
            }
        });

        return new PlaybackSession(session, connector);
    }

    MediaSessionCompat getSession() {
        return mSession;
    }

    /** Hay un video nuevo: la notificación toma título, autor y miniatura. */
    void invalidateMetadata() {
        mConnector.invalidateMediaSessionMetadata();
    }

    void release() {
        mConnector.setPlayer(null);
        mSession.setActive(false);
        mSession.release();
    }
}
