package com.liskovsoft.smartyoutubetv2.mobile;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.drawable.Drawable;
import android.media.AudioManager;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.IBinder;
import android.os.PowerManager;
import android.support.v4.media.MediaMetadataCompat;
import android.support.v4.media.session.MediaControllerCompat;
import android.support.v4.media.session.MediaSessionCompat;
import android.support.v4.media.session.PlaybackStateCompat;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;
import androidx.core.app.ServiceCompat;
import androidx.core.content.ContextCompat;

import com.bumptech.glide.Glide;
import com.bumptech.glide.request.target.CustomTarget;
import com.bumptech.glide.request.transition.Transition;
import com.liskovsoft.sharedutils.mylogger.Log;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.manager.PlayerConstants;
import com.liskovsoft.smartyoutubetv2.common.app.views.PlaybackView;
import com.liskovsoft.smartyoutubetv2.common.app.views.ViewManager;
import com.liskovsoft.smartyoutubetv2.common.prefs.PlayerData;

/**
 * Servicio en primer plano del audio en segundo plano: muestra la notificación de medios (también en la pantalla de
 * bloqueo) con anterior / play-pausa / siguiente y mantiene vivo el proceso con la pantalla apagada.<br/>
 * El player y la MediaSession son de PlaybackFragment; aquí solo se reflejan. Todo es por eventos de la sesión
 * (estado y metadatos), sin sondeos.<br/>
 * Android 14: el servicio se arranca desde PlaybackFragment mientras la pantalla está visible y reproduce.
 */
public class MobilePlaybackService extends Service {
    private static final String TAG = MobilePlaybackService.class.getSimpleName();
    private static final String CHANNEL_ID = "playback";
    private static final int NOTIFICATION_ID = 1001;
    private static final String ACTION_PREV = "org.smarttube.mobile.PREV";
    private static final String ACTION_NEXT = "org.smarttube.mobile.NEXT";
    private static final String ACTION_TOGGLE = "org.smarttube.mobile.TOGGLE";
    private static final String ACTION_DISMISS = "org.smarttube.mobile.DISMISS";
    private static final int ART_SIZE_PX = 256;

    /** Sesión viva de PlaybackFragment (mismo proceso). null cuando no hay player. */
    private static MediaSessionCompat sSession;
    private static MobilePlaybackService sInstance;

    private MediaControllerCompat mController;
    private boolean mForeground;
    // Al terminar un tema el estado pasa un instante por STOPPED/NONE antes de cargar el siguiente. Si en ese hueco se suelta
    // el primer plano, el siguiente tema (cargado con la pantalla bloqueada) ya no puede recuperarlo: Android 12+ no deja
    // arrancar un servicio en primer plano desde segundo plano, y el proceso queda sin protección y se congela
    private static final long END_GAP_MS = 15_000;
    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private final Runnable mDropForeground = this::refreshNow;
    private Bitmap mArt;
    private String mArtUrl;
    private CustomTarget<Bitmap> mArtTarget;
    private PowerManager.WakeLock mWakeLock;
    private WifiManager.WifiLock mWifiLock;
    private boolean mNoisyRegistered;

    private final MediaControllerCompat.Callback mCallback = new MediaControllerCompat.Callback() {
        @Override
        public void onPlaybackStateChanged(PlaybackStateCompat state) {
            refresh();
        }

        @Override
        public void onMetadataChanged(MediaMetadataCompat metadata) {
            loadArt(metadata);
            refresh();
        }
    };

