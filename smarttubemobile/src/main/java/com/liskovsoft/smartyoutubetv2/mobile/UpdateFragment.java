package com.liskovsoft.smartyoutubetv2.mobile;

import android.annotation.SuppressLint;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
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
    // Pantalla completa (ventana propia, no cancelable) que tapa la app, barras incluidas, desde que se pulsa «Actualizar»
    // hasta que Android reemplaza la app. Solo se cierra por error o al volver del instalador sin haber instalado.
    private Dialog mProgressDialog;
    private TextView mProgressText;
    // Porcentaje grande en el centro del arco; vacío cuando no hay número (verificando, instalando)
    private TextView mProgressPercent;
    private static final int REQ_INSTALL = 4711;

    private final UpdateInstaller.Listener mListener = new UpdateInstaller.Listener() {
        @Override
        public void onProgress(int percent) {
            if (mButton != null) {
                mButton.setText(getString(R.string.mobile_update_downloading, percent));
            }
            if (mProgressPercent != null) {
                // El arco siempre gira; el porcentaje va en el centro
                mProgressPercent.setText(getString(R.string.mobile_update_percent, percent));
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
            hideProgress();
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
        }
        // Con el instalador abierto NO se toca la pantalla de carga: se cierra solo en onActivityResult
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        if (mTask != null) {
            mTask.cancel(); // detiene la descarga y borra lo bajado
            mTask = null;
        }
        hideProgress();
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
                    if (mProgressPercent != null) mProgressPercent.setText("");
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
        setBusy(true, getString(R.string.mobile_update_installing_screen));
        showProgress(getString(R.string.mobile_update_installing_screen));
        try {
            // Instalador clásico del sistema: al terminar muestra «Listo / Abrir». Solo vuelve aquí si se cancela o falla
            startActivityForResult(UpdateInstaller.installIntent(requireContext(), mVerified), REQ_INSTALL);
        } catch (RuntimeException e) {
            mListener.onError(getString(R.string.mobile_update_err_install));
        }
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_INSTALL || mButton == null) {
            return;
        }
        // Cualquier resultado: si hubiera instalado, la app ya estaría muerta. Se libera la pantalla para reintentar
        hideProgress();
        setBusy(false, null);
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
            mProgressText = d.findViewById(R.id.update_progress_text);
            mProgressPercent = d.findViewById(R.id.update_progress_percent);
            mProgressDialog = d;
            d.show();
        }
        mProgressText.setText(text);
        if (!text.equals(getString(R.string.mobile_update_progress_unknown))) {
            mProgressPercent.setText("");
        }
    }

    private void hideProgress() {
        if (mProgressDialog != null) {
            if (mProgressDialog.isShowing()) {
                mProgressDialog.dismiss();
            }
            mProgressDialog = null;
            mProgressText = null;
            mProgressPercent = null;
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
