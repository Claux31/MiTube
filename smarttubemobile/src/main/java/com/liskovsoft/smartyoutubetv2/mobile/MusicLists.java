package com.liskovsoft.smartyoutubetv2.mobile;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.Collection;
import java.util.HashSet;
import java.util.Set;

/**
 * Listas del usuario marcadas como música. SharedPreferences propias del módulo móvil;
 * se leen una sola vez y se mantienen en memoria.
 */
final class MusicLists {
    private static final String PREFS = "mobile_music_lists";
    private static final String KEY = "ids";
    private static final String KEY_CHOSEN = "chosen";
    private static MusicLists sInstance;

    private final SharedPreferences mPrefs;
    private final Set<String> mIds;
    private boolean mChosen;

    private MusicLists(Context context) {
        mPrefs = context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        mIds = new HashSet<>(mPrefs.getStringSet(KEY, new HashSet<>()));
        // Migración: quien ya tenía marcas queda en modo «elegido»
        mChosen = mPrefs.getBoolean(KEY_CHOSEN, !mIds.isEmpty());
    }

    static synchronized MusicLists get(Context context) {
        if (sInstance == null) {
            sInstance = new MusicLists(context);
        }
        return sInstance;
    }

    boolean isChosen() {
        return mChosen;
    }

    /** Sin elección previa todas cuentan como música; con elección, solo las guardadas. */
    boolean isInMusic(String id) {
        return id != null && (!mChosen || mIds.contains(id));
    }

    /** Quita una lista. Si aún no había elección, parte de todas las existentes (allKeys) menos esta. */
    void remove(String id, Collection<String> allKeys) {
        if (!mChosen) {
            mIds.clear();
            for (String k : allKeys) {
                if (k != null) {
                    mIds.add(k);
                }
            }
            mChosen = true;
        }
        mIds.remove(id);
        save();
    }

    void add(String id) {
        mIds.add(id);
        mChosen = true;
        save();
    }

    private void save() {
        // Copia: getStringSet exige no modificar el conjunto guardado
        mPrefs.edit().putStringSet(KEY, new HashSet<>(mIds)).putBoolean(KEY_CHOSEN, mChosen).apply();
    }
}
