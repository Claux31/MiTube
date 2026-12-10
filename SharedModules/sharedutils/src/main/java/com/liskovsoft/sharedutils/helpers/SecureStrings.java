package com.liskovsoft.sharedutils.helpers;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import android.util.Log;

import java.nio.ByteBuffer;
import java.security.KeyStore;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * Cifra textos con AES-256-GCM. La clave vive en AndroidKeyStore (no sale del dispositivo),
 * por eso lo cifrado no sirve en otro teléfono ni dentro de un respaldo.
 * Formato: "enc1:" + Base64(IV 12 bytes + texto cifrado con tag).
 */
public final class SecureStrings {
    private static final String TAG = SecureStrings.class.getSimpleName();
    private static final String PREFIX = "enc1:";
    private static final String KEY_ALIAS = "repme_account_key";
    private static final String KEYSTORE = "AndroidKeyStore";
    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int IV_SIZE = 12;
    private static final int TAG_BITS = 128;
    private static final Object LOCK = new Object();
    private static SecretKey sKey;

    private SecureStrings() {
    }

    public static boolean isEncrypted(String value) {
        return value != null && value.startsWith(PREFIX);
    }

    /** Devuelve el valor cifrado; null/vacío salen igual. Si falla, null (nunca texto plano). */
    public static String encrypt(String plain) {
        if (plain == null || plain.isEmpty()) {
            return plain;
        }

        try {
            synchronized (LOCK) {
                // El IV lo genera el propio Cipher en modo ENCRYPT (aleatorio, 12 bytes)
                Cipher cipher = Cipher.getInstance(TRANSFORMATION);
                cipher.init(Cipher.ENCRYPT_MODE, getKey());
                byte[] iv = cipher.getIV();
                byte[] enc = cipher.doFinal(plain.getBytes("UTF-8"));
                ByteBuffer buf = ByteBuffer.allocate(iv.length + enc.length);
                buf.put(iv).put(enc);
                return PREFIX + Base64.encodeToString(buf.array(), Base64.NO_WRAP);
            }
        } catch (Throwable e) {
            // Sin el contenido en el log
            Log.e(TAG, "No se pudo cifrar: " + e.getClass().getSimpleName());
            return null;
        }
    }

    /** Texto plano si no tiene prefijo (dato antiguo); null si no se puede descifrar. */
    public static String decrypt(String stored) {
        if (stored == null || stored.isEmpty() || !stored.startsWith(PREFIX)) {
            return stored;
        }

        try {
            byte[] all = Base64.decode(stored.substring(PREFIX.length()), Base64.NO_WRAP);
            if (all.length <= IV_SIZE) {
                throw new IllegalArgumentException("datos cortos");
            }

            synchronized (LOCK) {
                Cipher cipher = Cipher.getInstance(TRANSFORMATION);
                cipher.init(Cipher.DECRYPT_MODE, getKey(), new GCMParameterSpec(TAG_BITS, all, 0, IV_SIZE));
                return new String(cipher.doFinal(all, IV_SIZE, all.length - IV_SIZE), "UTF-8");
            }
        } catch (Throwable e) {
            Log.e(TAG, "No se pudo descifrar: " + e.getClass().getSimpleName());
            return null;
        }
    }

    private static SecretKey getKey() throws Exception {
        if (sKey != null) {
            return sKey;
        }

        KeyStore ks = KeyStore.getInstance(KEYSTORE);
        ks.load(null);

        if (ks.containsAlias(KEY_ALIAS)) {
            sKey = (SecretKey) ks.getKey(KEY_ALIAS, null);
        }

        if (sKey == null) {
            KeyGenerator gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE);
            gen.init(new KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build());
            sKey = gen.generateKey();
        }

        return sKey;
    }
}
