package com.liskovsoft.smartyoutubetv2.mobile;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.content.pm.SigningInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.core.content.FileProvider;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;

/**
 * Descarga, verificación e instalación de la actualización. Todo el trabajo pesado va en hilos propios y solo cuando el
 * usuario toca «Actualizar»; los avisos a la pantalla llegan siempre en el hilo principal.
 * <p>
 * Orden de seguridad: sha256 del archivo (contra update.json) -> paquete, versión y firma del APK -> solo entonces se
 * entrega al instalador del sistema, que pide la confirmación del usuario y al final muestra «Listo / Abrir».
 */
final class UpdateInstaller {
    private static final String TAG = UpdateInstaller.class.getSimpleName();

    /** SHA-256 del certificado con el que se firman las versiones de MiTube (solo se exige en release). */
    private static final String PINNED_CERT_SHA256 = "07ce3d20e7be21b55f856c28b7a3d2586294433a7e1633a382f6d39aadfdf4e8";

    interface Listener {
        /** Porcentaje 0..100 de la descarga. */
        void onProgress(int percent);

        /** Descargado y verificado: listo para instalar. */
        void onVerified(File apk);

        void onError(String message);
    }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private UpdateInstaller() {
    }

    /** Controla un hilo en curso: {@link #cancel()} lo detiene y borra lo descargado. */
    static final class Task {
        volatile boolean cancelled;

        void cancel() {
            cancelled = true;
        }
    }

    private static final class UpdateException extends Exception {
        UpdateException(String message) {
            super(message);
        }
    }

    static File apkFile(Context context) {
        return new File(new File(context.getCacheDir(), "updates"), "update.apk");
    }

    // ---- Descarga + verificación ----

    static Task downloadAndVerify(Context context, UpdateChecker.Offer offer, Listener listener) {
        final Context app = context.getApplicationContext();
        final Task task = new Task();
        new Thread(() -> {
            File apk = apkFile(app);
            try {
                download(app, offer, apk, task, listener);
                if (task.cancelled) {
                    deleteQuietly(apk);
                    return;
                }
                verifyPackage(app, apk);
                MAIN.post(() -> listener.onVerified(apk));
            } catch (UpdateException e) {
                deleteQuietly(apk);
                postError(listener, e.getMessage(), task);
            } catch (Exception e) {
                Log.w(TAG, "Fallo al descargar la actualización", e);
                deleteQuietly(apk);
                postError(listener, app.getString(R.string.mobile_update_err_download), task);
            }
        }, "update-download").start();
        return task;
    }

    private static void postError(Listener listener, String message, Task task) {
        if (!task.cancelled) {
            MAIN.post(() -> listener.onError(message));
        }
    }

    private static void download(Context app, UpdateChecker.Offer offer, File apk, Task task, Listener listener)
            throws IOException, UpdateException, NoSuchAlgorithmException {
        // Se borra lo anterior (versiones viejas, descargas a medias)
        File dir = apk.getParentFile();
        File[] old = dir.listFiles();
        if (old != null) {
            for (File f : old) {
                deleteQuietly(f);
            }
        }
        if (!dir.isDirectory() && !dir.mkdirs()) {
            throw new IOException("No se pudo crear " + dir);
        }

        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        HttpURLConnection c = UpdateChecker.open(offer.apkUrl, null);
        try (InputStream in = c.getInputStream(); OutputStream out = new FileOutputStream(apk)) {
            long total = c.getContentLengthLong();
            if (total > UpdateChecker.MAX_APK_BYTES) {
                throw new IOException("APK demasiado grande");
            }
            byte[] buf = new byte[64 * 1024];
            long done = 0;
            int lastPercent = -1;
            int n;
            while ((n = in.read(buf)) != -1) {
                if (task.cancelled) {
                    return;
                }
                done += n;
                if (done > UpdateChecker.MAX_APK_BYTES) {
                    throw new IOException("APK demasiado grande");
                }
                digest.update(buf, 0, n);
                out.write(buf, 0, n);
                if (total > 0) {
                    int percent = (int) (done * 100 / total);
                    if (percent != lastPercent) { // solo se avisa cuando cambia el número
                        lastPercent = percent;
                        final int p = percent;
                        MAIN.post(() -> listener.onProgress(p));
                    }
                }
            }
        } finally {
            c.disconnect();
        }

        if (!toHex(digest.digest()).equalsIgnoreCase(offer.sha256)) {
            throw new UpdateException(app.getString(R.string.mobile_update_err_hash));
        }
    }

