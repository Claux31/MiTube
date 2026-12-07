package com.liskovsoft.smartyoutubetv2.mobile;

import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.View;
import android.widget.Button;
import android.widget.TextView;

import java.util.Arrays;
import java.util.List;

import androidx.browser.customtabs.CustomTabsClient;
import androidx.browser.customtabs.CustomTabsIntent;

import com.liskovsoft.sharedutils.mylogger.Log;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.SignInPresenter;
import com.liskovsoft.smartyoutubetv2.common.app.views.SignInView;
import com.liskovsoft.smartyoutubetv2.common.utils.Utils;

/**
 * Pantalla móvil de inicio de sesión de un toque. Equivale a SignInActivity + SignInFragment (TV), sin Leanback.<br/>
 * Usa el presenter contenedor (SignInPresenter), que elige YouTube o Google y le delega la vista.<br/>
 * Al llegar el código muestra un aviso; con «Entendido» abre la página de Google (con el código ya puesto) en una Custom Tab
 * a pantalla completa: esta Activity queda visible detrás y la app no pasa a segundo plano, así Samsung no le corta la red al sondeo del token.
 * El presenter sigue esperando a que el usuario confirme y llama a close() al terminar.
 */
public class SignInActivity extends MobileActivity implements SignInView {
    private static final String TAG = SignInActivity.class.getSimpleName();
    private static final String ACTION_CUSTOM_TABS_CONNECTION = "android.support.customtabs.action.CustomTabsService";

    private static final int REQUEST_CUSTOM_TAB = 1001;

    // Chrome primero: su Custom Tab es la más fiable para el flujo de Google
    private static final List<String> PREFERRED_BROWSERS = Arrays.asList("com.android.chrome", "com.chrome.beta");

    private SignInPresenter mSignInPresenter;
    private View mLoading;
    private View mMain;
    private View mErrorGroup;
    private TextView mErrorText;
    private String mOpenUrl;
    private Button mStartButton;
    private boolean mTabOpened;
    private boolean mResumed;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        setContentView(R.layout.activity_sign_in);

        mMain = findViewById(R.id.signin_main);
        mLoading = findViewById(R.id.signin_loading);
        mErrorGroup = findViewById(R.id.signin_error);
        mErrorText = findViewById(R.id.signin_error_text);

        mStartButton = findViewById(R.id.signin_start);
        mStartButton.setOnClickListener(v -> openSignInPage());
        findViewById(R.id.signin_cancel).setOnClickListener(v -> finish());
        findViewById(R.id.signin_cancel_error).setOnClickListener(v -> finish());
        findViewById(R.id.signin_retry).setOnClickListener(v -> retry());

        showLoading();

