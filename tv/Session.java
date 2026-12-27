package local.hostia.tv;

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

// Opt-in only. Resume a short-lived server session, never persist a password or MFA code.
final class Session {
    private static final String ALIAS="hostia.tv.session.v1";
    private static SecretKey key(boolean create)throws Exception{
        KeyStore store=KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        SecretKey existing=(SecretKey)store.getKey(ALIAS,null);
        if(existing!=null||!create)return existing;
        KeyGenerator gen=KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore");
        gen.init(new KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT|KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
        return gen.generateKey();
    }
    static String seal(Hub h,String user)throws Exception{
        if(h.tunnel)throw new Hub.Rejected("Temporary links cannot be remembered.");
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE,key(true));
        cipher.updateAAD((h.origin+"\n"+h.fingerprint+"\n"+user).getBytes(StandardCharsets.UTF_8));
        byte[] data=cipher.doFinal(h.token.getBytes(StandardCharsets.UTF_8));
        return Base64.encodeToString(cipher.getIV(),Base64.NO_WRAP)+"."+Base64.encodeToString(data,Base64.NO_WRAP);
    }
    static boolean resume(SharedPreferences prefs,Hub h)throws Exception{
        if(h.tunnel)return false;
        String value=prefs.getString("session",""),user=prefs.getString("user","");
        if(value.isEmpty()||user.isEmpty()||!h.origin.equals(prefs.getString("address",""))||
           !h.fingerprint.equals(prefs.getString("pin","")))return false;
        try{
            String[] parts=value.split("\\.");
            Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE,key(false),new GCMParameterSpec(128,Base64.decode(parts[0],Base64.NO_WRAP)));
            cipher.updateAAD((h.origin+"\n"+h.fingerprint+"\n"+user).getBytes(StandardCharsets.UTF_8));
            String token=new String(cipher.doFinal(Base64.decode(parts[1],Base64.NO_WRAP)),StandardCharsets.UTF_8);
            if(!token.matches("(?:tv-)?[0-9a-f]{64}"))return false;
            h.token=token;
        }catch(Exception e){return false;}
        org.json.JSONObject profile=h.get("status").optJSONObject("profile");
        if(profile!=null&&user.equals(profile.optString("user")))return true;
        h.token="";return false;
    }
}
