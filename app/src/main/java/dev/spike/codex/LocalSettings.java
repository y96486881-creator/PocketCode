package dev.spike.codex;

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

final class LocalSettings {
    private static final String ALIAS="pocketcode_api_v2";
    private final SharedPreferences prefs;
    LocalSettings(Context context) { prefs=context.getSharedPreferences("phone_profile_v2",Context.MODE_PRIVATE); }
    String text(String key,String fallback) { return prefs.getString(key,fallback); }
    void put(String key,String value) { prefs.edit().putString(key,value).apply(); }
    void remove(String key) { prefs.edit().remove(key).apply(); }
    void forget() {
        prefs.edit().clear().apply();
        try { store().deleteEntry(ALIAS); } catch (Exception ignored) { }
    }
    private static KeyStore store() throws Exception {
        KeyStore store=KeyStore.getInstance("AndroidKeyStore"); store.load(null); return store;
    }
    private static SecretKey getKey(boolean create) throws Exception {
        SecretKey key=(SecretKey)store().getKey(ALIAS,null);
        if (key!=null || !create) return key;
        KeyGenerator g=KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore");
        g.init(new KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT|KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256).build());
        return g.generateKey();
    }
    private static String slotKey(String profileId) {
        if (profileId==null || !profileId.matches("[a-f0-9]{32}")) return "provider_secret";
        return "provider_secret_"+profileId;
    }
    private boolean sealToSlot(String prefKey,String token) {
        if (token==null || token.isEmpty()) { prefs.edit().remove(prefKey).apply(); return true; }
        try {
            Cipher c=Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.ENCRYPT_MODE,getKey(true));
            byte[] sealed=c.doFinal(token.getBytes(StandardCharsets.US_ASCII));
            put(prefKey,Base64.encodeToString(c.getIV(),Base64.NO_WRAP)+"."+Base64.encodeToString(sealed,Base64.NO_WRAP));
            return true;
        } catch (Exception ignored) { prefs.edit().remove(prefKey).apply(); return false; }
    }
    private String unsealFromSlot(String prefKey) {
        try {
            String[] parts=text(prefKey,"").split("\\."); if (parts.length!=2) return "";
            SecretKey key=getKey(false); if (key==null) return "";
            Cipher c=Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE,key,new GCMParameterSpec(128,Base64.decode(parts[0],Base64.NO_WRAP)));
            return new String(c.doFinal(Base64.decode(parts[1],Base64.NO_WRAP)),StandardCharsets.US_ASCII);
        } catch (Exception ignored) { return ""; }
    }
    boolean rememberToken(String token) { return sealToSlot("provider_secret",token); }
    String token() { return unsealFromSlot("provider_secret"); }
    void dropToken() { prefs.edit().remove("provider_secret").apply(); }

    boolean rememberToken(String profileId,String token) { return sealToSlot(slotKey(profileId),token); }
    String token(String profileId) { return unsealFromSlot(slotKey(profileId)); }
    boolean hasToken(String profileId) { return !text(slotKey(profileId),"").isEmpty(); }
    void dropToken(String profileId) { prefs.edit().remove(slotKey(profileId)).apply(); }
}
