package com.liskovsoft.smartyoutubetv2.mobile;

import android.os.Build;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;

import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.liskovsoft.smartyoutubetv2.common.misc.MotherActivity;

/**
 * Base de las pantallas móviles con barras del sistema visibles.<br/>
 * MotherActivity#onResume (MotherActivity.java:219) llama a Helpers.makeActivityFullscreen2 cuando
 * GeneralData.isFullscreenModeEnabled() es true (por defecto lo es, GeneralData.java:646): esconde las barras
 * y activa banderas inmersivas/translúcidas pensadas para TV. En el móvil eso deja la interfaz bajo la barra
 * de estado y la de navegación (y desde target 35 Android además dibuja de borde a borde por obligación).<br/>
 * Aquí se deshace eso después de MotherActivity y, por si el sistema igual dibuja bajo las barras,
 * se aplican los insets como padding al contenido.
 */
public abstract class MobileActivity extends MotherActivity {
    // Tema con el que se creó esta pantalla: si cambia en Ajustes, al volver se recrea
    private int mThemeMode;
    // Idioma/región con los que se creó: si cambian en Ajustes, al volver se recrea (el idioma entra en attachBaseContext)
    private String mLocaleTag;

    @Override
    protected void attachBaseContext(android.content.Context base) {
        mThemeMode = MobileSettings.getThemeMode(base);
        mLocaleTag = currentLocaleTag(base);
        // Antes del envoltorio de idioma de MotherActivity
        super.attachBaseContext(MobileSettings.wrap(base));
    }

    @Override
    protected void onCreate(android.os.Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        // MotherActivity#initEdgeSlide adjunta Slidr (deslizar desde el borde izquierdo = atrás, pensado para
        // TV/autos) cuando el sistema no usa navegación por gestos. Su zona es el 18 % del ancho y, con
        // partial(true), al soltar deja TODA la pantalla corrida a la derecha (un hueco negro que crece con
        // cada gesto). Choca con el menú lateral y en el móvil el atrás ya lo da el sistema: se bloquea.
        View panel = getWindow().getDecorView() instanceof android.view.ViewGroup
                ? ((android.view.ViewGroup) getWindow().getDecorView()).getChildAt(0) : null;
        if (panel instanceof com.r0adkll.slidr.widget.SliderPanel) {
            ((com.r0adkll.slidr.widget.SliderPanel) panel).getDefaultInterface().lock();
        }
    }

    @Override
    public void setContentView(int layoutResID) {
        super.setContentView(layoutResID);
        applyInsetsPadding();
    }

    @Override
    public void setContentView(View view) {
        super.setContentView(view);
        applyInsetsPadding();
    }

    @Override
    protected void onResume() {
        super.onResume();

        if (mThemeMode != MobileSettings.getThemeMode(this) || !mLocaleTag.equals(currentLocaleTag(this))) {
            recreate();
            return;
        }

        // Debe ir DESPUÉS de super.onResume(): ahí es donde MotherActivity esconde las barras
        restoreSystemBars(this);
    }

    private static String currentLocaleTag(android.content.Context context) {
        java.util.Locale locale = com.liskovsoft.sharedutils.locale.LocaleUpdater.getSavedLocale(context);
        return locale != null ? locale.toLanguageTag() : "";
    }

    /**
     * Deshace lo que hace Helpers.makeActivityFullscreen2 (sharedutils Helpers.java:658-683).
     */
    @SuppressWarnings("deprecation")
    static void restoreSystemBars(android.app.Activity activity) {
        Window window = activity.getWindow();

        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(true);
            WindowInsetsController controller = window.getInsetsController();
            if (controller != null) {
                controller.show(WindowInsets.Type.systemBars());
            }
        } else {
            window.getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_VISIBLE);
        }

        window.clearFlags(WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS | WindowManager.LayoutParams.FLAG_TRANSLUCENT_NAVIGATION);
    }

    /**
     * Padding = barras del sistema + recorte de pantalla, solo en la raíz del contenido.
     * Si el sistema ya acomoda las barras (decorFitsSystemWindows), los insets llegan en cero y no suma nada.
     */
    private void applyInsetsPadding() {
        View content = findViewById(android.R.id.content);

        ViewCompat.setOnApplyWindowInsetsListener(content, (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });
        ViewCompat.requestApplyInsets(content);
    }
}
