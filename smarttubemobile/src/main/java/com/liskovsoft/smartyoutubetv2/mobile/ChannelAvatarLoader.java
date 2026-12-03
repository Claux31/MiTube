package com.liskovsoft.smartyoutubetv2.mobile;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.util.LruCache;

import com.liskovsoft.googleapi.service.YouTubeDataService;
import com.liskovsoft.googleapi.youtubedata3.impl.ItemMetadata;
import com.liskovsoft.mediaserviceinterfaces.ChannelGroupService;
import com.liskovsoft.mediaserviceinterfaces.data.ItemGroup;
import com.liskovsoft.youtubeapi.service.YouTubeServiceManager;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import io.reactivex.schedulers.Schedulers;

/**
 * Foto de canal a partir de su channelId. Los tiles del feed no la traen, así que se pide aparte:
 * 1) caché en memoria (persistida en SharedPreferences), 2) caché de suscripciones de MediaServiceCore (sin red),
 * 3) YouTube Data API (YouTubeDataService.getChannelMetadata) en lotes de hasta 50 canales por petición,
 * máximo 3 en vuelo. Los tiles del feed tampoco traen channelId: con la clave "v:<videoId>" se resuelve antes el canal
 * con YouTubeDataService.getVideoMetadata (también por lotes de 50) y luego se sigue como un canal normal. Todo el estado se toca solo desde el hilo principal; la red va por Rx en el hilo io.
 */
final class ChannelAvatarLoader {
    interface Callback {
        void onAvatar(String channelId, String url);
    }

    private static final String TAG = "ChannelAvatar";
    /** Prefijo de la clave cuando solo se conoce el video: "v:<videoId>" */
    static final String VIDEO_PREFIX = "v:";
    private static final String PREFS = "channel_avatars";
    private static final String KEY_DATA = "data";
    private static final String SUBSCRIPTIONS_GROUP_ID = "1000"; // ver ChannelGroupServiceImpl
    private static final int MAX_ENTRIES = 1000;
    private static final int MAX_INFLIGHT = 3;
    private static final int BATCH = 50;
    // Espera corta para juntar en una sola petición los canales de varios binds seguidos
    private static final long FLUSH_DELAY_MS = 150;

    private static ChannelAvatarLoader sInstance;

    private final SharedPreferences mPrefs;
    private final Handler mMain = new Handler(Looper.getMainLooper());
    private final LruCache<String, String> mCache = new LruCache<>(MAX_ENTRIES);
    private final Set<String> mFailed = new HashSet<>(); // no se repiten en la misma sesión
    private final Map<String, List<Callback>> mPending = new HashMap<>();
    private final ArrayDeque<String> mQueue = new ArrayDeque<>();
    private final ArrayDeque<String> mVideoQueue = new ArrayDeque<>();
    private final Map<String, String> mVideoChannel = new HashMap<>(); // videoId -> channelId, solo sesión
    private int mInflight;
    private boolean mFlushScheduled;

    static synchronized ChannelAvatarLoader instance(Context context) {
        if (sInstance == null) {
            sInstance = new ChannelAvatarLoader(context.getApplicationContext());
        }
        return sInstance;
    }

    private ChannelAvatarLoader(Context context) {
        mPrefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String data = mPrefs.getString(KEY_DATA, null);
        if (data != null) {
            for (String line : data.split("\n")) {
                int tab = line.indexOf('\t');
                if (tab > 0 && tab < line.length() - 1) {
                    mCache.put(line.substring(0, tab), line.substring(tab + 1));
                }
            }
        }
    }

    /** URL conocida sin red (memoria o suscripciones), o null. Solo hilo principal. */
    String get(String key) {
        String channelId = key;
        if (key.startsWith(VIDEO_PREFIX)) {
            channelId = mVideoChannel.get(key.substring(VIDEO_PREFIX.length()));
            if (channelId == null) {
                return null;
            }
        }
        String url = mCache.get(channelId);
        if (url != null || mPending.containsKey(channelId) || mFailed.contains(channelId)) {
            return url;
        }
        return fromSubscriptions(channelId);
    }

    private String fromSubscriptions(String channelId) {
        try {
            ChannelGroupService service = YouTubeServiceManager.instance().getChannelGroupService();
            ItemGroup group = service != null ? service.findChannelGroupById(SUBSCRIPTIONS_GROUP_ID) : null;
            ItemGroup.Item item = group != null ? group.findItem(channelId) : null;
            String url = item != null ? item.getIconUrl() : null;
            if (url != null) {
                mCache.put(channelId, url);
            }
            return url;
        } catch (Exception e) {
            return null;
        }
    }

