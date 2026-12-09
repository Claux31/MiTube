package com.liskovsoft.smartyoutubetv2.mobile;

import android.annotation.SuppressLint;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.fragment.app.Fragment;

import java.io.File;

/**
 * Pantalla de actualización: capa dentro de BrowseFragment (update_frame). Muestra el resultado de VirusTotal, las
 * novedades y el botón «Actualizar», que descarga, verifica e instala (ver {@link UpdateInstaller}).
 */
public class UpdateFragment extends Fragment {
    private TextView mButton;
    private TextView mError;
    private UpdateChecker.Offer mOffer;
    private UpdateInstaller.Task mTask;
    // APK ya descargado y verificado: si falta el permiso de instalación no se vuelve a bajar
    private File mVerified;
    private boolean mBusy;
    private boolean mAwaitingPermission;
    private boolean mWaitingConfirm;
    private boolean mPausedWaiting;
    // Pantalla completa (ventana propia, no cancelable) que tapa la app, barras incluidas, desde que se pulsa «Actualizar»
    // hasta que Android reemplaza la app. Solo se cierra por error o cancelación (ver mCancelCheck).
    private Dialog mProgressDialog;
    private ProgressBar mRing;
    private TextView mProgressText;
    // Comprobación diferida de cancelación (único temporizador): se arma en onResume y se anula en onPause/destruir
    private final Runnable mCancelCheck = new Runnable() {
        @Override
        public void run() {
            if (!mWaitingConfirm || mButton == null) {
                return;
            }
            // La app lleva ~2 s seguidos al frente. Si la sesión sigue viva el sistema aún instala (la hoja pudo cerrarse
            // o el usuario salió a Inicio y volvió): se espera, hasta un tope. Si ya no existe y no hubo éxito, se canceló.
            boolean alive = UpdateInstaller.sessionAlive(requireContext());
            if (alive && SystemClock.elapsedRealtime() - mWaitSince < MAX_WAIT_MS) {
                mButton.postDelayed(this, 2000);
                return;
            }
            mWaitingConfirm = false;
            hideProgress();
            showError(getString(alive ? R.string.mobile_update_err_install : R.string.mobile_update_err_cancelled));
            UpdateInstaller.abandonSession(requireContext());
            setBusy(false, null);
        }
    };
    private static final long MAX_WAIT_MS = 60_000;
    private long mWaitSince;

    private final UpdateInstaller.Listener mListener = new UpdateInstaller.Listener() {
        @Override
        public void onProgress(int percent) {
            if (mButton != null) {
                mButton.setText(getString(R.string.mobile_update_downloading, percent));
            }
            if (mRing != null) {
                // Ya se conoce el tamaño: de la rueda girando pasa al anillo con porcentaje (solo cambia al variar el número)
                if (mRing.isIndeterminate()) {
                    mRing.setIndeterminate(false);
                }
                mRing.setProgress(percent);
                mProgressText.setText(getString(R.string.mobile_update_progress, percent));
            }
        }

        @Override
        public void onVerified(File apk) {
            if (mButton == null) {
                return;
            }
            mVerified = apk;
            installVerified();
        }

        @Override
        public void onError(String message) {
            if (mButton == null) {
                return;
            }
            mWaitingConfirm = false;
            hideProgress();
            UpdateInstaller.abandonSession(requireContext());
            showError(message);
            setBusy(false, null);
        }
    };

    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        View root = inflater.inflate(R.layout.fragment_update, container, false);
        mOffer = UpdateChecker.offer();
        mButton = root.findViewById(R.id.update_button);
        mError = root.findViewById(R.id.update_error);
        if (mOffer == null) {
            // No debería pasar (se abre desde el menú, que solo la muestra con oferta): se cierra sola
            root.post(() -> {
                if (getParentFragment() instanceof BrowseFragment) {
                    ((BrowseFragment) getParentFragment()).closeUpdate();
                }
            });
            return root;
        }

        TextView vt = root.findViewById(R.id.update_vt);
        vt.setText(getString(R.string.mobile_update_vt, 0, mOffer.engines));
        vt.setOnClickListener(v -> openVirusTotal());
        ((TextView) root.findViewById(R.id.update_title)).setText(getString(R.string.mobile_update_title, mOffer.versionName));
        ((TextView) root.findViewById(R.id.update_installed)).setText(getString(R.string.mobile_update_installed, BuildConfig.VERSION_NAME));
        TextView changelog = root.findViewById(R.id.update_changelog);
        changelog.setText(MarkdownLite.toSpanned(mOffer.changelog));
        changelog.setMovementMethod(android.text.method.LinkMovementMethod.getInstance()); // enlaces https tocables
        mButton.setOnClickListener(v -> onUpdateClicked());

