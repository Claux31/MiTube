package com.liskovsoft.smartyoutubetv2.mobile;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.HashSet;
import java.util.Set;

/**
 * Listas del usuario marcadas como música. SharedPreferences propias del módulo móvil;
 * se leen una sola vez y se mantienen en memoria.
 */
final class MusicLists {
    private static final String PREFS = "mobile_music_lists";
    private static final String KEY = "ids";
    private static MusicLists sInstance;

    private final SharedPreferences mPrefs;
    private final Set<String> mIds;

    private MusicLists(Context context) {
        mPrefs = context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        mIds = new HashSet<>(mPrefs.getStringSet(KEY, new HashSet<>()));
    }

    static synchronized MusicLists get(Context context) {
        if (sInstance == null) {
            sInstance = new MusicLists(context);
        }
        return sInstance;
    }

    boolean isMarked(String id) {
        return id != null && mIds.contains(id);
    }

    boolean hasAny() {
        return !mIds.isEmpty();
    }

    /** Marca o desmarca; devuelve true si quedó marcada. */
    boolean toggle(String id) {
        boolean marked = !mIds.remove(id);
        if (marked) {
            mIds.add(id);
        }
        // Copia: getStringSet exige no modificar el conjunto guardado
        mPrefs.edit().putStringSet(KEY, new HashSet<>(mIds)).apply();
        return marked;
    }
}
