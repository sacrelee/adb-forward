package local.caradb.forward;

import java.util.*;
import java.nio.file.*;

public final class AdbControlTest {
    private static void check(boolean ok){if(!ok)throw new AssertionError();}
    private static List<String> fields(String config){
        List<String> lines=new ArrayList<>();
        String section="";
        for(String line:config.split("\\R")){
            if(line.startsWith("["))section=line;
            else if(!line.isEmpty())lines.add(section+line);
        }
        Collections.sort(lines);
        return lines;
    }
    private static class Device implements AdbControl.Backend {
        String port="",persist="";
        int dev,usb,portWrites;
        boolean grant=true,reject=false;
        List<Integer> changes=new ArrayList<>();
        public boolean allowed(){return grant;}
        public int get(String n){return AdbControl.DEV.equals(n)?dev:usb;}
        public String prop(String n){
            if(n.equals(AdbControl.PORT))return port;
            if(n.equals("persist.adb.tcp.port"))return persist;
            return usb==1?"running":"stopped";
        }
        public void setPort(String p){port=p;portWrites++;}
        public void put(String n,int v){
            if(n.equals(AdbControl.DEV)){dev=v;return;}
            if(reject&&v==1)throw new SecurityException();
            usb=v;changes.add(v);
        }
        public void pause(long ms){check(ms==150||ms==250);}
    }
    public static void main(String[] args)throws Exception {
        Device d=new Device();
        AdbControl a=new AdbControl(d);
        check(a.change(false,true).usb&&d.dev==1&&d.portWrites==0);
        check(a.change(true,true).port==5555&&d.changes.equals(Arrays.asList(1,0,1)));
        try{a.change(false,false);throw new AssertionError();}catch(IllegalStateException expected){}
        check(a.change(true,false).usb&&d.port.equals("-1"));
        check(!a.change(false,false).usb&&d.portWrites==2);
        d.grant=false;
        try{a.change(true,true);throw new AssertionError();}catch(SecurityException expected){}
        check(d.portWrites==2&&d.usb==0);
        d.grant=true;d.reject=true;d.port="";d.dev=0;
        try{a.change(true,true);throw new AssertionError();}catch(IllegalStateException expected){}
        check(d.port.isEmpty()&&d.dev==0&&d.usb==0);
        d.persist="7777";
        try{a.change(true,true);throw new AssertionError();}catch(IllegalStateException expected){}
        check(a.state().port==7777&&d.port.isEmpty());
        System.out.println("PASS USB, network port, restart, permission, rollback, other port");
        if(args.length==7){
            Preset preset=new Preset(args[0],args[1],args[2],args[3],args[4]);
            String code=Files.readString(Paths.get(args[5]));
            check(fields(preset.config(code.toLowerCase(Locale.ROOT))).equals(fields(Files.readString(Paths.get(args[6])))));
            try{preset.verify("wrong");throw new AssertionError();}catch(IllegalArgumentException expected){}
            System.out.println("PASS APK preset matches live profile and rejects a mismatched identity");
        }
    }
}
