package com.liskovsoft.smartyoutubetv2.common.misc;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Datos de cuentas de Google que nunca entran en un respaldo ni se pisan al restaurar:
 * los tokens son de este teléfono (cifrados con su KeyStore) y no deben viajar en ZIP ni a Drive.
 * Único lugar con la lista de exclusiones.
 */
public final class BackupExclusions {
    /** Rutas relativas a filesDir. */
    private static final String[] FILES = {
            "global_prefs/media_service_account_data",
            "global_prefs/oauth2_account_data"
    };
    private static final String GLOBAL_PREFS_XML = "com.liskovsoft.sharedutils.prefs.GlobalPreferences.xml";
    // Entradas del XML antiguo: <string name="clave">...</string> (puede ocupar varias líneas)
    private static final Pattern XML_ENTRIES = Pattern.compile(
            "\\s*<string name=\"(media_service_account_data|oauth2_account_data)\"(/>|>.*?</string>)", Pattern.DOTALL);

    private BackupExclusions() {
    }

    /** Quita las cuentas de una copia ya hecha (carpeta con shared_prefs y files, o cada una por separado). */
    public static void strip(File sharedPrefsDir, File filesDir) {
        if (filesDir != null) {
            for (String path : FILES) {
                new File(filesDir, path).delete();
            }
        }

        if (sharedPrefsDir != null) {
            stripXml(new File(sharedPrefsDir, GLOBAL_PREFS_XML));
        }
    }

    /** Guarda en memoria los archivos de cuenta actuales, para ponerlos de vuelta tras restaurar. */
    public static Map<String, byte[]> snapshot(File filesDir) {
        Map<String, byte[]> result = new HashMap<>();

        for (String path : FILES) {
            File file = new File(filesDir, path);
            if (file.isFile()) {
                try (FileInputStream in = new FileInputStream(file); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                    byte[] buf = new byte[4096];
                    int len;
                    while ((len = in.read(buf)) != -1) {
                        out.write(buf, 0, len);
                    }
                    result.put(path, out.toByteArray());
                } catch (Exception e) {
                    e.printStackTrace();
                }
            }
        }

        return result;
    }

    /** Deja los archivos de cuenta como estaban antes de restaurar (los del ZIP se descartan). */
    public static void reapply(File filesDir, Map<String, byte[]> snapshot) {
        for (String path : FILES) {
            File file = new File(filesDir, path);
            byte[] data = snapshot.get(path);

            if (data == null) {
                file.delete();
                continue;
            }

            try {
                File parent = file.getParentFile();
                if (parent != null) parent.mkdirs();
                try (FileOutputStream out = new FileOutputStream(file)) {
                    out.write(data);
                }
            } catch (Exception e) {
                e.printStackTrace();
            }
        }
    }

    private static void stripXml(File xml) {
        if (!xml.isFile()) {
            return;
        }

        try {
            byte[] bytes;
            try (FileInputStream in = new FileInputStream(xml); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                byte[] buf = new byte[4096];
                int len;
                while ((len = in.read(buf)) != -1) {
                    out.write(buf, 0, len);
                }
                bytes = out.toByteArray();
            }

            String content = new String(bytes, "UTF-8");
            String cleaned = XML_ENTRIES.matcher(content).replaceAll("");

            if (!cleaned.equals(content)) {
                try (FileOutputStream out = new FileOutputStream(xml)) {
                    out.write(cleaned.getBytes("UTF-8"));
                }
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
    }
}
