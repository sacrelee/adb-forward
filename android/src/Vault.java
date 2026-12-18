package local.caradb.forward;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import org.json.JSONArray;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

final class Vault {
    private static final String ALIAS = "caradb.profile.1";
    private static final String LOGIN="caradb.ssh.1";
    static final int DEFAULT_LISTEN=5678;

    static int listenPort(SharedPreferences prefs){
        int port=prefs.getInt("listen",DEFAULT_LISTEN);
        if(!prefs.contains("listenV3")){
            if(port==35555||port==6566)port=DEFAULT_LISTEN;
            prefs.edit().putInt("listen",port).putBoolean("listenV3",true).apply();
        }
        return port;
    }

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("caradb", Context.MODE_PRIVATE);
    }

    private static SecretKey key(String alias,boolean create) throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        if (store.containsAlias(alias)) return (SecretKey) store.getKey(alias, null);
        if (!create) throw new IllegalStateException("密钥不可用，请重新导入");
        KeyGenerator gen = KeyGenerator.getInstance("AES", "AndroidKeyStore");
        gen.init(new KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
        return gen.generateKey();
    }

    static void save(Context c, String text, String label) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key(ALIAS,true));
        byte[] data = cipher.doFinal(text.getBytes(StandardCharsets.UTF_8));
        if (!prefs(c).edit().putString("iv", Base64.encodeToString(cipher.getIV(), Base64.NO_WRAP))
                .putString("data", Base64.encodeToString(data, Base64.NO_WRAP))
                .putString("label", label).remove("pin").commit()) throw new IllegalStateException();
    }

    static String read(Context c) throws Exception {
        SharedPreferences p = prefs(c);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key(ALIAS,false), new GCMParameterSpec(128,
                Base64.decode(p.getString("iv", ""), Base64.NO_WRAP)));
        return new String(cipher.doFinal(Base64.decode(p.getString("data",""), Base64.NO_WRAP)),StandardCharsets.UTF_8);
    }

    // Login and WireGuard have independent lifetimes. Replacing or removing a
    // tunnel must not erase the SSH fields the driver entered.
    static void saveLogin(Context c,String user,String password)throws Exception{
        SharedPreferences.Editor edit=prefs(c).edit().remove("user");
        if(user.isEmpty()&&password.isEmpty()){
            edit.remove("loginIv").remove("login").apply();
            return;
        }
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE,key(LOGIN,true));
        String raw=new JSONArray().put(user).put(password).toString();
        byte[] encrypted=cipher.doFinal(raw.getBytes(StandardCharsets.UTF_8));
        edit.putString("loginIv",Base64.encodeToString(cipher.getIV(),Base64.NO_WRAP))
            .putString("login",Base64.encodeToString(encrypted,Base64.NO_WRAP)).apply();
    }

    static String[] readLogin(Context c)throws Exception {
        SharedPreferences p=prefs(c);
        if(!p.contains("login"))return new String[]{p.getString("user",""),""};
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE,key(LOGIN,false),new GCMParameterSpec(128,
                Base64.decode(p.getString("loginIv",""),Base64.NO_WRAP)));
        JSONArray pair=new JSONArray(new String(cipher.doFinal(
                Base64.decode(p.getString("login",""),Base64.NO_WRAP)),StandardCharsets.UTF_8));
        return new String[]{pair.getString(0),pair.getString(1)};
    }

    static void clear(Context c) throws Exception {
        prefs(c).edit().remove("label").remove("pin").remove("iv").remove("data").apply();
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        store.deleteEntry(ALIAS);
    }
}
