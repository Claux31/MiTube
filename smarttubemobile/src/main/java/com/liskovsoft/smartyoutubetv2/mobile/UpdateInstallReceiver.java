package com.liskovsoft.smartyoutubetv2.mobile;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.os.Build;
import android.util.Log;

/**
 * Recibe el estado de la sesión de PackageInstaller (no exportado: solo el sistema lo llama por el PendingIntent).
 * Si hace falta la confirmación del usuario, abre el instalador del sistema; si falla, avisa a la pantalla de actualización.
 */
public class UpdateInstallReceiver extends BroadcastReceiver {
    private static final String TAG = UpdateInstallReceiver.class.getSimpleName();

    @Override
    @SuppressWarnings("deprecation") // getParcelableExtra(String) es el de API < 33
    public void onReceive(Context context, Intent intent) {
        int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        switch (status) {
            case PackageInstaller.STATUS_PENDING_USER_ACTION:
                Intent confirm = Build.VERSION.SDK_INT >= 33
                        ? intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent.class)
                        : intent.getParcelableExtra(Intent.EXTRA_INTENT);
                if (confirm != null) {
                    confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    try {
                        context.startActivity(confirm);
                    } catch (RuntimeException e) {
                        Log.w(TAG, "No se pudo abrir el instalador", e);
                        UpdateInstaller.reportInstallError(context.getString(R.string.mobile_update_err_install));
                    }
                }
                break;
            case PackageInstaller.STATUS_SUCCESS:
                // La app se reemplaza y se cierra sola: no hay nada que mostrar
                break;
            case PackageInstaller.STATUS_FAILURE_ABORTED:
                UpdateInstaller.reportInstallError(context.getString(R.string.mobile_update_err_cancelled));
                break;
            default:
                Log.w(TAG, "Instalación fallida, estado " + status + ": " + intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE));
                UpdateInstaller.reportInstallError(context.getString(R.string.mobile_update_err_install));
                break;
        }
    }
}
