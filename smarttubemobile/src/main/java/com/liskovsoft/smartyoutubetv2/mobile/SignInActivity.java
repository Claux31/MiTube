package com.liskovsoft.smartyoutubetv2.mobile;

import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.view.View;
import android.widget.Button;
import android.widget.TextView;
import android.widget.Toast;

import java.util.Arrays;
import java.util.List;

import androidx.browser.customtabs.CustomTabsClient;
import androidx.browser.customtabs.CustomTabsIntent;

import com.liskovsoft.sharedutils.mylogger.Log;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.SignInPresenter;
import com.liskovsoft.smartyoutubetv2.common.app.views.SignInView;
import com.liskovsoft.smartyoutubetv2.common.misc.MotherActivity;
import com.liskovsoft.smartyoutubetv2.common.utils.Utils;

/**
 * Pantalla móvil de inicio de sesión de un toque. Equivale a SignInActivity + SignInFragment (TV), sin Leanback.<br/>
 * Usa el presenter contenedor (SignInPresenter), que elige YouTube o Google y le delega la vista.<br/>
 * El botón abre la página de activación (con el código ya puesto) en una Custom Tab parcial: esta Activity queda
 * visible detrás y la app no pasa a segundo plano, así Samsung no le corta la red al sondeo del token.
 * El presenter sigue esperando a que el usuario confirme y llama a close() al terminar.
 */
public class SignInActivity extends MotherActivity implements SignInView {
    private static final String TAG = SignInActivity.class.getSimpleName();
    private static final String SHORT_URL = "https://yt.be/activate";
    private static final String ACTION_CUSTOM_TABS_CONNECTION = "android.support.customtabs.action.CustomTabsService";
    private static final int REQUEST_CUSTOM_TAB = 1001;
    // Alto de la hoja inferior: 75 % de la pantalla
    private static final float TAB_HEIGHT_RATIO = 0.75f;

    // Chrome primero: es el que sabe hacer la hoja parcial. Samsung Internet abre las Custom Tabs a pantalla completa
    private static final List<String> PREFERRED_BROWSERS = Arrays.asList("com.android.chrome", "com.chrome.beta");

    private SignInPresenter mSignInPresenter;
    private View mLoading;
    private Button mStart;
    private TextView mHelpToggle;
    private View mHelp;
    private View mMain;
    private View mErrorGroup;
    private TextView mErrorText;
    private TextView mUrlView;
    private TextView mCodeView;
    private Button mCopyCode;
    private String mUserCode;
    private String mOpenUrl;
    // El usuario ya tocó (p. ej. Reintentar): abrir la pestaña apenas llegue el código nuevo
    private boolean mOpenWhenReady;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        setContentView(R.layout.activity_sign_in);

        mMain = findViewById(R.id.signin_main);
        mLoading = findViewById(R.id.signin_loading);
        mStart = findViewById(R.id.signin_start);
        mHelpToggle = findViewById(R.id.signin_help_toggle);
        mHelp = findViewById(R.id.signin_help);
        mErrorGroup = findViewById(R.id.signin_error);
        mErrorText = findViewById(R.id.signin_error_text);
        mUrlView = findViewById(R.id.signin_url);
        mCodeView = findViewById(R.id.signin_code);
        mCopyCode = findViewById(R.id.signin_copy_code);

        mStart.setOnClickListener(v -> openSignInPage());
        mCopyCode.setOnClickListener(v -> copyCode());
        mHelpToggle.setOnClickListener(v -> toggleHelp());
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

        // Igual que MainActivity: sin esto ViewManager no sabe que esta pantalla está arriba
        getViewManager().addTop(this);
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
            mUserCode = null;
            mOpenUrl = null;
            mOpenWhenReady = false;
            mMain.setVisibility(View.GONE);
            mErrorGroup.setVisibility(View.VISIBLE);
            mErrorText.setText(isNetworkError(userCode) ? R.string.mobile_signin_error_network : R.string.mobile_signin_error_generic);
            return;
        }

        mUserCode = userCode;
        mOpenUrl = !TextUtils.isEmpty(fullSignInUrl) ? fullSignInUrl : signInUrl;

        mUrlView.setText(SHORT_URL);
        mCodeView.setText(userCode);
        mCopyCode.setEnabled(!TextUtils.isEmpty(userCode));

        mErrorGroup.setVisibility(View.GONE);
        mMain.setVisibility(View.VISIBLE);
        mLoading.setVisibility(View.GONE);
        mStart.setEnabled(true);
        mHelpToggle.setVisibility(View.VISIBLE);

        if (mOpenWhenReady) {
            mOpenWhenReady = false;
            openSignInPage();
        }
    }

    @Override
    public void close() {
        runOnUiThread(() -> {
            if (!isFinishing() && !isDestroyed()) {
                finish();
            }
        });
    }

    private void showLoading() {
        mErrorGroup.setVisibility(View.GONE);
        mMain.setVisibility(View.VISIBLE);
        mLoading.setVisibility(View.VISIBLE);
        mStart.setEnabled(false);
        mHelpToggle.setVisibility(View.GONE);
        mHelp.setVisibility(View.GONE);
        mHelpToggle.setText(R.string.mobile_signin_help_show);
    }

    private void retry() {
        mOpenWhenReady = true;
        showLoading();

        // Reutiliza el presenter: onViewInitialized() cancela el sondeo anterior y pide un código nuevo
        mSignInPresenter.onViewInitialized();
    }

    private void toggleHelp() {
        boolean show = mHelp.getVisibility() != View.VISIBLE;
        mHelp.setVisibility(show ? View.VISIBLE : View.GONE);
        mHelpToggle.setText(show ? R.string.mobile_signin_help_hide : R.string.mobile_signin_help_show);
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
     * Custom Tab parcial (hoja inferior). Con startActivityForResult, requisito de las pestañas parciales sin sesión.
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
                return;
            }

            DisplayMetrics metrics = getResources().getDisplayMetrics();
            CustomTabsIntent tab = new CustomTabsIntent.Builder()
                    .setInitialActivityHeightPx((int) (metrics.heightPixels * TAB_HEIGHT_RATIO), CustomTabsIntent.ACTIVITY_HEIGHT_ADJUSTABLE)
                    .setShowTitle(true)
                    .build();

            tab.intent.setPackage(provider);
            tab.intent.setData(Uri.parse(mOpenUrl));
            startActivityForResult(tab.intent, REQUEST_CUSTOM_TAB);
        } catch (ActivityNotFoundException | SecurityException e) {
            Log.e(TAG, "No se pudo abrir la Custom Tab: %s", e.getMessage());
            Utils.openLinkExt(this, mOpenUrl);
        }
    }

    /**
     * CustomTabsClient.getPackageName() da prioridad al navegador por defecto aunque no sepa la hoja parcial
     * (Samsung Internet): por eso se prueba antes Chrome, y solo si no está se usa el criterio de la librería.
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

    private void copyCode() {
        if (TextUtils.isEmpty(mUserCode)) {
            return;
        }

        ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);

        if (clipboard != null) {
            clipboard.setPrimaryClip(ClipData.newPlainText(getString(R.string.mobile_signin_clip_label), mUserCode));
            Toast.makeText(this, R.string.mobile_signin_code_copied, Toast.LENGTH_SHORT).show();
        }
    }
}