    // Auriculares desconectados: pausa, como cualquier reproductor
    private final BroadcastReceiver mNoisyReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (mController != null) {
                mController.getTransportControls().pause();
            }
        }
    };

    // ---- API para PlaybackFragment ----

    /** El audio de videos normales solo sigue en segundo plano si «En marcha» está activado (ajuste de common). */
    static boolean isVideoBackgroundEnabled(Context context) {
        return PlayerData.instance(context).getBackgroundMode() == PlayerConstants.BACKGROUND_MODE_SOUND;
    }

    /** Sesión nueva (o null al liberarla): si el servicio ya corre, se vuelve a enlazar. */
    static void setSession(@Nullable MediaSessionCompat session) {
        sSession = session;
        if (sInstance != null) {
            sInstance.bindSession();
        }
    }

    static boolean isRunning() {
        return sInstance != null;
    }

    static void start(Context context) {
        try {
            ContextCompat.startForegroundService(context, new Intent(context, MobilePlaybackService.class));
        } catch (RuntimeException e) {
            // Android 12+: no se puede arrancar en primer plano desde segundo plano; el audio sigue igual sin notificación
            Log.e(TAG, "No se pudo arrancar el servicio: %s", e.getMessage());
        }
    }

    static void stop(Context context) {
        context.stopService(new Intent(context, MobilePlaybackService.class));
    }

    // ---- Ciclo de vida ----

    @Override
    public void onCreate() {
        super.onCreate();
        sInstance = this;
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel channel = new NotificationChannel(CHANNEL_ID, getString(R.string.playback_channel), NotificationManager.IMPORTANCE_LOW);
            channel.setShowBadge(false);
            getSystemService(NotificationManager.class).createNotificationChannel(channel);
        }
        bindSession();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : null;
        if (action != null && mController != null) {
            MediaControllerCompat.TransportControls controls = mController.getTransportControls();
            switch (action) {
                case ACTION_PREV:
                    controls.skipToPrevious();
                    break;
                case ACTION_NEXT:
                    controls.skipToNext();
                    break;
                case ACTION_TOGGLE:
                    if (isPlaying()) {
                        controls.pause();
                    } else {
                        controls.play();
                    }
                    break;
                case ACTION_DISMISS:
                    // Notificación descartada en pausa: ya no hace falta el servicio
                    if (!isPlaying()) {
                        stopSelf();
                        PlaybackFragment.closeIfHidden(); // con el reproductor escondido, cerrar la música también quita el mini reproductor
                    }
                    return START_NOT_STICKY;
                default:
                    break;
            }
        }

        if (action == null) {
            // Cada startForegroundService exige llamar a startForeground enseguida, aunque ya estuviera en primer plano
            startForegroundSafe(buildNotification());
            if (isPlaying()) {
                acquireLocks();
            } else {
                // Arranque sin reproducir: se cumple con startForeground y se suelta para que sea descartable
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_DETACH);
                mForeground = false;
            }
        } else {
            refresh();
        }
        return START_NOT_STICKY; // si el sistema lo mata no tiene sentido resucitarlo sin player
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        // La app se cerró desde recientes: pausa y fuera notificación
        if (mController != null) {
            mController.getTransportControls().pause();
        }
        stopSelf();
    }

    @Override
    public void onDestroy() {
        sInstance = null;
        mHandler.removeCallbacks(mDropForeground);
        unbindController();
        releaseLocks();
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE);
        if (mArtTarget != null) {
            Glide.with(getApplicationContext()).clear(mArtTarget);
            mArtTarget = null;
        }
        super.onDestroy();
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    // ---- Sesión ----

    private void bindSession() {
        unbindController();
        if (sSession == null) {
            return;
        }
        mController = new MediaControllerCompat(this, sSession.getSessionToken());
        mController.registerCallback(mCallback);
        loadArt(mController.getMetadata());
        refresh();
    }

    private void unbindController() {
        if (mController != null) {
            mController.unregisterCallback(mCallback);
            mController = null;
        }
    }

    private boolean isPlaying() {
        PlaybackStateCompat state = mController != null ? mController.getPlaybackState() : null;
        if (state == null) {
            return false;
        }
        int s = state.getState();
        return s == PlaybackStateCompat.STATE_PLAYING || s == PlaybackStateCompat.STATE_BUFFERING;
    }

    /** Reproduciendo: primer plano y bloqueos; en pausa: la notificación se puede descartar y se sueltan los bloqueos. */
    private void refresh() {
        if (mController == null) {
            return;
        }
        if (isEndGap() && mForeground) {
            mHandler.removeCallbacks(mDropForeground);
            mHandler.postDelayed(mDropForeground, END_GAP_MS);
            notifyQuietly(buildNotification());
            return;
        }
        refreshNow();
    }

    /** STOPPED/NONE con la sesión viva: fin de tema, probablemente el siguiente ya viene. */
    private boolean isEndGap() {
        PlaybackStateCompat state = mController != null ? mController.getPlaybackState() : null;
        int s = state != null ? state.getState() : PlaybackStateCompat.STATE_NONE;
        return s == PlaybackStateCompat.STATE_STOPPED || s == PlaybackStateCompat.STATE_NONE;
    }

    private void refreshNow() {
        if (mController == null) {
            return;
        }
        mHandler.removeCallbacks(mDropForeground);
        boolean playing = isPlaying();
        Notification notification = buildNotification();
        if (playing) {
            if (!mForeground) {
                startForegroundSafe(notification);
            } else {
                notifyQuietly(notification);
            }
            acquireLocks();
        } else {
            if (mForeground) {
                // false = deja la notificación visible pero descartable
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_DETACH);
                mForeground = false;
            }
            notifyQuietly(notification);
            releaseLocks();
        }
    }

    private void startForegroundSafe(Notification notification) {
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
            } else {
                startForeground(NOTIFICATION_ID, notification);
            }
            mForeground = true;
        } catch (RuntimeException e) {
            // Android 12+: reanudar desde segundo plano puede no estar permitido; se deja solo la notificación
            Log.e(TAG, "No se pudo pasar a primer plano: %s", e.getMessage());
            notifyQuietly(notification);
        }
    }

    private void notifyQuietly(Notification notification) {
        try {
            getSystemService(NotificationManager.class).notify(NOTIFICATION_ID, notification);
        } catch (RuntimeException e) {
            Log.e(TAG, "No se pudo mostrar la notificación: %s", e.getMessage());
        }
    }

    // ---- Notificación ----

    private Notification buildNotification() {
        MediaMetadataCompat md = mController != null ? mController.getMetadata() : null;
        boolean playing = isPlaying();

        // El reproductor es una capa de MainActivity: se abre con el extra que ViewManager también usa
        Intent open = new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT | Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(ViewManager.EXTRA_SHOW_OVERLAY, PlaybackView.class.getName());
        PendingIntent contentIntent = PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);

        NotificationCompat.Builder builder = new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_audiotrack)
                .setContentTitle(md != null ? md.getString(MediaMetadataCompat.METADATA_KEY_TITLE) : null)
                .setContentText(md != null ? md.getString(MediaMetadataCompat.METADATA_KEY_ARTIST) : null)
                .setLargeIcon(mArt)
                .setContentIntent(contentIntent)
                .setDeleteIntent(servicePendingIntent(ACTION_DISMISS))
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setOngoing(playing)
                .addAction(android.R.drawable.ic_media_previous, getString(R.string.playback_prev), servicePendingIntent(ACTION_PREV))
                .addAction(playing ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play,
                        getString(playing ? R.string.playback_pause : R.string.playback_play), servicePendingIntent(ACTION_TOGGLE))
                .addAction(android.R.drawable.ic_media_next, getString(R.string.playback_next), servicePendingIntent(ACTION_NEXT))
                .setStyle(new androidx.media.app.NotificationCompat.MediaStyle()
                        .setMediaSession(sSession != null ? sSession.getSessionToken() : null)
                        .setShowActionsInCompactView(0, 1, 2));
        return builder.build();
    }

    private PendingIntent servicePendingIntent(String action) {
        Intent intent = new Intent(this, MobilePlaybackService.class).setAction(action);
        return PendingIntent.getService(this, 0, intent, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    /** Miniatura de la notificación: se baja una vez por video (la URL cambia con el video) y se vuelve a publicar. */
    private void loadArt(@Nullable MediaMetadataCompat md) {
        String url = md != null ? md.getString(MediaMetadataCompat.METADATA_KEY_ALBUM_ART_URI) : null;
        if (url == null || url.equals(mArtUrl)) {
            return;
        }
        mArtUrl = url;
        mArt = null;
        Context app = getApplicationContext();
        if (mArtTarget != null) {
            Glide.with(app).clear(mArtTarget);
        }
        mArtTarget = new CustomTarget<Bitmap>(ART_SIZE_PX, ART_SIZE_PX) {
            @Override
            public void onResourceReady(@NonNull Bitmap resource, @Nullable Transition<? super Bitmap> transition) {
                mArt = resource;
                refresh();
            }

            @Override
            public void onLoadCleared(@Nullable Drawable placeholder) {
            }
        };
        Glide.with(app).asBitmap().load(url).into(mArtTarget);
    }

    // ---- Bloqueos y auriculares ----

    private void acquireLocks() {
        // Con la pantalla apagada la CPU y el Wi-Fi se duermen y el streaming se corta
        if (mWakeLock == null) {
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            mWakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "SmartTubeMobile:playback");
            mWakeLock.setReferenceCounted(false);
        }
        if (!mWakeLock.isHeld()) {
            mWakeLock.acquire();
        }
        if (mWifiLock == null) {
            WifiManager wm = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wm != null) {
                mWifiLock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "SmartTubeMobile:playback");
                mWifiLock.setReferenceCounted(false);
            }
        }
        if (mWifiLock != null && !mWifiLock.isHeld()) {
            mWifiLock.acquire();
        }
        if (!mNoisyRegistered) {
            registerReceiver(mNoisyReceiver, new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY));
            mNoisyRegistered = true;
        }
    }

    private void releaseLocks() {
        if (mWakeLock != null && mWakeLock.isHeld()) {
            mWakeLock.release();
        }
        if (mWifiLock != null && mWifiLock.isHeld()) {
            mWifiLock.release();
        }
        if (mNoisyRegistered) {
            unregisterReceiver(mNoisyReceiver);
            mNoisyRegistered = false;
        }
    }
}