        UpdateInstaller.setStatusListener(mListener);
        return root;
    }

    @Override
    public void onResume() {
        super.onResume();
        // Volvió de los ajustes con el permiso concedido: sigue con la instalación
        if (mAwaitingPermission) {
            mAwaitingPermission = false;
            if (canInstall() && mVerified != null) {
                installVerified();
            } else {
                showError(getString(R.string.mobile_update_err_perm));
            }
        } else if (mWaitingConfirm && mPausedWaiting && mButton != null) {
            // Volvió del instalador. No se cierra la pantalla de carga todavía: las hojas del sistema son translúcidas y
            // pueden provocar pausas/reanudaciones transitorias. Solo si se mantiene al frente se da por cancelado.
            mButton.postDelayed(mCancelCheck, 2000);
        }
        mPausedWaiting = false;
    }

    @Override
    public void onPause() {
        super.onPause();
        if (mButton != null) {
            mButton.removeCallbacks(mCancelCheck);
        }
        mPausedWaiting = mWaitingConfirm;
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        if (mButton != null) {
            mButton.removeCallbacks(mCancelCheck);
        }
        if (mTask != null) {
            mTask.cancel(); // detiene la descarga y borra lo bajado
            mTask = null;
        }
        hideProgress();
        UpdateInstaller.setStatusListener(null);
        mButton = null;
        mError = null;
    }

    private void onUpdateClicked() {
        if (mBusy || mOffer == null) {
            return;
        }
        showError(null);
        if (mVerified != null && mVerified.exists()) {
            installVerified();
            return;
        }
        mVerified = null;
        setBusy(true, getString(R.string.mobile_update_downloading, 0));
        showProgress(getString(R.string.mobile_update_progress_unknown));
        mTask = UpdateInstaller.downloadAndVerify(requireContext(), mOffer, new UpdateInstaller.Listener() {
            @Override
            public void onProgress(int percent) {
                if (percent >= 100) {
                    // Ya bajó todo: lo que falta es el cálculo y la verificación
                    if (mButton != null) mButton.setText(R.string.mobile_update_verifying);
                    if (mProgressText != null) mProgressText.setText(R.string.mobile_update_verifying);
                } else {
                    mListener.onProgress(percent);
                }
            }

            @Override
            public void onVerified(File apk) {
                mListener.onVerified(apk);
            }

            @Override
            public void onError(String message) {
                mListener.onError(message);
            }
        });
    }

    private void installVerified() {
        if (!canInstall()) {
            hideProgress();
            showPermissionDialog();
            setBusy(false, null);
            return;
        }
        setBusy(true, getString(R.string.mobile_update_installing));
        showProgress(getString(R.string.mobile_update_installing_screen));
        if (mRing != null && !mRing.isIndeterminate()) {
            mRing.setIndeterminate(true); // ya no hay porcentaje: solo la rueda girando
        }
        UpdateInstaller.install(requireContext(), mVerified, new UpdateInstaller.Listener() {
            @Override
            public void onProgress(int percent) {
            }

            @Override
            public void onVerified(File apk) {
            }

            @Override
            public void onError(String message) {
                mListener.onError(message);
            }
        });
        // Tras confirmar la sesión el sistema abre su propio recuadro; hasta entonces el botón queda esperando
        mWaitingConfirm = true;
        mWaitSince = SystemClock.elapsedRealtime();
        if (mButton != null) {
            mButton.setText(R.string.mobile_update_waiting);
        }
    }

    private boolean canInstall() {
        return Build.VERSION.SDK_INT < 26 || requireContext().getPackageManager().canRequestPackageInstalls();
    }

    // Solo se llega aquí si canInstall() es falso, y eso solo pasa con API >= 26 (antes no hay permiso que pedir)
    @SuppressLint("InlinedApi")
    private void showPermissionDialog() {
        new AlertDialog.Builder(requireContext(), android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(R.string.mobile_update_perm_title)
                .setMessage(R.string.mobile_update_perm_msg)
                .setNegativeButton(R.string.mobile_update_cancel, null)
                .setPositiveButton(R.string.mobile_update_perm_open, (d, w) -> {
                    mAwaitingPermission = true;
                    Intent settings = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            Uri.parse("package:" + requireContext().getPackageName()));
                    try {
                        startActivity(settings);
                    } catch (ActivityNotFoundException e) {
                        mAwaitingPermission = false;
                        showError(getString(R.string.mobile_update_err_perm));
                    }
                })
                .show();
    }

    private void openVirusTotal() {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(mOffer.vtUrl)));
        } catch (ActivityNotFoundException e) {
            // sin navegador: no hay nada que hacer
        }
    }

    private void setBusy(boolean busy, String text) {
        mBusy = busy;
        if (mButton == null) {
            return;
        }
        mButton.setEnabled(!busy);
        mButton.setText(busy ? text : getString(R.string.mobile_update_action));
    }

    /** Muestra (o reutiliza) la pantalla completa de progreso: sin botón atrás, tapa toda la app. */
    private void showProgress(String text) {
        if (mProgressDialog == null) {
            Dialog d = new Dialog(requireContext(), android.R.style.Theme_Black_NoTitleBar_Fullscreen);
            d.requestWindowFeature(Window.FEATURE_NO_TITLE);
            d.setContentView(R.layout.dialog_update_progress);
            d.setCancelable(false);
            d.setCanceledOnTouchOutside(false);
            if (d.getWindow() != null) {
                d.getWindow().setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            }
            mRing = d.findViewById(R.id.update_progress_ring);
            mProgressText = d.findViewById(R.id.update_progress_text);
            mProgressDialog = d;
            d.show();
        }
        mProgressText.setText(text);
    }

    private void hideProgress() {
        if (mProgressDialog != null) {
            if (mProgressDialog.isShowing()) {
                mProgressDialog.dismiss();
            }
            mProgressDialog = null;
            mRing = null;
            mProgressText = null;
        }
    }

    private void showError(String message) {
        if (mError == null) {
            return;
        }
        mError.setText(message);
        mError.setVisibility(message == null ? View.GONE : View.VISIBLE);
    }
}
