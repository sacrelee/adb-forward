package local.caradb.forward;

import android.app.*;
import android.content.*;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import java.io.*;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.*;
import org.json.JSONObject;

public final class TunnelService extends Service {
    static final String START="start", STOP="stop", TRUST="trust", RETRY="retry";
    static final String CHANNEL="debug";
    static final int ID=42;
    static final int[] DELAYS={2,4,8,15,30};
    // All UI state and session transitions are serialized on the main thread.
    static String phase="off", detail="手动启动后建立加密隧道", error="", fingerprint="";
    static long next, activeSince;
    static int attempt;
    static boolean running;
    static Runnable observer;
    private static String pendingPassword;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private String password;
    private int generation,backoff;
    private final Object gate=new Object();
    private Process child;
    private volatile boolean closed;
    private final Runnable retry=this::launch;

    static void request(Context c,String pass){
        if(running)return;
        pendingPassword=pass;
        try {c.startForegroundService(new Intent(c,TunnelService.class).setAction(START));}
        catch(RuntimeException e){ pendingPassword=null;throw e; }
    }
    static void command(Context c,String command){
        if(running)c.startService(new Intent(c,TunnelService.class).setAction(command));
    }

    @Override public void onCreate(){
        super.onCreate();
        getSystemService(NotificationManager.class).createNotificationChannel(
            new NotificationChannel(CHANNEL,"ADB 调试会话",NotificationManager.IMPORTANCE_LOW));
    }
    @Override public IBinder onBind(Intent i){return null;}
    @Override public int onStartCommand(Intent intent,int flags,int id){
        String action=intent==null?"":intent.getAction();
        if(STOP.equals(action)){finishSession("已手动停止");}
        else if(START.equals(action)&&!running&&pendingPassword!=null){
            password=pendingPassword;pendingPassword=null;
            running=true;attempt=backoff=0;error="";fingerprint="";
            launch();
        } else if(running&&TRUST.equals(action)&&phase.equals("trust")&&!fingerprint.isEmpty()){
            Vault.prefs(this).edit().putString("pin",fingerprint).apply();
            fingerprint="";launch();
        } else if(running&&RETRY.equals(action)&&phase.equals("wait")){
            launch();
        } else if(!running) stopSelf();
        return START_NOT_STICKY;
    }
    private Notification notification(){
        PendingIntent open=PendingIntent.getActivity(this,1,new Intent(this,MainActivity.class),PendingIntent.FLAG_IMMUTABLE);
        PendingIntent stop=PendingIntent.getService(this,2,new Intent(this,TunnelService.class).setAction(STOP),PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this,CHANNEL).setSmallIcon(R.drawable.notification)
            .setContentTitle("ADB Forward  ·  "+title()).setContentText("仅限授权调试 · 点此查看详情")
            .setContentIntent(open).addAction(new Notification.Action.Builder(null,"停止转发",stop).build())
            .setVisibility(Notification.VISIBILITY_PRIVATE).setOngoing(true).setOnlyAlertOnce(true).build();
    }
    static String title(){
        switch(phase){
            case "active":return "正在转发";
            case "wait":return "等待重连";
            case "trust":return "确认主机指纹";
            case "off":return "已停止";
            case "error":return "连接失败";
            case "wireguard":return "连接 WireGuard";
            case "ssh":return "连接 SSH";
            default:return "正在检查";
        }
    }
    static String stamp(String message){
        return new SimpleDateFormat("HH:mm:ss",Locale.ROOT).format(new Date())+"  ·  "+message;
    }
    private void publish(String state,String message){
        phase=state;detail=message;
        if(running) startForeground(ID,notification());
        if(observer!=null)observer.run();
    }
    private void launch(){
        main.removeCallbacks(retry);
        if(!running||closed)return;
        next=activeSince=0;attempt++;
        final int version=++generation;
        final String pass=password;
        publish("checking","正在读取本机加密配置");
        worker.execute(()->connect(version,pass));
    }
    private void connect(int version,String pass){
        Process p=null;
        String reason="引擎已退出";
        boolean manual=false;
        try {
            SharedPreferences prefs=Vault.prefs(this);
            JSONObject req=new JSONObject().put("Mode","run").put("Config",Vault.read(this))
                .put("User",Vault.readLogin(this)[0].trim()).put("Host",prefs.getString("host",""))
                .put("Port",prefs.getInt("port",22)).put("Listen",Vault.listenPort(prefs))
                .put("Password",pass).put("Pin",prefs.getString("pin",""));
            synchronized(gate){
                if(closed)return;
                child=p=Engine.spawn(this);
            }
            Engine.send(p,req);
            try(BufferedReader in=Engine.reader(p)){
                String line;
                while((line=in.readLine())!=null){
                    JSONObject msg=new JSONObject(line);
                    String k=msg.getString("kind"), v=msg.getString("message");
                    if(k.equals("error")){reason=v;break;}
                    if(k.equals("trust")||k.equals("changed")||k.equals("auth"))manual=true;
                    main.post(()->event(version,k,v));
                }
            }
            if(!manual&&reason.equals("引擎已退出"))reason+=" · "+p.waitFor();
        }catch(IOException e){reason="引擎启动或通信失败 · "+e.getClass().getSimpleName();}
        catch(Exception e){reason="无法读取加密配置，请检查本机密钥库与登录信息";}
        finally{
            if(p!=null){p.destroyForcibly();synchronized(gate){if(child==p)child=null;}}
        }
        if(!manual){
            final String last=reason;
            main.post(()->failed(version,last));
        }
    }
    private void event(int version,String k,String v){
        if(version!=generation||closed||!running)return;
        switch(k){
            case "trust": fingerprint=v;publish(k,"与服务器指纹核对一致后再继续");return;
            case "auth": case "changed":
                error=stamp(v);finishSession(v);return;
            case "active": activeSince=SystemClock.elapsedRealtime();error="";break;
            case "warning": error=stamp(v);publish("active","隧道在线，请查看连接诊断");return;
            case "traffic": error="";publish("active",v);return;
        }
        publish(k,v);
    }
    private void failed(int version,String message){
        if(version!=generation||closed||!running)return;
        error=stamp(message);
        if(activeSince!=0&&SystemClock.elapsedRealtime()-activeSince>=60000)backoff=0;
        activeSince=0;
        int delay=DELAYS[backoff];
        backoff=Math.min(backoff+1,DELAYS.length-1);
        next=SystemClock.elapsedRealtime()+delay*1000L;
        publish("wait","连接中断，正在自动恢复");
        main.postDelayed(retry,delay*1000L);
    }
    private void finishSession(String message){
        shutdown();
        publish(message.equals("已手动停止")?"off":"error",message);
        stopForeground(true);stopSelf();
    }
    private void shutdown(){
        closed=true;generation++;main.removeCallbacksAndMessages(null);
        synchronized(gate){if(child!=null)child.destroyForcibly();}
        worker.shutdownNow();password=null;pendingPassword=null;fingerprint="";
        running=false;activeSince=next=0;
    }
    @Override public void onDestroy(){
        if(!closed){shutdown();publish("off","前台服务已停止");}
        super.onDestroy();
    }
}
