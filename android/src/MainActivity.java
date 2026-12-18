package local.caradb.forward;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.*;
import android.text.InputType;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import static local.caradb.forward.TunnelService.*;

public final class MainActivity extends Activity {
    private static final int INK=0xFFF3F7FA, DIM=0xFFADBDCE, MINT=0xFF72E3C8, AMBER=0xFFFFC678,
        RED=0xFFFF9B93, WELL=0xFF0F1926, CARD=0xFF152230, BUTTON=0xFF24374A;
    private static final int FULL=-1, AUTO=-2;
    private final Handler clock=new Handler(Looper.getMainLooper());
    private final Runnable refresh=new Runnable(){
        public void run(){render();clock.postDelayed(this,1000);}
    };
    private SharedPreferences prefs;
    private EditText host,user,port,listen,password;
    private TextView profile,state,description,notice,timer,pinLabel,summary,tag;
    private Button choose,paste,clear,primary,again,trust,reset,copy;
    private LinearLayout authBox;
    private boolean loading;
    private boolean loginDirty;
    private Button reveal;
    private final Runnable persistLogin=this::saveLogin;
    private Preset preset;
    private AdbControl adb;
    private Button activate,usb,network;
    private TextView adbStatus;
    private boolean changing;
    private String localMessage="";
    private final List<View> inputs=new ArrayList<>();