    /** Pide la foto; el callback llega en el hilo principal. Peticiones repetidas del mismo canal se juntan. */
    void request(String channelId, Callback callback) {
        if (mFailed.contains(channelId)) {
            return;
        }
        List<Callback> callbacks = mPending.get(channelId);
        if (callbacks != null) {
            callbacks.add(callback);
            return;
        }
        callbacks = new ArrayList<>(2);
        callbacks.add(callback);
        mPending.put(channelId, callbacks);
        (channelId.startsWith(VIDEO_PREFIX) ? mVideoQueue : mQueue).add(channelId);
        if (!mFlushScheduled) {
            mFlushScheduled = true;
            mMain.postDelayed(this::flush, FLUSH_DELAY_MS);
        }
    }

    private void flush() {
        mFlushScheduled = false;
        while (mInflight < MAX_INFLIGHT && !(mQueue.isEmpty() && mVideoQueue.isEmpty())) {
            ArrayDeque<String> queue = mVideoQueue.isEmpty() ? mQueue : mVideoQueue;
            List<String> batch = new ArrayList<>(Math.min(BATCH, queue.size()));
            while (batch.size() < BATCH && !queue.isEmpty()) {
                batch.add(queue.poll());
            }
            if (queue == mVideoQueue) {
                fetchVideos(batch);
            } else {
                fetchChannels(batch);
            }
        }
    }

    @SuppressWarnings("unchecked")
    private void fetchChannels(List<String> batch) {
        mInflight++;
        Log.d(TAG, "peticion de " + batch.size() + " canales");
        final List<ItemMetadata>[] result = new List[1];
        try {
            YouTubeDataService.getChannelMetadata(batch.toArray(new String[0]))
                    .subscribeOn(Schedulers.io())
                    .subscribe(
                            list -> result[0] = list,
                            error -> mMain.post(() -> onChannels(batch, null)),
                            () -> mMain.post(() -> onChannels(batch, result[0])));
        } catch (Exception e) {
            onChannels(batch, null);
        }
    }

    @SuppressWarnings("unchecked")
    private void fetchVideos(List<String> keys) {
        mInflight++;
        Log.d(TAG, "peticion de " + keys.size() + " videos");
        String[] ids = new String[keys.size()];
        for (int i = 0; i < ids.length; i++) {
            ids[i] = keys.get(i).substring(VIDEO_PREFIX.length());
        }
        final List<ItemMetadata>[] result = new List[1];
        try {
            YouTubeDataService.getVideoMetadata(ids)
                    .subscribeOn(Schedulers.io())
                    .subscribe(
                            list -> result[0] = list,
                            error -> mMain.post(() -> onVideos(keys, null)),
                            () -> mMain.post(() -> onVideos(keys, result[0])));
        } catch (Exception e) {
            onVideos(keys, null);
        }
    }

    /** Respuesta de videos: se aprende su canal y los que no tengan foto conocida pasan a la cola de canales. */
    private void onVideos(List<String> keys, List<ItemMetadata> items) {
        mInflight--;
        if (items != null) {
            for (ItemMetadata item : items) {
                if (item.getVideoId() != null && item.getChannelId() != null) {
                    mVideoChannel.put(item.getVideoId(), item.getChannelId());
                }
            }
        }
        boolean queued = false;
        for (String key : keys) {
            List<Callback> callbacks = mPending.remove(key);
            String channelId = mVideoChannel.get(key.substring(VIDEO_PREFIX.length()));
            if (channelId == null) {
                mFailed.add(key);
                continue;
            }
            String url = get(channelId);
            if (url != null) {
                if (callbacks != null) {
                    for (Callback cb : callbacks) {
                        cb.onAvatar(key, url);
                    }
                }
                continue;
            }
            if (callbacks != null) {
                for (Callback cb : callbacks) {
                    request(channelId, (id, u) -> cb.onAvatar(key, u));
                }
                queued = true;
            }
        }
        Log.d(TAG, "videos resueltos: " + keys.size() + (queued ? ", faltan fotos" : ""));
        flush();
    }

    private void onChannels(List<String> batch, List<ItemMetadata> items) {
        mInflight--;
        Map<String, String> found = new HashMap<>();
        if (items != null) {
            for (ItemMetadata item : items) {
                if (item.getChannelId() != null && item.getCardImageUrl() != null) {
                    found.put(item.getChannelId(), item.getCardImageUrl());
                }
            }
        }
        for (String id : batch) {
            String url = found.get(id);
            List<Callback> callbacks = mPending.remove(id);
            if (url == null) {
                mFailed.add(id);
                continue;
            }
            mCache.put(id, url);
            if (callbacks != null) {
                for (Callback cb : callbacks) {
                    cb.onAvatar(id, url);
                }
            }
        }
        Log.d(TAG, "respuesta: " + found.size() + "/" + batch.size());
        if (!found.isEmpty()) {
            persist();
        }
        flush();
    }

    /** Un solo apply() por lote de respuesta, nunca por bind. */
    private void persist() {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : mCache.snapshot().entrySet()) {
            sb.append(e.getKey()).append('\t').append(e.getValue()).append('\n');
        }
        mPrefs.edit().putString(KEY_DATA, sb.toString()).apply();
    }
}
