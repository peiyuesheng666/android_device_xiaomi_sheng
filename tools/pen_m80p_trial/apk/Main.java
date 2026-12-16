// SPDX-License-Identifier: Apache-2.0
package org.sheng.m80ptrial;
import android.app.*;
import android.os.Bundle;
import android.widget.*;
import android.view.*;
import java.io.*;
import java.nio.charset.StandardCharsets;

public class Main extends Activity {
    TextView log;
    Button check,start,stop;
    boolean running;
    int dp(int value){return Math.round(value*getResources().getDisplayMetrics().density);}
    Button button(LinearLayout box,String text,View.OnClickListener action){
        Button b=new Button(this);b.setText(text);b.setOnClickListener(action);box.addView(b);return b;
    }
    public void onCreate(Bundle state){
        super.onCreate(state);
        ScrollView scroll=new ScrollView(this);LinearLayout box=new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);box.setPadding(dp(24),dp(52),dp(24),dp(52));scroll.addView(box);
        TextView title=new TextView(this);title.setTextSize(24);title.setText("普通笔临时测试  ·  M80p");box.addView(title);
        TextView help=new TextView(this);help.setTextSize(16);help.setPadding(0,dp(14),0,dp(18));
        help.setText("仅限 sheng PixelOS R2，需 Root。先移除旧试验模块并正常重启。若曾在点操作后异常重启，或仍处于安全模式，只做检查。\n\n取下普通笔，抬起笔尖。出现 ACTIVE 160 后切到笔记应用，先测试悬空和点按，再贴腕画线。保持本应用后台运行，勿强制结束。约 3 分钟后应显示 RESTORED 175。触控异常或无法确认恢复时请重启。");box.addView(help);
        check=button(box,"1   只读检查",v->runTask("check"));
        start=button(box,"2   临时试用 160",v->new AlertDialog.Builder(this).setTitle("确认临时试用？").setMessage("将临时挂载配置并重启触控服务，可能短暂无触控。请先保存工作。若此前点操作后曾异常重启，请取消。")
            .setNegativeButton("取消",null).setPositiveButton("开始",(dialog,i)->runTask("start")).show());start.setEnabled(false);
        stop=button(box,"提前恢复 175",v->runTask("stop"));
        log=new TextView(this);log.setTextIsSelectable(true);log.setTextSize(15);box.addView(log);setContentView(scroll);
    }
    void runTask(String mode){
        if(running&&!mode.equals("stop"))return;
        if(!mode.equals("stop")){running=true;check.setEnabled(false);start.setEnabled(false);log.setText("等待 Root 授权…\n");}
        stop.setEnabled(false);
        new Thread(()->{
            boolean passed=false;
            try(InputStream asset=getAssets().open("trial.sh")){
                String script=new String(asset.readAllBytes(),StandardCharsets.UTF_8);
                String command="exec /system/bin/nsenter -t 1 -m /system/bin/sh -c '"+script.replace("'","'\\''")+"' trial "+mode;
                Process child=new ProcessBuilder("su","-c",command).redirectErrorStream(true).start();child.getOutputStream().close();
                boolean ok=false;
                try(BufferedReader reader=new BufferedReader(new InputStreamReader(child.getInputStream(),StandardCharsets.UTF_8))){
                    for(String line;(line=reader.readLine())!=null;){String msg=line;ok|=msg.equals("CHECK OK");
                        runOnUiThread(()->{log.append(msg+"\n");if(msg.startsWith("ACTIVE 160"))stop.setEnabled(true);});}
                }
                int rc=child.waitFor();passed=ok&&rc==0;
                if(rc!=0)runOnUiThread(()->log.append("未完成，退出码 "+rc+"。请截图。\n"));
            }catch(Exception e){runOnUiThread(()->log.append("Root 执行失败："+e+"\n"));}
            boolean ready=passed;
            runOnUiThread(()->{if(!mode.equals("stop")){running=false;check.setEnabled(true);start.setEnabled(ready);}stop.setEnabled(true);});
        }).start();
    }
}