        // Igual que TV: setView en onCreate y onViewInitialized cuando la vista ya está armada
        mSignInPresenter = SignInPresenter.instance(this);
        mSignInPresenter.setView(this);
        mSignInPresenter.onViewInitialized();
    }

    @Override
    protected void onResume() {
        super.onResume();

        mResumed = true;

        // Igual que MainActivity: sin esto ViewManager no sabe que esta pantalla está arriba
        getViewManager().addTop(this);
    }

    @Override
    protected void onPause() {
        super.onPause();

        mResumed = false;
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();

        if (mSignInPresenter != null) {
            mSignInPresenter.onViewDestroyed();
        }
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
        // Siempre tiene padre (MainActivity, registrado en MobileApplication): volver a él
        finishReally();
    }

    @Override
    public void finishReally() {
        // Igual que TV: corrige el orden de las vistas en ViewManager
        getViewManager().startParentView(this);
        super.finishReally();
    }

    @Override
    public void showCode(String userCode, String signInUrl) {
        showCode(userCode, signInUrl, null);
    }

    @Override
    public void showCode(String userCode, String signInUrl, String fullSignInUrl) {
        // El presenter llama desde su observable: puede no ser el hilo principal
        runOnUiThread(() -> applyCode(userCode, signInUrl, fullSignInUrl));
    }

    private void applyCode(String userCode, String signInUrl, String fullSignInUrl) {
        if (isFinishing() || isDestroyed()) {
            return;
        }

        if (TextUtils.isEmpty(signInUrl)) {
            // YTSignInPresenter, ante un error, manda el mensaje en lugar del código y la URL vacía.
            // El detalle técnico solo va al log: en pantalla, un mensaje simple.
            Log.e(TAG, "Error de inicio de sesión: %s", userCode);
            mOpenUrl = null;
            mMain.setVisibility(View.GONE);
            mLoading.setVisibility(View.GONE);
            mErrorGroup.setVisibility(View.VISIBLE);
            mErrorText.setText(isNetworkError(userCode) ? R.string.mobile_signin_error_network : R.string.mobile_signin_error_generic);
            return;
        }

        // fullSignInUrl = youtube.com/qr/activate/<código>: lleva el código puesto
        mOpenUrl = !TextUtils.isEmpty(fullSignInUrl) ? fullSignInUrl : signInUrl;

        mErrorGroup.setVisibility(View.GONE);
        mLoading.setVisibility(View.GONE);
        mMain.setVisibility(View.VISIBLE);

        // No se abre sola: antes se avisa de qué hacer en la página de Google. Si el código llegó antes de que
        // el usuario lea, el aviso espera al toque. mStartButton ya dice «Entendido» (o «Abrir de nuevo» si ya se abrió).
    }

    @Override
    public void close() {
        runOnUiThread(() -> {
            if (!isFinishing() && !isDestroyed()) {
                if (mTabOpened && !mResumed) {
                    // Éxito con la hoja de Chrome aún encima: CLEAR_TOP cierra todo lo que hay sobre esta Activity
                    try {
                        startActivity(new Intent(this, SignInActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP));
                    } catch (RuntimeException e) {
                        Log.e(TAG, "No se pudo traer la app al frente: %s", e.getMessage());
                    }
                }
                finish();
            }
        });
    }

    private void showLoading() {
        mErrorGroup.setVisibility(View.GONE);
        mMain.setVisibility(View.GONE);
        mLoading.setVisibility(View.VISIBLE);
    }

    private void retry() {
        showLoading();
        mStartButton.setText(R.string.mobile_signin_got_it);

        // Reutiliza el presenter: onViewInitialized() cancela el sondeo anterior y pide un código nuevo
        mSignInPresenter.onViewInitialized();
    }

    private static boolean isNetworkError(String message) {
        if (message == null) {
            return false;
        }

        String m = message.toLowerCase();

        return m.contains("unknownhost") || m.contains("timeout") || m.contains("timed out") || m.contains("connectexception")
                || m.contains("socketexception") || m.contains("network") || m.contains("unable to resolve host");
    }

    /**
     * Custom Tab a pantalla completa. La app queda en segundo plano y el sistema puede cortarle la red un rato:
     * el sondeo del token tolera esos fallos (AuthService.sTolerateNetworkErrorsOnPolling).
     * Sin navegador compatible, cae al navegador por defecto.
     */
    private void openSignInPage() {
        if (TextUtils.isEmpty(mOpenUrl)) {
            return;
        }

        try {
            String provider = findCustomTabsProvider();

            if (provider == null) {
                Log.d(TAG, "Sin navegador con Custom Tabs. Uso el navegador por defecto");
                Utils.openLinkExt(this, mOpenUrl);
                markOpened();
                return;
            }

            CustomTabsIntent tab = new CustomTabsIntent.Builder()
                    .setShowTitle(true)
                    .build();

            tab.intent.setPackage(provider);
            tab.intent.setData(Uri.parse(mOpenUrl));
            startActivityForResult(tab.intent, REQUEST_CUSTOM_TAB);
            markOpened();
        } catch (ActivityNotFoundException | SecurityException e) {
            Log.e(TAG, "No se pudo abrir la Custom Tab: %s", e.getMessage());
            Utils.openLinkExt(this, mOpenUrl);
            markOpened();
        }
    }

    /**
     * Tras abrir Google, si el usuario vuelve sin terminar, el botón pasa a «Abrir de nuevo».
     */
    private void markOpened() {
        mTabOpened = true;
        mStartButton.setText(R.string.mobile_signin_open_again);
    }

    /**
     * Se prueba antes Chrome; solo si no está se usa el criterio de la librería (navegador por defecto).
     */
    private String findCustomTabsProvider() {
        for (String pkg : PREFERRED_BROWSERS) {
            Intent service = new Intent(ACTION_CUSTOM_TABS_CONNECTION).setPackage(pkg);

            if (getPackageManager().resolveService(service, 0) != null) {
                return pkg;
            }
        }

        return CustomTabsClient.getPackageName(this, null);
    }
}
