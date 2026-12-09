package com.liskovsoft.smartyoutubetv2.mobile;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;

import androidx.appcompat.app.AppCompatDelegate;

/**
 * Ajustes propios de la app móvil que no existen en :common (por ahora, el tema).
 * Van en SharedPreferences aparte para no tocar el formato de las prefs de :common.
 */
final class MobileSettings {
    static final int THEME_SYSTEM = 0;
    static final int THEME_LIGHT = 1;
    static final int THEME_DARK = 2;

    private static final String PREFS = "mobile_settings";
    private static final String KEY_THEME = "theme_mode";

    // Caché en memoria: se consulta en cada attachBaseContext y no hace falta leer el disco cada vez
    private static int sTheme = -1;

    private MobileSettings() {
    }

    static int getThemeMode(Context context) {
        if (sTheme == -1) {
            sTheme = context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(KEY_THEME, THEME_SYSTEM);
        }
        return sTheme;
    }

    static void setThemeMode(Context context, int mode) {
        sTheme = mode;
        context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt(KEY_THEME, mode).apply();
        applyDefaultNightMode(mode);
    }

    /** Para componentes AppCompat (diálogos); las Activity de la app no lo son y usan {@link #wrap}. */
    static void applyDefaultNightMode(int mode) {
        AppCompatDelegate.setDefaultNightMode(mode == THEME_LIGHT ? AppCompatDelegate.MODE_NIGHT_NO
                : mode == THEME_DARK ? AppCompatDelegate.MODE_NIGHT_YES : AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM);
    }

    /**
     * Las Activity heredan de FragmentActivity (no AppCompatActivity), así que AppCompatDelegate no les cambia
     * el modo noche: se fuerza el bit de noche de uiMode en su contexto, antes de inflar nada.
     */
    static Context wrap(Context base) {
        int mode = getThemeMode(base);
        if (mode == THEME_SYSTEM) {
            return base;
        }
        Configuration config = new Configuration(base.getResources().getConfiguration());
        config.uiMode = (config.uiMode & ~Configuration.UI_MODE_NIGHT_MASK)
                | (mode == THEME_DARK ? Configuration.UI_MODE_NIGHT_YES : Configuration.UI_MODE_NIGHT_NO);
        return base.createConfigurationContext(config);
    }
}