    private int dp(int n){return Math.round(getResources().getDisplayMetrics().density*n);}
    private GradientDrawable bg(int color,int r){
        GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(r));return d;
    }
    private LinearLayout box(boolean row){
        LinearLayout b=new LinearLayout(this);
        b.setOrientation(row?LinearLayout.HORIZONTAL:LinearLayout.VERTICAL);
        b.setGravity(row?Gravity.CENTER_VERTICAL:Gravity.START);
        return b;
    }
    private <T extends View> T add(LinearLayout parent,T v,int w,int h,float weight,int top){
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(w>0?dp(w):w,h>0?dp(h):h,weight);
        lp.topMargin=dp(top);parent.addView(v,lp);return v;
    }
    private void gap(LinearLayout p,int w){add(p,new View(this),w,1,0,0);}
    private TextView text(String s,int size,int color,boolean bold){
        TextView t=new TextView(this);t.setText(s);t.setTextSize(size);t.setTextColor(color);
        t.setTypeface(Typeface.create("sans-serif"+(bold?"-medium":""),Typeface.NORMAL));
        t.setLineSpacing(dp(3),1);return t;
    }
    private TextView line(LinearLayout p,String s,int size,int color,int margin){
        return add(p,text(s,size,color,false),FULL,AUTO,0,margin);
    }
    private Button button(String title,View.OnClickListener action){
        Button b=new Button(this);b.setText(title);b.setAllCaps(false);b.setTextSize(20);
        b.setTextColor(INK);b.setBackground(bg(BUTTON,13));b.setMinWidth(0);
        b.setMinimumWidth(0);b.setPadding(dp(18),0,dp(18),0);b.setOnClickListener(action);return b;
    }
    private LinearLayout card(LinearLayout parent,int top){
        LinearLayout c=add(parent,box(false),FULL,AUTO,0,top);
        c.setBackground(bg(CARD,23));c.setPadding(dp(30),dp(26),dp(30),dp(30));return c;
    }
    private EditText field(LinearLayout p,String title,String hint,String value,int type,float weight){
        LinearLayout item=add(p,box(false),0,AUTO,weight,0);
        line(item,title,18,DIM,0);
        EditText e=add(item,new EditText(this),FULL,60,0,8);
        e.setInputType(type);e.setSingleLine(true);e.setTextColor(INK);e.setTextSize(21);
        e.setHint(hint);e.setHintTextColor(0xFF8294A7);e.setText(value);e.setBackground(bg(WELL,12));
        e.setPadding(dp(15),0,dp(15),0);e.setSaveEnabled(false);
        e.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        inputs.add(e);return e;
    }
    @Override public void onCreate(Bundle b){
        super.onCreate(b);
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_SECURE,WindowManager.LayoutParams.FLAG_SECURE);
        prefs=Vault.prefs(this);preset=Preset.read(this);adb=new AdbControl(this);
        ScrollView scroll=new ScrollView(this);scroll.setFillViewport(true);
        LinearLayout root=box(false);scroll.addView(root);
        root.setFocusableInTouchMode(true);root.setPadding(dp(64),dp(34),dp(64),dp(32));
        LinearLayout header=add(root,box(true),FULL,AUTO,0,0);
        ImageView logo=add(header,new ImageView(this),62,62,0,0);logo.setImageResource(R.drawable.launcher);
        gap(header,18);add(header,text("ADB Forward",34,INK,true),AUTO,AUTO,0,0);gap(header,22);
        add(header,text("车机远程调试",21,DIM,false),0,AUTO,1,0);
        tag=add(header,text("",19,MINT,true),AUTO,AUTO,0,0);
        tag.setBackground(bg(CARD,25));tag.setPadding(dp(22),dp(11),dp(22),dp(11));
        LinearLayout columns=add(root,box(true),FULL,AUTO,0,29);columns.setGravity(Gravity.TOP);
        LinearLayout left=add(columns,box(false),0,AUTO,1.12f,0);gap(columns,24);
        LinearLayout right=add(columns,box(false),0,AUTO,1f,0);

        LinearLayout wg=card(left,0);
        LinearLayout wghead=add(wg,box(true),FULL,AUTO,0,0);
        add(wghead,text("WireGuard",26,INK,true),0,AUTO,1,0);
        clear=add(wghead,button("移除配置",v->clearProfile()),AUTO,50,0,0);
        profile=line(wg,"",20,DIM,12);profile.setTextIsSelectable(true);
        LinearLayout importRow=add(wg,box(true),FULL,AUTO,0,18);
        if(preset!=null){
            activate=add(importRow,button("激活预设",v->activatePreset()),0,58,1,0);
            activate.setTextColor(MINT);inputs.add(activate);gap(importRow,16);
        }
        choose=add(importRow,button("导入 .conf 文件",v->pick()),0,58,1,0);gap(importRow,16);
        paste=add(importRow,button("输入配置文本",v->manual()),0,58,1,0);
        inputs.add(choose);inputs.add(paste);inputs.add(clear);

        LinearLayout ssh=card(left,22);
        LinearLayout sshhead=add(ssh,box(true),FULL,AUTO,0,0);
        add(sshhead,text("SSH 服务器",26,INK,true),0,AUTO,1,0);
        reset=add(sshhead,button("重置主机指纹",v->resetPin()),AUTO,48,0,0);
        inputs.add(reset);
        LinearLayout row=add(ssh,box(true),FULL,AUTO,0,16);
        host=field(row,"隧道内 IPv4 地址","例 192.0.2.20",prefs.getString("host",preset==null?"":preset.host),InputType.TYPE_CLASS_PHONE,1.4f);
        gap(row,16);
        port=field(row,"SSH 端口","22",String.valueOf(prefs.getInt("port",22)),InputType.TYPE_CLASS_NUMBER,.65f);
        gap(row,16);
        listen=field(row,"远端监听端口",String.valueOf(Vault.DEFAULT_LISTEN),String.valueOf(Vault.listenPort(prefs)),InputType.TYPE_CLASS_NUMBER,.88f);
        row=add(ssh,box(true),FULL,AUTO,0,18);
        String[] login={"",""};
        try{login=Vault.readLogin(this);}
        catch(Exception e){localMessage="无法读取已保存的 SSH 登录信息，请检查密钥库或重新填写";}
        user=field(row,"SSH 用户名","远端账户",login[0],InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS,1);
        gap(row,16);
        password=field(row,"SSH 密码","自动加密保存",login[1],InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD,1.3f);
        gap(row,12);
        reveal=add(row,button("显示",v->showPassword(password.getTransformationMethod()!=null)),100,60,0,32);
        showPassword(prefs.getBoolean("showPassword",false));
        android.text.TextWatcher watcher=new android.text.TextWatcher(){
            public void beforeTextChanged(CharSequence s,int start,int count,int after){}
            public void onTextChanged(CharSequence s,int start,int before,int count){}
            public void afterTextChanged(android.text.Editable s){
                loginDirty=true;
                clock.removeCallbacks(persistLogin);
                clock.postDelayed(persistLogin,400);
            }
        };
        user.addTextChangedListener(watcher);password.addTextChangedListener(watcher);
        if(prefs.contains("user")){loginDirty=true;clock.post(persistLogin);}
        line(ssh,"账号密码自动加密保存在车机上。清空输入框即可移除对应内容。",17,DIM,18);

        LinearLayout debug=card(left,22);
        add(debug,text("车机 ADB",24,INK,true),FULL,AUTO,0,0);
        adbStatus=line(debug,"",19,DIM,9);
        if(adb.available()){
            LinearLayout controls=add(debug,box(true),FULL,AUTO,0,14);
            usb=add(controls,button("",v->confirmAdb(false)),0,56,1,0);
            gap(controls,16);
            network=add(controls,button("",v->confirmAdb(true)),0,56,1,0);
            usb.setFilterTouchesWhenObscured(true);network.setFilterTouchesWhenObscured(true);
        }

        LinearLayout live=card(right,0);
        LinearLayout title=add(live,box(true),FULL,AUTO,0,0);
        add(title,text("转发状态",23,DIM,true),0,AUTO,1,0);
        timer=add(title,text("",19,DIM,false),AUTO,AUTO,0,0);
        state=add(live,text("",38,INK,true),FULL,AUTO,0,20);
        description=line(live,"",21,DIM,7);
        summary=line(live,"",21,INK,24);summary.setBackground(bg(WELL,14));
        summary.setPadding(dp(22),dp(21),dp(22),dp(21));
        authBox=add(live,box(false),FULL,AUTO,0,17);
        pinLabel=line(authBox,"",19,AMBER,0);pinLabel.setTextIsSelectable(true);
        trust=add(authBox,button("指纹一致，信任并连接",v->command(this,TRUST)),FULL,56,0,14);
        primary=add(live,button("",v->{if(running)command(this,STOP);else start();}),FULL,72,0,24);
        primary.setTextSize(24);
        again=add(live,button("立即重试",v->command(this,RETRY)),FULL,52,0,12);
        LinearLayout info=card(right,22);
        LinearLayout sub=add(info,box(true),FULL,AUTO,0,0);
        add(sub,text("连接诊断",24,INK,true),0,AUTO,1,0);
        copy=add(sub,button("复制错误",v->copyError()),AUTO,48,0,0);
        notice=line(info,"",19,DIM,14);notice.setTextIsSelectable(true);
        line(root,"仅在停车和可信网络下开启。结束后停止转发，并关闭车机的网络调试。",18,DIM,24);
        setContentView(scroll);
        render();
    }

    private String value(EditText e){return e.getText().toString().trim();}
    private void showPassword(boolean visible){
        int cursor=password.getSelectionStart();
        password.setTransformationMethod(visible?null:android.text.method.PasswordTransformationMethod.getInstance());
        if(cursor>=0)password.setSelection(Math.min(cursor,password.length()));
        reveal.setText(visible?"隐藏":"显示");
        if(visible!=prefs.getBoolean("showPassword",false))prefs.edit().putBoolean("showPassword",visible).apply();
    }
    private boolean saveLogin(){
        clock.removeCallbacks(persistLogin);
        if(!loginDirty)return true;
        try{
            Vault.saveLogin(this,user.getText().toString(),password.getText().toString());
            loginDirty=false;
            return true;
        }catch(Exception e){
            message("SSH 登录信息保存失败，请检查系统密钥库");
            return false;
        }
    }
    private void start(){
        if(!saveLogin())return;
        if(!prefs.contains("data")){message("请先导入车机专用的 WireGuard 配置");return;}
        int portNum,listenNum;
        try{portNum=Integer.parseInt(value(port));listenNum=Integer.parseInt(value(listen));}
        catch(Exception e){message("请填写两个端口");return;}
        if(portNum<1||portNum>65535||listenNum<1024||listenNum>65535){message("SSH 端口范围 1–65535，监听端口范围 1024–65535");return;}
        String username=value(user),address=value(host);
        if(!android.util.Patterns.IP_ADDRESS.matcher(address).matches()||address.contains(":")){message("请填写 SSH 服务器 IPv4 地址");return;}
        if(!username.matches("[A-Za-z0-9_][A-Za-z0-9_.-]{0,63}")){message("请填写有效的 SSH 用户名");return;}
        if(password.length()==0){message("请输入 SSH 密码");return;}
        SharedPreferences.Editor edit=prefs.edit();
        if(!address.equals(prefs.getString("host",""))||portNum!=prefs.getInt("port",0))edit.remove("pin");
        edit.putString("host",address).putInt("port",portNum).putInt("listen",listenNum).apply();
        localMessage="";
        try{request(this,password.getText().toString());}
        catch(RuntimeException e){message("系统拒绝启动前台服务，请检查权限");}
    }

    @Override protected void onResume(){super.onResume();observer=this::render;clock.removeCallbacks(refresh);refresh.run();}
    @Override protected void onPause(){saveLogin();clock.removeCallbacks(refresh);observer=null;super.onPause();}
    private void render(){
        if(isDestroyed())return;
        boolean ready=prefs.contains("data"),active=phase.equals("active"),wait=phase.equals("wait");
        String label=prefs.getString("label","");
        profile.setText(ready?"车机地址与公钥  ·  "+label:preset==null?
                "导入一个独立 Peer。只转发 SSH 流量，不接管系统 VPN。":
                "待激活    "+preset.address+"    ·    "+preset.endpoint);
        profile.setTextColor(ready?MINT:DIM);
        for(View e:inputs)enable(e,!running&&!loading&&!changing);
        if(activate!=null)activate.setVisibility(ready?View.GONE:View.VISIBLE);
        renderAdb();
        clear.setVisibility(ready?View.VISIBLE:View.GONE);
        reset.setVisibility(prefs.contains("pin")?View.VISIBLE:View.GONE);
        tag.setText(running?"●  调试会话已开启":"○  调试会话未开启");
        tag.setTextColor(running?MINT:DIM);
        state.setText(title());state.setTextColor(active?MINT:running?AMBER:phase.equals("error")?RED:INK);
        long now=SystemClock.elapsedRealtime();
        long seconds=activeSince>0?(now-activeSince)/1000:0;
        timer.setText(active?String.format(Locale.ROOT,"%02d:%02d:%02d",seconds/3600,seconds/60%60,seconds%60):
                wait?Math.max(0,(next-now+999)/1000)+" 秒后重试":running?"第 "+attempt+" 次连接":"自动重连已启用");
        description.setText(loading?"正在校验并加密配置…":detail);
        summary.setText("远端回环    127.0.0.1:"+value(listen)+"\n      ↓          WireGuard  /  SSH\n车机 ADB    127.0.0.1:5555");
        authBox.setVisibility(phase.equals("trust")?View.VISIBLE:View.GONE);
        pinLabel.setText("请与服务器管理员核对 SSH 指纹\n"+fingerprint);
        primary.setText(running?"停止转发":"开始转发");
        primary.setTextColor(running?RED:WELL);
        primary.setBackground(bg(running?0xFF442831:MINT,15));primary.setEnabled(!loading&&!changing);
        again.setVisibility(wait?View.VISIBLE:View.GONE);
        String issue=localMessage.isEmpty()?error:localMessage;
        copy.setVisibility(issue.isEmpty()?View.GONE:View.VISIBLE);
        notice.setTextColor(issue.isEmpty()?DIM:RED);
        notice.setText(issue.isEmpty()?(active?"远端监听已确认。请在远端使用 adb connect 127.0.0.1:"+value(listen)+"，并在车机上核对 ADB 授权。":
                "先在车机中开启网络调试（TCP 5555）。网络故障会自动重试，最长间隔 30 秒。"):issue);
    }
    private void enable(View v,boolean enabled){v.setEnabled(enabled);v.setAlpha(enabled?1f:.5f);}
    private void renderAdb(){
        if(usb==null){adbStatus.setText("当前无平台权限，请在车机系统中开关网络调试。");return;}
        try{
            AdbControl.State s=adb.state();
            adbStatus.setText(changing?"正在切换，等待 adbd 响应…":s.label());
            usb.setText(s.usb?"关闭 USB 调试":"开启 USB 调试");
            network.setText(s.port>0?"关闭网络调试":"开启网络调试 · 5555");
            boolean idle=!running&&!loading&&!changing;
            enable(usb,idle&&s.port<=0);
            enable(network,idle&&(s.port<=0||s.port==5555));
        }catch(Exception e){
            adbStatus.setText("系统拒绝读取调试状态，请检查平台权限");
            enable(usb,false);enable(network,false);
        }
    }
    private void confirmAdb(boolean tcp){
        if(running||loading||changing)return;
        AdbControl.State s;
        try{s=adb.state();}catch(Exception e){message("无法读取调试状态");return;}
        boolean on=tcp?s.port<=0:!s.usb;
        String title=(on?"开启":"关闭")+(tcp?"网络调试":"USB 调试");
        String warning=tcp&&on?"将同时启用 USB 调试。TCP 5555 可能向局域网开放。停止转发后还需单独关闭网络调试。":
                tcp?"将关闭 TCP 监听，保留当前 USB 调试设置。":"将修改系统 USB 调试设置。";
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle(title+"？")
            .setMessage(warning+"已有调试连接可能中断。请停车并确认网络可信。")
            .setNegativeButton("取消",null).setPositiveButton(title,(d,w)->{
                if(running||loading||changing)return;
                changing=true;localMessage="";render();
                new Thread(()->{
                    String failure="";
                    try{adb.change(tcp,on);}
                    catch(Exception e){failure="ADB · "+e.getMessage();}
                    final String issue=failure;
                    runOnUiThread(()->{
                        changing=false;if(isDestroyed())return;
                        if(!issue.isEmpty())message(issue);else render();
                    });
                },"adb-control").start();
            }).show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setFilterTouchesWhenObscured(true);
    }
    private void activatePreset(){
        EditText code=new EditText(this);
        code.setSaveEnabled(false);code.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        code.setSingleLine(true);code.setHint("26 位激活码，可省略分隔符");
        code.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);
        AlertDialog d=new AlertDialog.Builder(this).setTitle("激活车机 WireGuard")
            .setMessage(preset.address+"    ·    "+preset.endpoint+"\n激活码等同于私钥，请妥善保管。")
            .setView(code).setNegativeButton("取消",null).setPositiveButton("激活",(dialog,w)->{
                try{load(null,preset.config(value(code)),true);}
                catch(IllegalArgumentException e){message(e.getMessage());}
                catch(Exception e){message("无法生成车机配置");}
            }).create();
        d.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        d.setOnDismissListener(x->code.setText(""));d.show();
    }
    private void message(String s){localMessage=s;Toast.makeText(this,s,Toast.LENGTH_LONG).show();render();}
    private void copyError(){
        getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("ADB Forward",notice.getText()));
        Toast.makeText(this,"已复制，请检查网络地址后再分享",Toast.LENGTH_SHORT).show();
    }
    private void pick(){
        Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
        try{startActivityForResult(i,11);}catch(ActivityNotFoundException e){message("系统没有文件选择器，可改用配置文本");}
    }
    @Override protected void onActivityResult(int code,int result,Intent data){
        super.onActivityResult(code,result,data);
        if(code==11&&result==RESULT_OK&&data!=null&&"content".equals(data.getScheme()))load(data.getData(),null);
    }
    private void manual(){
        EditText e=new EditText(this);e.setHint("[Interface] …");e.setMinLines(6);e.setMaxLines(10);
        e.setSaveEnabled(false);e.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        e.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_MULTI_LINE|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        e.setTransformationMethod(android.text.method.PasswordTransformationMethod.getInstance());
        AlertDialog d=new AlertDialog.Builder(this).setTitle("WireGuard 配置文本")
            .setMessage("配置含私钥，请在可信设备上操作，并清除剪贴板。优先使用文件导入。").setView(e)
            .setNegativeButton("取消",null).setPositiveButton("导入",(dialog,x)->load(null,e.getText().toString())).create();
        d.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);d.setOnDismissListener(x->e.setText(""));d.show();
    }
    private void load(Uri uri,String text){load(uri,text,false);}
    private void load(Uri uri,String text,boolean builtin){
        if(loading||running||changing)return;
        loading=true;localMessage="";render();
        new Thread(()->{
            try{
                String raw=text;
                if(uri!=null){
                    try(InputStream in=getContentResolver().openInputStream(uri);ByteArrayOutputStream out=new ByteArrayOutputStream()){
                        byte[] buf=new byte[4096];int n;
                        while((n=in.read(buf))!=-1){if(out.size()+n>16384)throw new IOException();out.write(buf,0,n);}
                        raw=out.toString("UTF-8");
                    }
                }
                if(raw==null||raw.getBytes(StandardCharsets.UTF_8).length>16384)throw new IOException();
                String label=Engine.check(this,raw);
                if(builtin)preset.verify(label);
                Vault.save(this,raw,label);
                if(builtin)runOnUiThread(()->host.setText(preset.host));
                done(null);
            }catch(IllegalArgumentException e){done(e.getMessage());}
            catch(Exception e){done("导入失败，请检查文件（最多 16 KB）和系统密钥库 · "+e.getClass().getSimpleName());}
        },"import-profile").start();
    }
    private void done(String issue){
        runOnUiThread(()->{loading=false;if(isDestroyed())return;
            if(issue!=null){message(issue);return;}
            phase="off";error="";detail="配置已保存，可开始转发";
            Toast.makeText(this,"WireGuard 配置已加密保存",Toast.LENGTH_SHORT).show();render();
        });
    }
    private void clearProfile(){
        new AlertDialog.Builder(this).setTitle("移除本机配置？").setMessage("将删除已导入的 WireGuard 配置与 SSH 指纹，保留 SSH 账号和密码。")
         .setNegativeButton("取消",null).setPositiveButton("移除",(d,w)->{
            try{Vault.clear(this);phase="off";detail="请导入配置";error=localMessage="";render();}
            catch(Exception e){message("无法清理密钥库");}
         }).show();
    }
    private void resetPin(){
        new AlertDialog.Builder(this).setTitle("重置 SSH 主机指纹？").setMessage("仅在已核实服务器更换密钥后操作。下次连接需要重新确认。")
          .setNegativeButton("取消",null).setPositiveButton("重置",(d,w)->{prefs.edit().remove("pin").apply();render();}).show();
    }
}
