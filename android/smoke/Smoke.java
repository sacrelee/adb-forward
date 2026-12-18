package local.caradb.forward;

import android.app.*;
import android.content.*;
import android.os.*;
import android.widget.*;
import android.util.Base64;
import java.security.SecureRandom;
import java.util.concurrent.atomic.AtomicReference;

// Install this separate test APK only on a fresh emulator. It never uses a real profile.
public final class Smoke extends Instrumentation {
    @Override public void onCreate(Bundle b){super.onCreate(b);start();}
    private static String randomKey(){
        byte[] k=new byte[32];new SecureRandom().nextBytes(k);
        return Base64.encodeToString(k,Base64.NO_WRAP);
    }
    private void assertThat(boolean condition,String message){
        if(!condition)throw new AssertionError(message);
    }
    private TextView field(Activity a,String name){
        try{
            java.lang.reflect.Field member=MainActivity.class.getDeclaredField(name);
            member.setAccessible(true);
            return (TextView)member.get(a);
        }catch(Exception e){throw new AssertionError(e);}
    }
    private String state(){
        AtomicReference<String> result=new AtomicReference<>();
        runOnMainSync(()->result.set(TunnelService.phase+" "+TunnelService.attempt+" "+TunnelService.error));
        return result.get();
    }
    private void await(String prefix,int seconds){
        long end=SystemClock.elapsedRealtime()+seconds*1000L;
        while(SystemClock.elapsedRealtime()<end){
            if(state().startsWith(prefix))return;
            SystemClock.sleep(150);
        }
        throw new AssertionError("expected "+prefix+", got "+state());
    }
    @Override public void onStart(){
        Context c=getTargetContext();
        Bundle out=new Bundle();
        boolean synthetic=false;
        try{
            assertThat(Build.FINGERPRINT.contains("generic")||Build.PRODUCT.contains("sdk"),"emulator only");
            assertThat(!Vault.prefs(c).contains("data"),"requires empty profile");
            String key=randomKey();
            String raw="[Interface]\nAddress=192.0.2.2/32\nPrivateKey="+key+"\n[Peer]\nPublicKey="+randomKey()+"\nEndpoint=127.0.0.1:12345\nAllowedIPs=192.0.2.1/32\n";
            SharedPreferences prefs=Vault.prefs(c);
            assertThat(!prefs.contains("login")&&!prefs.contains("user"),"requires clean login");
            assertThat(Vault.listenPort(prefs)==5678,"default port");
            prefs.edit().remove("listenV3").putBoolean("listenV2",true).putInt("listen",6566).apply();
            assertThat(Vault.listenPort(prefs)==5678,"upgrade from 1.2");
            prefs.edit().putInt("listen",6566).apply();
            assertThat(Vault.listenPort(prefs)==6566,"respect subsequent edits");
            prefs.edit().remove("listenV3").putInt("listen",45789).apply();
            assertThat(Vault.listenPort(prefs)==45789,"preserve custom port");
            prefs.edit().remove("listenV3").remove("listenV2").putInt("listen",35555).putString("user","example").putString("host","192.0.2.1").apply();
            Activity firstPage=startActivitySync(new Intent(c,MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            String pass="  "+randomKey()+"!  ";
            runOnMainSync(()->{
                assertThat(field(firstPage,"user").getText().toString().equals("example"),"username migration");
                assertThat(field(firstPage,"listen").getText().toString().equals("5678"),"port migration");
                field(firstPage,"user").setText("testfixture");
                field(firstPage,"password").setText(pass);
                assertThat(field(firstPage,"password").getTransformationMethod()!=null,"mask by default");
                field(firstPage,"reveal").performClick();
                firstPage.finish();
            });
            waitForIdleSync();
            SystemClock.sleep(650);
            String[] pair=Vault.readLogin(c);
            assertThat(pair[0].equals("testfixture")&&pair[1].equals(pass),"persist on leaving");
            assertThat(!prefs.getAll().toString().contains(pass)&&!prefs.getAll().toString().contains("testfixture")&&!prefs.contains("user"),"login encrypted");
            Activity a=startActivitySync(new Intent(c,MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            String label=Engine.check(c,raw);
            assertThat(label.startsWith("192.0.2.2")&&!label.contains(key),"native config validation");
            Vault.save(c,raw,label);synthetic=true;
            assertThat(Vault.read(c).equals(raw)&&!Vault.prefs(c).getAll().toString().contains(key),"profile encryption");
            runOnMainSync(()->{
                assertThat(field(a,"user").getText().toString().equals("testfixture")&&field(a,"password").getText().toString().equals(pass),"restore login");
                assertThat(field(a,"password").getTransformationMethod()==null,"remember reveal");
                field(a,"reveal").performClick();
                field(a,"password").setText(pass+"changed");
                field(a,"primary").performClick();
                assertThat(field(a,"password").getText().toString().equals(pass+"changed"),"start keeps password");
            });
            await("wait 1",20);
            String first=state();
            assertThat(first.contains("ADB")||first.contains("WireGuard"),"unexpected error "+first);
            runOnMainSync(()->a.moveTaskToBack(true));
            await("wait 2",23);
            assertThat(c.getSystemService(NotificationManager.class).getActiveNotifications().length>0,"foreground notification");
            runOnMainSync(()->TunnelService.command(c,TunnelService.STOP));
            await("off",4);
            SystemClock.sleep(4800);
            assertThat(state().startsWith("off 2"),"stop cancels queued retry");
            assertThat(c.getSystemService(NotificationManager.class).getActiveNotifications().length==0,"notification removed");
            assertThat(Vault.readLogin(c)[1].equals(pass+"changed"),"stop keeps latest login");
            Vault.clear(c);
            assertThat(Vault.readLogin(c)[1].equals(pass+"changed"),"independent of WireGuard");
            Vault.saveLogin(c,"","");
            assertThat(!prefs.contains("login")&&!prefs.contains("loginIv"),"explicit clear");
            out.putString("result","PASS 5678 migration, login encryption, restore, edit, visibility, start, background retry, stop, clear");
        }catch(Throwable e){
            out.putString("result","FAIL "+e.toString()+" "+(e.getStackTrace().length==0?"":e.getStackTrace()[0].toString()));
        }finally{
            if(synthetic){
                runOnMainSync(()->TunnelService.command(c,TunnelService.STOP));
                try{Vault.clear(c);Vault.prefs(c).edit().clear().commit();}catch(Exception e){out.putString("cleanup","failed");}
            }
        }
        finish(Activity.RESULT_OK,out);
    }
}
