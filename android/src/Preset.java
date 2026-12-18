package local.caradb.forward;

import android.content.Context;
import java.util.Base64;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Locale;
import org.json.JSONObject;

// Build-time public routing parameters only. A random code is kept outside the APK.
final class Preset {
    final String address,host,endpoint,gateway,identity;
    Preset(String address,String host,String endpoint,String gateway,String identity){
        this.address=address;this.host=host;this.endpoint=endpoint;
        this.gateway=gateway;this.identity=identity;
    }
    static Preset read(Context c){
        try(BufferedReader r=new BufferedReader(new InputStreamReader(c.getAssets().open("preset.json"),StandardCharsets.UTF_8))){
            StringBuilder text=new StringBuilder();
            String line;while((line=r.readLine())!=null)text.append(line);
            JSONObject j=new JSONObject(text.toString());
            return new Preset(j.getString("address"),j.getString("host"),j.getString("endpoint"),
                    j.getString("gateway"),j.getString("identity"));
        }catch(Exception missing){return null;}
    }
    String config(String code)throws Exception {
        String s=code.toUpperCase(Locale.ROOT).replaceAll("[\\s-]","");
        if(!s.matches("[A-Z2-7]{26}"))throw new IllegalArgumentException("请输入车机专用的 26 位激活码");
        byte[] key=MessageDigest.getInstance("SHA-256").digest(("CarADB/WG/v1/"+s).getBytes(StandardCharsets.US_ASCII));
        key[0]&=248;key[31]=(byte)((key[31]&127)|64);
        String priv=Base64.getEncoder().encodeToString(key);
        Arrays.fill(key,(byte)0);
        return "[Interface]\nAddress = "+address+"/32\nPrivateKey = "+priv+"\nMTU = 1280\n\n"+
            "[Peer]\nPublicKey = "+gateway+"\nEndpoint = "+endpoint+"\nAllowedIPs = "+host+
            "/32\nPersistentKeepalive = 25\n";
    }
    void verify(String label){
        if(!label.equals(address+" · "+identity))throw new IllegalArgumentException("激活码与本车配置不匹配");
    }
}
