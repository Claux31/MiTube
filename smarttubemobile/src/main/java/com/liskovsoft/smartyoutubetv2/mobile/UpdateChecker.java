package com.liskovsoft.smartyoutubetv2.mobile;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;

/**
 * Buscador de actualizaciones propio (sin librerías de terceros). Una sola fuente: la última release del repo de RepMe en GitHub.
 * La release trae {@code update.json} (versión, resultado de VirusTotal y sha256 de cada APK). Solo se ofrece la
 * actualización si todo cuadra; ante cualquier duda o error no se ofrece nada y solo queda un log.
 * <p>
 * Una consulta como mucho cada 12 h, en un hilo aparte; el resultado se guarda para que el menú lo muestre al instante
 * en el siguiente arranque.
 */
final class UpdateChecker {
    private static final String TAG = UpdateChecker.class.getSimpleName();

    private static final String RELEASE_URL = "https://api.github.com/repos/prototipodigitaldev/RepMe/releases/latest";
    private static final String UPDATE_JSON = "update.json";
    // GitHub redirige la descarga de los archivos a estos hosts; todo lo demás se rechaza en cada salto
    private static final Set<String> ALLOWED_HOSTS = new HashSet<>(Arrays.asList(
            "github.com", "api.github.com", "objects.githubusercontent.com", "release-assets.githubusercontent.com"));
    private static final String VT_HOST = "www.virustotal.com";
    private static final int MAX_RELEASE_BYTES = 512 * 1024;
    private static final int MAX_UPDATE_JSON_BYTES = 64 * 1024;
    static final long MAX_APK_BYTES = 150L * 1024 * 1024;
    private static final long CHECK_EVERY_MS = 12L * 60 * 60 * 1000;
    private static final int MAX_REDIRECTS = 5;
    private static final Pattern SHA256 = Pattern.compile("[0-9a-fA-F]{64}");

    private static final String PREFS = "mitube_update";
    private static final String KEY_LAST_CHECK = "last_check";
    private static final String KEY_OFFER = "offer";

    private static final AtomicBoolean sRunning = new AtomicBoolean();
    private static volatile Offer sOffer;
    private static boolean sCacheLoaded;

    /** Actualización lista para ofrecer: ya pasó todas las comprobaciones de {@link #decide}. */
    static final class Offer {
        final int versionCode;
        final String versionName;
        final String changelog;
        final int engines;
        final String vtUrl;
        final String apkUrl;
        final String sha256;

        Offer(int versionCode, String versionName, String changelog, int engines, String vtUrl, String apkUrl, String sha256) {
            this.versionCode = versionCode;
            this.versionName = versionName;
            this.changelog = changelog;
            this.engines = engines;
            this.vtUrl = vtUrl;
            this.apkUrl = apkUrl;
            this.sha256 = sha256;
        }

        JSONObject toJson() throws JSONException {
            return new JSONObject()
                    .put("versionCode", versionCode).put("versionName", versionName).put("changelog", changelog)
                    .put("engines", engines).put("vtUrl", vtUrl).put("apkUrl", apkUrl).put("sha256", sha256);
        }

        static Offer fromJson(JSONObject o) {
            return new Offer(o.optInt("versionCode"), o.optString("versionName"), o.optString("changelog"),
                    o.optInt("engines"), o.optString("vtUrl"), o.optString("apkUrl"), o.optString("sha256"));
        }
    }

    private UpdateChecker() {
    }

    /** Actualización disponible o null. Lectura barata, se puede llamar desde el hilo principal. */
    static Offer offer() {
        return sOffer;
    }

    /**
     * Carga lo guardado y, si toca (pasaron 12 h), consulta GitHub en un hilo. Llamar desde el hilo principal.
     * {@code onChanged} se ejecuta en el hilo principal solo si cambió lo que hay que mostrar.
     */
    static void start(Context context, Runnable onChanged) {
        run(context, onChanged, false, null, null);
    }

    /** Comprobación pedida por el usuario (Ajustes): ignora las 12 h. {@code onOk}/{@code onFail} corren en el hilo principal. */
    static void checkNow(Context context, Runnable onOk, Runnable onFail) {
        run(context, null, true, onOk, onFail);
    }

