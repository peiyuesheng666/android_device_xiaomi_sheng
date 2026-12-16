// SPDX-License-Identifier: Apache-2.0
package org.sheng.pentrace;
import android.app.*;
import android.content.*;
import android.graphics.*;
import android.hardware.input.InputManager;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.*;

public final class Main extends Activity implements InputManager.InputDeviceListener {
    Trace trace=new Trace(); long origin,updated;
    boolean active,saving,foreground,requested;
    Raw raw; Button low,reset;TextView info;
    void connect(){
        if(!foreground||raw!=null||saving||active)return;
        requested=false;raw=new Raw(this,trace);info.setText("等待 Root 授权 · 若授权后暂停，请重新点底层采集");refresh();
        Raw r=raw;r.launch();info.postDelayed(()->{if(raw==r&&!active){r.stop();if(r.proc!=null)r.proc.destroy();}},30000);
    }
    void authorized(Raw r){
        if(raw!=r||!foreground||r.stopping||!hasWindowFocus()){r.stop();return;}
        try{r.proc.getOutputStream().write('G');r.proc.getOutputStream().flush();requested=true;}
        catch(IOException e){r.stop();}
    }
    void ready(Raw r){
        if(raw!=r||!foreground||!hasWindowFocus()||r.stopping||!requested){r.stop();return;}
        start();trace.note(now(),"NVT_SYNC origin_uptime_ms="+origin);
        info.setText("双层记录中 · 60 秒自动停止。仅画测试线，勿切换应用。");
    }
    void finished(Raw r,String result){
        if(raw!=r)return;
        if(active)stop("RAW_END");raw=null;refresh();info.setText(result);
    }
    TextView status,hint; Button record,mark,export; Pad pad;
    InputManager input;
    final HashSet<Integer> seen=new HashSet<>();
    final int ink=0xff143d38,green=0xff126456;
    long now(){return SystemClock.uptimeMillis()-origin;}
    int dp(int n){return Math.round(getResources().getDisplayMetrics().density*n);}
    TextView label(String text,int sp){TextView v=new TextView(this);v.setText(text);v.setTextSize(sp);v.setTextColor(ink);v.setPadding(0,dp(4),0,dp(4));return v;}
    Button button(LinearLayout row,String text,View.OnClickListener click){
        Button b=new Button(this);b.setText(text);b.setTextSize(15);b.setTextColor(Color.WHITE);b.setBackgroundTintList(android.content.res.ColorStateList.valueOf(green));b.setOnClickListener(click);
        row.addView(b,new LinearLayout.LayoutParams(0,dp(54),1));return b;
    }
    @Override public void onCreate(Bundle b){super.onCreate(b);
        input=getSystemService(InputManager.class);
        LinearLayout root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);root.setBackgroundColor(0xffedf5f2);
        root.setOnApplyWindowInsetsListener((v,i)->{v.setPadding(dp(16)+i.getSystemWindowInsetLeft(),dp(6)+i.getSystemWindowInsetTop(),dp(16)+i.getSystemWindowInsetRight(),dp(8)+i.getSystemWindowInsetBottom());return i;});
        root.addView(label("普通版手写笔  /  断触记录",21));
        hint=label("点开始，笔尖不离屏连续画圈或波浪。只画测试线，日志含笔迹坐标和触点，请勿写隐私内容。",15);root.addView(hint);
        LinearLayout tools=new LinearLayout(this);root.addView(tools);
        low=button(tools,"底层采集",v->{
            if(raw!=null){stop("USER_STOP");return;}
            new AlertDialog.Builder(this).setTitle("NVT 双层采集 · 60 秒")
              .setMessage("需要已安装诊断模块并授权 Root。仅记录 NVT 笔轨迹、压力、屏幕接触状态及本画布事件，不记录其他应用或键盘。请勿输入隐私信息。切到后台或点暂停即停止。")
              .setPositiveButton("同意并开始",(d,k)->low.postDelayed(this::connect,300)).setNegativeButton("取消",null).show();});
        info=label("2.0 · 已安装模块请点左侧底层采集。下方按钮只记应用层。",14);tools.addView(info,new LinearLayout.LayoutParams(0,-2,2));
        pad=new Pad();root.addView(pad,new LinearLayout.LayoutParams(-1,0,1));
        status=label("",14);root.addView(status);
        LinearLayout row=new LinearLayout(this);root.addView(row);
        record=button(row,"开始记录",v->{if(active)stop("STOP");else start();});
        mark=button(row,"刚才断触",v->{if(!saving&&trace.samples>0){trace.mark(now());refresh();hint.setText("已标记 #"+trace.marks+"，可继续画线或直接导出。标记不会清除前面的记录。");}});
        export=button(row,"导出 ZIP",v->{if(raw!=null||saving||(trace.samples==0&&trace.meta.length()==0))return;stop("SAVE");
            Intent pick=new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/zip").putExtra(Intent.EXTRA_TITLE,"ShengPen-"+System.currentTimeMillis()+".zip");
            try{startActivityForResult(pick,42);}catch(ActivityNotFoundException e){hint.setText("未找到系统文件选择器，请启用系统文件应用。");}});
        reset=button(row,"重置",v->{if(!saving)new AlertDialog.Builder(this).setMessage("清空本次记录和画布？已导出的文件不受影响。").setNegativeButton("取消",null).setPositiveButton("清空",(d,k)->{stop("RESET");trace=new Trace();seen.clear();pad.clear();info.setText("已重置，请重新点底层采集。");refresh();hint.setText("已重置，请点开始记录。");}).show();});
        setContentView(root);refresh();
    }
    void start(){if(saving)return;
        if(trace.full){hint.setText("记录已满，请先导出再重置。");return;}
        if(trace.notes.length()==0){origin=SystemClock.uptimeMillis();trace.note(0,"ShengPenTrace 2.0 model="+Build.MODEL+" device="+Build.DEVICE+" Android="+Build.VERSION.RELEASE+" build="+Build.DISPLAY+" kernel="+System.getProperty("os.version"));}
        trace.last.clear();pad.prev.clear();active=true;pad.setKeepScreenOn(true);trace.note(now(),"START");try{trace.note(now(),"high_touch_polling_rate_enable="+android.provider.Settings.System.getInt(getContentResolver(),"high_touch_polling_rate_enable",-1));}catch(SecurityException ex){trace.note(now(),"rate unavailable");}pad.geometry();
        hint.setText("记录中 · 连续画线，先悬腕，再让掌根贴屏。发现断线请马上点「刚才断触」。");refresh();
    }
    void stop(String why){if(raw!=null)raw.stop();if(active)trace.note(now(),why);active=false;pad.setKeepScreenOn(false);refresh();hint.setText(trace.full?"已达记录上限，请导出后重置。":"已暂停，记录保留。可继续记录或导出 ZIP。");}
    void refresh(){updated=now();record.setText(active?"暂停":trace.samples==0?"开始记录":"继续记录");mark.setEnabled(!saving&&(active||trace.samples>0));export.setEnabled(!saving&&raw==null&&(trace.samples>0||trace.meta.length()>0));record.setEnabled(!saving&&(raw==null||active));low.setText(raw==null?"底层采集":"停止采集");low.setEnabled(!saving&&(raw!=null||(!active&&!trace.full&&trace.raw.size()<8500000)));reset.setEnabled(!saving&&raw==null);stats();}
    void stats(){status.setText(trace.summary()+(raw==null?"    ≥50 ms 间隔 "+trace.gaps:"    底层落笔 "+trace.contacts)+(trace.pen==0&&trace.fingers>0?"   未识别为笔":""));}
    @Override protected void onActivityResult(int code,int result,Intent data){super.onActivityResult(code,result,data);if(code!=42||result!=RESULT_OK||data==null||data.getData()==null)return;
        saving=true;refresh();hint.setText("正在导出…");new Thread(()->{
            String resultText;
            try(OutputStream out=getContentResolver().openOutputStream(data.getData(),"wt")){if(out==null)throw new IOException();trace.save(out);resultText="已导出。请将 ZIP 和手写笔型号发给测试组织者。";}
            catch(Exception e){resultText="导出失败，原记录还在。请重试并保存到下载目录。";}
            final String message=resultText;runOnUiThread(()->{saving=false;refresh();hint.setText(message);});
        }).start();
    }
    @Override public void onWindowFocusChanged(boolean focused){
        super.onWindowFocusChanged(focused);
        if(!focused && raw!=null && requested)stop("WINDOW_FOCUS_LOST");
    }
    @Override protected void onResume(){super.onResume();foreground=true;input.registerInputDeviceListener(this,null);}
    @Override protected void onPause(){foreground=false;if(active||raw!=null)stop("APP_PAUSE");input.unregisterInputDeviceListener(this);super.onPause();}
    void change(int id,String kind){if(active){seen.remove(id);trace.note(now(),"INPUT_"+kind+" id="+id);}}
    public void onInputDeviceAdded(int id){change(id,"ADDED");}
    public void onInputDeviceRemoved(int id){change(id,"REMOVED");}
    public void onInputDeviceChanged(int id){change(id,"CHANGED");}
    final class Pad extends View {
        final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        final HashMap<Long,PointF> prev=new HashMap<>(); Bitmap bitmap;Canvas paper;
        Pad(){super(Main.this);setBackgroundColor(Color.WHITE);paint.setStrokeCap(Paint.Cap.ROUND);}
        void geometry(){trace.note(now(),"CANVAS "+getWidth()+"x"+getHeight()+" rotation="+getDisplay().getRotation()+" Hz="+getDisplay().getRefreshRate());}
        void clear(){prev.clear();if(bitmap!=null)bitmap.eraseColor(Color.TRANSPARENT);invalidate();}
        @Override protected void onSizeChanged(int w,int h,int ow,int oh){if(w<=0||h<=0)return;bitmap=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);paper=new Canvas(bitmap);prev.clear();if(active)geometry();}
        @Override protected void onDraw(Canvas c){paint.setColor(0xffdbe9e6);paint.setStrokeWidth(1);int step=dp(32);for(int x=step;x<getWidth();x+=step)c.drawLine(x,0,x,getHeight(),paint);for(int y=step;y<getHeight();y+=step)c.drawLine(0,y,getWidth(),y,paint);if(bitmap!=null)c.drawBitmap(bitmap,0,0,null);}
        @Override public boolean onTouchEvent(MotionEvent e){if(active)capture(e);return true;}
        @Override public boolean onHoverEvent(MotionEvent e){if(active&&e.isFromSource(InputDevice.SOURCE_STYLUS))capture(e);return true;}
        float axis(MotionEvent e,int a,int p,int h){return h<0?e.getAxisValue(a,p):e.getHistoricalAxisValue(a,p,h);}
        void capture(MotionEvent e){
            int dev=e.getDeviceId(),action=e.getActionMasked();long delivery=now();
            if(seen.add(dev)){InputDevice d=e.getDevice();if(d!=null)trace.note(delivery,"INPUT id="+dev+" vendor="+d.getVendorId()+" product="+d.getProductId()+" sources="+d.getSources());}
            for(int k=0;k<=e.getHistorySize();k++){
                int h=k==e.getHistorySize()?-1:k;
                long time=(h<0?e.getEventTime():e.getHistoricalEventTime(h))-origin;
                for(int p=0;p<e.getPointerCount();p++){
                    int a=h<0?action:(action==MotionEvent.ACTION_HOVER_MOVE?MotionEvent.ACTION_HOVER_MOVE:MotionEvent.ACTION_MOVE);
                    if(a==5||a==6)a=p==e.getActionIndex()?(a==5?0:1):2;
                    String kind=MotionEvent.actionToString(a).replace("ACTION_","");
                    int tool=e.getToolType(p),id=e.getPointerId(p);
                    float x=axis(e,0,p,h),y=axis(e,1,p,h);
                    long gap=trace.put(time,delivery,e.getDownTime()-origin,kind,dev,id,tool,x,y,axis(e,2,p,h),axis(e,25,p,h),axis(e,8,p,h),axis(e,24,p,h),axis(e,3,p,h),e.getButtonState(),e.getFlags(),e.getSource(),h>=0);
                    if(trace.full){stop("FULL");return;}
                    if((tool==2||tool==4)&&a<=3){long key=((long)dev<<32)|(id&0xffffffffL);PointF old=prev.get(key);
                        paint.setColor(a==3||gap>=50?0xffdb6737:green);paint.setStrokeWidth(dp(2));
                        if(old!=null&&a!=0&&a!=3)paper.drawLine(old.x,old.y,x,y,paint);else paper.drawPoint(x,y,paint);
                        if(a==1||a==3)prev.remove(key);else prev.put(key,new PointF(x,y));
                    }
                }
            }
            if(delivery-updated>=150||action==1||action==3||trace.samples==1){updated=delivery;stats();export.setEnabled(raw==null);}invalidate();
        }
    }
}
