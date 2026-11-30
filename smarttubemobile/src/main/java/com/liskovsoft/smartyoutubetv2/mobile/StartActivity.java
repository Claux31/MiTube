package com.liskovsoft.smartyoutubetv2.mobile;

import android.content.Intent;
import android.content.res.Configuration;
import android.os.Bundle;
import android.util.DisplayMetrics;
import android.widget.Button;
import android.widget.TextView;

import com.liskovsoft.smartyoutubetv2.common.app.presenters.SplashPresenter;
import com.liskovsoft.smartyoutubetv2.common.app.views.SplashView;
import com.liskovsoft.smartyoutubetv2.common.misc.MotherActivity;

/**
 * Pantalla provisional de la Fase 1: comprueba que el módulo compila, instala y arranca,
 * que el tema móvil se aplica y que MotherActivity (decisión A) funciona en el teléfono.<br/>
 * Muestra las métricas de pantalla que usa la app y las reales, para detectar problemas al rotar.<br/>
 * Fase 2: además implementa SplashView (igual que SplashActivity de TV).
 */
public class StartActivity extends MotherActivity implements SplashView {
    private TextView mInfo;
    private int mTaps;
    private Intent mNewIntent;
    private SplashPresenter mPresenter;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        setContentView(R.layout.activity_start);

        mInfo = findViewById(R.id.info);
        Button button = findViewById(R.id.test_button);
        button.setOnClickListener(v -> {
            mTaps++;
            button.setText(getString(R.string.start_button_tapped, mTaps));
        });

        showMetrics();

        // Igual que SplashActivity (TV)
        mNewIntent = getIntent();

        mPresenter = SplashPresenter.instance(this);
        mPresenter.setView(this);
        mPresenter.onViewInitialized();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);

        mNewIntent = intent;

        mPresenter.onViewInitialized();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        mPresenter.onViewDestroyed();
    }

    @Override
    public Intent getNewIntent() {
        return mNewIntent;
    }

    @Override
    public void finishView() {
        try {
            finish();
        } catch (NullPointerException e) {
            // Mismo try/catch que TV: falla interna de Android al cerrar la Activity
            e.printStackTrace();
        }
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig); // MotherActivity vuelve a aplicar su densidad aquí
        showMetrics();
    }

    /**
     * MotherActivity fuerza aquí el tema de color de TV. En móvil no se usa.
     */
    @Override
    protected void initTheme() {
        // NOP
    }

    private void showMetrics() {
        // Métricas que ve la app (MotherActivity las reemplaza por unas en caché)
        DisplayMetrics app = getResources().getDisplayMetrics();

        // Métricas reales de la pantalla en este momento
        DisplayMetrics real = new DisplayMetrics();
        getWindowManager().getDefaultDisplay().getMetrics(real);

        mInfo.setText(getString(R.string.start_info,
                app.widthPixels, app.heightPixels, app.density, app.widthPixels / app.density, app.heightPixels / app.density,
                real.widthPixels, real.heightPixels, real.density,
                BuildConfig.APPLICATION_ID));
    }
}