    private static void run(Context context, Runnable onChanged, boolean force, Runnable onOk, Runnable onFail) {
        final Context app = context.getApplicationContext();
        final SharedPreferences prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        if (!sCacheLoaded) {
            sCacheLoaded = true;
            sOffer = loadCached(prefs);
        }

        long last = prefs.getLong(KEY_LAST_CHECK, 0);
        long now = System.currentTimeMillis();
        // Reloj movido hacia atrás (now < last): se trata como «toca»
        if (!force && now >= last && now - last < CHECK_EVERY_MS) {
            return;
        }
        if (!sRunning.compareAndSet(false, true)) {
            if (onFail != null) {
                new Handler(Looper.getMainLooper()).post(onFail); // ya hay una comprobación en curso
            }
            return;
        }

        new Thread(() -> {
            try {
                Offer found = fetch();
                Offer before = sOffer;
                sOffer = found;
                saveCache(prefs, found);
                boolean changed = (before == null) != (found == null)
                        || (before != null && found != null && before.versionCode != found.versionCode);
                if (onChanged != null && changed) {
                    new Handler(Looper.getMainLooper()).post(onChanged);
                }
                if (onOk != null) {
                    new Handler(Looper.getMainLooper()).post(onOk);
                }
            } catch (Exception e) {
                if (onFail != null) {
                    new Handler(Looper.getMainLooper()).post(onFail);
                }
                // Sin red, GitHub caído, JSON raro...: en silencio; se reintenta en el siguiente arranque
                Log.w(TAG, "No se pudo buscar la actualización: " + e);
            } finally {
                sRunning.set(false);
            }
        }, "update-check").start();
    }

    private static Offer loadCached(SharedPreferences prefs) {
        String json = prefs.getString(KEY_OFFER, null);
        if (json == null) {
            return null;
        }
        try {
            Offer cached = Offer.fromJson(new JSONObject(json));
            // Si ya se instaló esa versión (o una mayor), el guardado no vale
            return cached.versionCode > BuildConfig.VERSION_CODE ? cached : null;
        } catch (JSONException e) {
            return null;
        }
    }

    private static void saveCache(SharedPreferences prefs, Offer offer) throws JSONException {
        SharedPreferences.Editor editor = prefs.edit().putLong(KEY_LAST_CHECK, System.currentTimeMillis());
        if (offer != null) {
            editor.putString(KEY_OFFER, offer.toJson().toString());
        } else {
            editor.remove(KEY_OFFER);
        }
        editor.apply();
    }

    private static Offer fetch() throws IOException, JSONException {
        String releaseJson = new String(download(RELEASE_URL, "application/vnd.github+json", MAX_RELEASE_BYTES), "UTF-8");
        String updateUrl = assetUrl(new JSONObject(releaseJson), UPDATE_JSON);
        if (updateUrl == null) {
            return null;
        }
        String updateJson = new String(download(updateUrl, "application/octet-stream", MAX_UPDATE_JSON_BYTES), "UTF-8");
        return decide(releaseJson, updateJson, Build.SUPPORTED_ABIS, BuildConfig.VERSION_CODE);
    }

    /**
     * Decide si hay algo que ofrecer. Sin acceso a red ni a Android salvo org.json. null = no ofrecer.
     * Exige: versión mayor, VirusTotal limpio (0 maliciosos y 0 sospechosos) con enlace https a virustotal.com,
     * y un APK para la ABI del equipo con sha256 de 64 hex que exista como archivo de la release.
     */
    static Offer decide(String releaseJson, String updateJson, String[] abis, int installedCode) throws JSONException {
        JSONObject release = new JSONObject(releaseJson);
        JSONObject update = new JSONObject(updateJson);

        int versionCode = update.optInt("versionCode", 0);
        if (versionCode <= installedCode) {
            return null;
        }

        JSONObject vt = update.optJSONObject("virusTotal");
        if (vt == null || !vt.optBoolean("clean", false) || vt.optInt("malicious", -1) != 0 || vt.optInt("suspicious", -1) != 0) {
            return null;
        }
        String vtUrl = vt.optString("url", "");
        if (!isVirusTotalUrl(vtUrl)) {
            return null;
        }

        JSONObject apks = update.optJSONObject("apks");
        if (apks == null) {
            return null;
        }
        JSONObject apk = null;
        for (String abi : abis) {
            apk = apks.optJSONObject(abi);
            if (apk != null) {
                break;
            }
        }
        if (apk == null) {
            return null;
        }
        String file = apk.optString("file", "");
        String sha = apk.optString("sha256", "");
        if (file.isEmpty() || !SHA256.matcher(sha).matches()) {
            return null;
        }
        String apkUrl = assetUrl(release, file);
        if (apkUrl == null) {
            return null;
        }

        String name = update.optString("versionName", "");
        if (name.isEmpty()) {
            name = String.valueOf(versionCode);
        }
        return new Offer(versionCode, name, limitBody(release.optString("body", "")), vt.optInt("engines", 0),
                vtUrl, apkUrl, sha.toLowerCase(Locale.ROOT));
    }

