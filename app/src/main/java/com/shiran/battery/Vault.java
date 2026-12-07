package com.shiran.battery;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * The app's memory on the phone. The Sunsynk password is locked with a key that lives in the
 * phone's secure hardware (Android Keystore), so the stored copy is useless off this phone.
 */
public class Vault implements BackupController.Store {
    private static final String KEY_ALIAS = "battery_vault";
    private final SharedPreferences prefs;

    public Vault(Context ctx) {
        prefs = ctx.getSharedPreferences("battery", Context.MODE_PRIVATE);
    }

    @Override
    public String get(String k) {
        try { return prefs.getString(k, null); }
        catch (ClassCastException e) { return null; }   // stored as another type by an older build
    }
    public long getLong(String k) { return prefs.getLong(k, 0); }
    public int getInt(String k, int def) { return prefs.getInt(k, def); }
    @Override
    public void put(String k, String v) { prefs.edit().putString(k, v).apply(); }
    public void putLong(String k, long v) { prefs.edit().putLong(k, v).apply(); }
    public void putInt(String k, int v) { prefs.edit().putInt(k, v).apply(); }
    @Override
    public void remove(String key) { prefs.edit().remove(key).apply(); }

    public void remove(String... keys) {
        SharedPreferences.Editor e = prefs.edit();
        for (String k : keys) e.remove(k);
        e.apply();
    }

    public void putSecret(String k, String v) {
        try {
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, key());
            byte[] iv = c.getIV();
            byte[] ct = c.doFinal(v.getBytes(StandardCharsets.UTF_8));
            put(k, Base64.encodeToString(iv, Base64.NO_WRAP) + ":" + Base64.encodeToString(ct, Base64.NO_WRAP));
        } catch (Exception e) {
            throw new RuntimeException("Could not lock the password", e);
        }
    }

    public String getSecret(String k) {
        String s = get(k);
        if (s == null) return null;
        try {
            String[] p = s.split(":");
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, Base64.decode(p[0], Base64.NO_WRAP)));
            return new String(c.doFinal(Base64.decode(p[1], Base64.NO_WRAP)), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return null;   // key gone (e.g. phone reset): ask for the password again
        }
    }

    private static SecretKey key() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (ks.containsAlias(KEY_ALIAS)) return ((KeyStore.SecretKeyEntry) ks.getEntry(KEY_ALIAS, null)).getSecretKey();
        KeyGenerator g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        g.init(new KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build());
        return g.generateKey();
    }
}
