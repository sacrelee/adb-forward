package local.caradb.forward;

import android.content.Context;
import android.content.pm.PackageManager;
import android.provider.Settings;
import android.os.SystemClock;
import java.lang.reflect.Method;

// Android 9 debug switches. Only an explicit user action may change them.
final class AdbControl {
    static final String PORT="service.adb.tcp.port";
    static final String USB=Settings.Global.ADB_ENABLED;
    static final String DEV=Settings.Global.DEVELOPMENT_SETTINGS_ENABLED;
    static final class State {
        final boolean usb,daemon;
        final int port;
        State(boolean enabled, boolean running, int port){
            this.usb=enabled;this.daemon=running;this.port=port;
        }
        String label(){
            return "USB 调试 "+(usb?"已开":"已关")+"   ·   网络 "+(port>0?"TCP "+port:"已关")
                    +"   ·   adbd "+(daemon?"运行中":"未运行");
        }
    }

    interface Backend {
        boolean allowed();
        int get(String name);
        String prop(String name) throws Exception;
        void setPort(String value) throws Exception;
        void put(String name,int value) throws Exception;
        void pause(long ms);
    }

    private final Backend io;
    AdbControl(Backend backend){io=backend;}
    AdbControl(Context c){
        Context app=c.getApplicationContext();
        io=new Backend(){
            public boolean allowed(){
                return android.os.Process.myUid()==android.os.Process.SYSTEM_UID &&
                    app.checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS")==PackageManager.PERMISSION_GRANTED;
            }
            public int get(String name){return Settings.Global.getInt(app.getContentResolver(),name,0);}
            public String prop(String name) throws Exception {
                Method get=Class.forName("android.os.SystemProperties").getMethod("get",String.class,String.class);
                return (String)get.invoke(null,name,"");
            }
            public void setPort(String value)throws Exception {
                Class.forName("android.os.SystemProperties").getMethod("set",String.class,String.class).invoke(null,PORT,value);
                if(!value.equals(prop(PORT)))throw new IllegalStateException("系统拒绝更新调试端口");
            }
            public void put(String name,int value)throws Exception {
                if(!Settings.Global.putInt(app.getContentResolver(),name,value)||get(name)!=value)
                    throw new IllegalStateException("系统拒绝更新调试开关");
            }
            public void pause(long ms){SystemClock.sleep(ms);}
        };
    }

    boolean available(){return io.allowed();}
    State state() throws Exception {
        String value=io.prop(PORT);
        if(value.isEmpty())value=io.prop("persist.adb.tcp.port");
        int port=-1;
        try{port=Integer.parseInt(value);}catch(NumberFormatException ignored){}
        return new State(io.get(USB)==1,"running".equals(io.prop("init.svc.adbd")),port);
    }

    synchronized State change(boolean network,boolean enable)throws Exception {
        if(!available())throw new SecurityException("缺少平台权限，请使用车机平台签名版");
        State before=state();
        String old=io.prop(PORT);
        if(!network&&before.port>0)throw new IllegalStateException("请先关闭网络调试");
        if(network&&before.port>0&&before.port!=5555)
            throw new IllegalStateException("已有其他调试端口，请先在原设置中关闭");
        String target=enable?"5555":"-1";
        boolean restart=network&&!target.equals(old);
        int dev=io.get(DEV);
        boolean devChanged=false,portChanged=false;
        try{
            if(restart){io.setPort(target);portChanged=true;}
            if(enable&&dev==0){io.put(DEV,1);devChanged=true;}
            if(restart&&before.usb){
                io.put(USB,0);
                io.pause(250);
            }
            boolean wanted=network?(enable||before.usb):enable;
            io.put(USB,wanted?1:0);
            // The USB settings observer restarts adbd asynchronously.
            for(int i=0;i<16;i++){
                io.pause(150);
                State after=state();
                if(after.usb==wanted&&after.daemon==wanted&&
                    (!network||(enable?after.port==5555:after.port<=0)))return after;
            }
            throw new IllegalStateException("adbd 未在预期时间内切换");
        }catch(Exception e){
            boolean restored=true;
            if(portChanged){
                try{io.setPort(old);}catch(Exception ignored){restored=false;}
            }
            try{
                if(portChanged&&before.usb){io.put(USB,0);io.pause(250);}
                if(io.get(USB)!=(before.usb?1:0))io.put(USB,before.usb?1:0);
            }catch(Exception ignored){restored=false;}
            if(devChanged)try{io.put(DEV,dev);}catch(Exception ignored){restored=false;}
            throw new IllegalStateException("调试切换失败，请核对平台权限与 adbd"+
                    (restored?"":"。回滚未完成，请立即检查系统设置"),e);
        }
    }
}