    /** URL de descarga del archivo de la release con ese nombre, o null si no está o la URL no es de confianza. */
    private static String assetUrl(JSONObject release, String name) {
        JSONArray assets = release.optJSONArray("assets");
        if (assets == null) {
            return null;
        }
        for (int i = 0; i < assets.length(); i++) {
            JSONObject asset = assets.optJSONObject(i);
            if (asset != null && name.equals(asset.optString("name"))) {
                String url = asset.optString("browser_download_url", "");
                return isAllowedUrl(url) ? url : null;
            }
        }
        return null;
    }

    private static boolean isVirusTotalUrl(String url) {
        try {
            URL u = new URL(url);
            return "https".equals(u.getProtocol()) && VT_HOST.equals(u.getHost().toLowerCase(Locale.ROOT)) && u.getUserInfo() == null;
        } catch (IOException e) {
            return false;
        }
    }

    /** https, sin usuario, puerto estándar y host de la lista blanca. */
    private static boolean isAllowedUrl(String url) {
        try {
            URL u = new URL(url);
            return "https".equals(u.getProtocol()) && u.getUserInfo() == null && (u.getPort() == -1 || u.getPort() == 443)
                    && ALLOWED_HOSTS.contains(u.getHost().toLowerCase(Locale.ROOT));
        } catch (IOException e) {
            return false;
        }
    }

    /** Body de la release tal cual (Markdown), con tope de 4000 caracteres; se le da formato al mostrarlo (MarkdownLite). */
    static String limitBody(String md) {
        if (md == null) {
            return "";
        }
        String text = md.trim();
        return text.length() > 4000 ? text.substring(0, 4000) + "…" : text;
    }

    // ---- Red ----

    /**
     * Abre la conexión siguiendo las redirecciones a mano: cada salto debe ser https y de un host permitido.
     * Quien la recibe debe cerrarla (disconnect).
     */
    static HttpURLConnection open(String url, String accept) throws IOException {
        String current = url;
        for (int i = 0; i <= MAX_REDIRECTS; i++) {
            if (!isAllowedUrl(current)) {
                throw new IOException("URL no permitida");
            }
            HttpURLConnection c = (HttpURLConnection) new URL(current).openConnection();
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(15000);
            c.setReadTimeout(30000);
            c.setRequestProperty("User-Agent", "RepMe-Updater");
            if (accept != null) {
                c.setRequestProperty("Accept", accept);
            }
            int code = c.getResponseCode();
            if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                String location = c.getHeaderField("Location");
                c.disconnect();
                if (location == null) {
                    throw new IOException("Redirección sin destino");
                }
                current = new URL(new URL(current), location).toString();
                continue;
            }
            if (code != 200) {
                c.disconnect();
                throw new IOException("HTTP " + code);
            }
            return c;
        }
        throw new IOException("Demasiadas redirecciones");
    }

    private static byte[] download(String url, String accept, int maxBytes) throws IOException {
        HttpURLConnection c = open(url, accept);
        try (InputStream in = c.getInputStream()) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) != -1) {
                if (out.size() + n > maxBytes) {
                    throw new IOException("Respuesta demasiado grande");
                }
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        } finally {
            c.disconnect();
        }
    }
}
