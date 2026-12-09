package com.liskovsoft.smartyoutubetv2.mobile;

import android.app.Application;
import android.content.Intent;

import androidx.annotation.NonNull;
import androidx.work.Configuration;

import com.liskovsoft.smartyoutubetv2.common.app.views.AppDialogView;
import com.liskovsoft.smartyoutubetv2.common.app.views.BrowseView;
import com.liskovsoft.smartyoutubetv2.common.app.views.ChannelUploadsView;
import com.liskovsoft.smartyoutubetv2.common.app.views.SearchView;
import com.liskovsoft.smartyoutubetv2.common.app.views.PlaybackView;
import com.liskovsoft.smartyoutubetv2.common.app.views.SignInView;
import com.liskovsoft.smartyoutubetv2.common.app.views.SplashView;
import com.liskovsoft.smartyoutubetv2.common.app.views.ViewManager;
import com.liskovsoft.smartyoutubetv2.common.prefs.NetworkData;

import org.conscrypt.Conscrypt;

import java.security.Provider;
import java.security.Security;

/**
 * Equivalente móvil de MainApplication (TV).<br/>
 * Fase 1: solo el arranque base. El registro de pantallas en ViewManager se agrega en la Fase 2.
 */
public class MobileApplication extends Application implements Configuration.Provider {
    static {
        // Igual que TV: evita la limitación de ancho de banda de YouTube
        System.setProperty("http.keepAlive", "false");
    }

    @Override
    public void onCreate() {
        super.onCreate();

        // Tema elegido en Ajustes, antes de que se cree ninguna pantalla
        MobileSettings.applyDefaultNightMode(MobileSettings.getThemeMode(this));

        // Igual que TV: Conscrypt se inicializa ANTES de leer preferencias
        Provider conscryptProvider = null;
        try {
            conscryptProvider = Conscrypt.newProvider();
        } catch (Throwable e) {
            // UnsatisfiedLinkError
        }

        if (conscryptProvider != null && NetworkData.instance(this).isConscryptEnabled()) {
            try {
                Security.insertProviderAt(conscryptProvider, 1);
            } catch (Throwable e) {
                // UnsatisfiedLinkError
            }
        }

        // En el celular no se abre el selector «Seleccionar cuenta» tras iniciar sesión: la cuenta nueva ya queda activa
        com.liskovsoft.smartyoutubetv2.common.app.presenters.YTSignInPresenter.sShowAccountSelectionOnSuccess = false;
        com.liskovsoft.youtubeapi.auth.V2.AuthService.sTolerateNetworkErrorsOnPolling = true;

        setupViewManager();
    }

    /**
     * Inicio diferido de WorkManager (el inicializador automático se quita en el manifest).
     */
    @NonNull
    @Override
    public Configuration getWorkManagerConfiguration() {
        return new Configuration.Builder().build();
    }

    /**
     * Equivale a setupViewManager() de MainApplication (TV).<br/>
     * Por ahora Splash, Browse, SignIn, AppDialog, Playback y ChannelUploads (lista de playlist/Mix/álbum). Las demás pantallas se registran en fases posteriores.
     */
    private void setupViewManager() {
        ViewManager viewManager = ViewManager.instance(this);

        viewManager.setRoot(MainActivity.class);
        viewManager.register(SplashView.class, StartActivity.class); // sin padre, es raíz
        viewManager.register(BrowseView.class, MainActivity.class); // sin padre, es raíz
        viewManager.register(SignInView.class, SignInActivity.class, MainActivity.class); // vuelve a la principal
        viewManager.register(AppDialogView.class, MobileAppDialogActivity.class, MainActivity.class); // selector de cuentas y otros diálogos
        viewManager.registerOverlay(PlaybackView.class, MainActivity.class); // reproductor: capa (fragmento) dentro de la principal
        viewManager.registerOverlay(ChannelUploadsView.class, MainActivity.class); // lista de playlist/Mix/álbum: capa hija de BrowseFragment dentro de la principal
        viewManager.registerOverlay(SearchView.class, MainActivity.class); // buscador: capa hija de BrowseFragment dentro de la principal
        // La principal ya no es singleInstance (comparte task): REORDER_TO_FRONT trae la instancia viva al frente
        // en vez de crear otra y sin tocar lo que hay encima ni debajo
        viewManager.setLaunchFlags(MainActivity.class, Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
    }
}
