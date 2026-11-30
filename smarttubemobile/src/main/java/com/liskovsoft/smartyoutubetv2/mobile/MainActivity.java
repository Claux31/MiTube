package com.liskovsoft.smartyoutubetv2.mobile;

import android.graphics.drawable.ColorDrawable;
import android.os.Bundle;

import com.liskovsoft.smartyoutubetv2.common.utils.Utils;

/**
 * Contenedor móvil de la pantalla principal. Equivale a BrowseActivity (TV).<br/>
 * El BrowseView lo implementa el BrowseFragment que contiene (igual que en TV).
 */
public class MainActivity extends MobileActivity {
    // Debe ser un campo: ViewManager guarda los Runnable en un WeakHashSet
    private final Runnable mOnFinish = () -> Utils.forceFinishTheApp(this);

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        // Tema oscuro de la navegación: fondo y barras del sistema oscuros (el tema base sigue al sistema)
        getWindow().setBackgroundDrawable(new ColorDrawable(0xFF0F0F0F));
        getWindow().setStatusBarColor(0xFF0F0F0F);
        getWindow().setNavigationBarColor(0xFF0F0F0F);

        setContentView(R.layout.activity_main);
    }

    @Override
    protected void onResume() {
        super.onResume();

        // Imprescindible: sin esto ViewManager.getTopView() devuelve null
        getViewManager().addTop(this);
    }

    /**
     * MotherActivity fuerza aquí el tema de color de TV. En móvil no se usa.
     */
    @Override
    protected void initTheme() {
        // NOP
    }

    @Override
    public void finish() {
        if (!getViewManager().hasParentView(this)) {
            // Es la raíz: salir de la app
            getViewManager().addOnFinish(mOnFinish);
            Utils.properlyFinishTheApp(this);
        } else {
            finishReally();
        }
    }

    @Override
    public void finishReally() {
        // Línea obligatoria en TV: corrige el orden de las vistas
        getViewManager().startParentView(this);
        super.finishReally();
    }
}