    /** Paquete, versión y firma del APK ya descargado. Lanza UpdateException con el mensaje para el usuario. */
    @SuppressWarnings("deprecation") // GET_SIGNATURES / versionCode: son los de API < 28
    private static void verifyPackage(Context app, File apk) throws UpdateException {
        PackageManager pm = app.getPackageManager();
        int flags = Build.VERSION.SDK_INT >= 28 ? PackageManager.GET_SIGNING_CERTIFICATES : PackageManager.GET_SIGNATURES;
        PackageInfo archive = pm.getPackageArchiveInfo(apk.getAbsolutePath(), flags);
        PackageInfo installed;
        try {
            installed = pm.getPackageInfo(app.getPackageName(), flags);
        } catch (PackageManager.NameNotFoundException e) {
            throw new UpdateException(app.getString(R.string.mobile_update_err_verify));
        }
        if (archive == null || !app.getPackageName().equals(archive.packageName)) {
            throw new UpdateException(app.getString(R.string.mobile_update_err_verify));
        }
        long archiveCode = Build.VERSION.SDK_INT >= 28 ? archive.getLongVersionCode() : archive.versionCode;
        if (archiveCode <= BuildConfig.VERSION_CODE) {
            throw new UpdateException(app.getString(R.string.mobile_update_err_verify));
        }

        Set<String> signers = signerHashes(archive);
        Set<String> mine = signerHashes(installed);
        if (signers.isEmpty() || !signers.equals(mine)) {
            throw new UpdateException(app.getString(R.string.mobile_update_err_verify));
        }
        // En release además debe ser exactamente la clave de MiTube
        if (!BuildConfig.DEBUG && !(signers.size() == 1 && signers.contains(PINNED_CERT_SHA256))) {
            throw new UpdateException(app.getString(R.string.mobile_update_err_verify));
        }
    }

    /** SHA-256 (hex) de cada certificado que firma el paquete; vacío si no se pudo leer. */
    @SuppressWarnings("deprecation")
    private static Set<String> signerHashes(PackageInfo info) {
        Signature[] sigs = null;
        if (Build.VERSION.SDK_INT >= 28) {
            SigningInfo si = info.signingInfo;
            if (si != null) {
                sigs = si.getApkContentsSigners();
            }
        } else {
            sigs = info.signatures;
        }
        Set<String> out = new TreeSet<>();
        if (sigs != null) {
            try {
                for (Signature s : sigs) {
                    out.add(toHex(MessageDigest.getInstance("SHA-256").digest(s.toByteArray())));
                }
            } catch (NoSuchAlgorithmException e) {
                out.clear();
            }
        }
        return out;
    }

    // ---- Instalación ----

    /**
     * Intent del instalador clásico del sistema para el APK verificado. Sin EXTRA_RETURN_RESULT a propósito: con él Android
     * no muestra la pantalla final «Listo / Abrir».
     */
    @SuppressWarnings("deprecation") // ACTION_INSTALL_PACKAGE sigue vigente para apps con REQUEST_INSTALL_PACKAGES
    static Intent installIntent(Context context, File apk) {
        Uri uri = FileProvider.getUriForFile(context, context.getPackageName() + ".update_provider", apk);
        return new Intent(Intent.ACTION_INSTALL_PACKAGE)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
    }

    // ---- Utilidades ----

    private static void deleteQuietly(File f) {
        if (f != null && f.exists() && !f.delete()) {
            Log.w(TAG, "No se pudo borrar " + f);
        }
    }

    private static String toHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(String.format(Locale.ROOT, "%02x", b));
        }
        return sb.toString();
    }
}
