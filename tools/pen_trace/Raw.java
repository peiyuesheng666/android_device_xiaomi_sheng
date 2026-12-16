// SPDX-License-Identifier: Apache-2.0
package org.sheng.pentrace;
import java.io.*;
import java.util.concurrent.TimeUnit;


final class Raw {
    static final java.util.regex.Pattern ROW=java.util.regex.Pattern.compile("[0-9]+,[123],[0-9]+,[0-9]+,-?[0-9]+");
    static final String CMD="exec /data/adb/modules/sheng_pen_trace/penread";
    final Main ui; final Trace data; volatile boolean stopping; volatile Process proc;
    Raw(Main ui,Trace data){this.ui=ui;this.data=data;}
    void stop(){stopping=true;Process p=proc;if(p!=null)try{p.getOutputStream().write('S');p.getOutputStream().flush();}catch(IOException ignored){}}
    void launch(){new Thread(()->{
        boolean ready=false,ended=false;String err="未连接：请检查模块已重启生效、Root 已授权";
        try{
            proc=new ProcessBuilder("su","-c",CMD).redirectErrorStream(true).start();
            if(stopping)stop();
            try(BufferedReader br=new BufferedReader(new InputStreamReader(proc.getInputStream()))){
                String line;while((line=br.readLine())!=null){
                    if(line.equals("HELLO 2")){
                        if(stopping)break;
                        ui.runOnUiThread(()->ui.authorized(this));continue;
                    }
                    if(ROW.matcher(line).matches()){
                        if(data.raw.size()>9000000){err="记录已满";break;}
                        data.raw.write((line+"\n").getBytes("US-ASCII"));
                        if(line.endsWith(",0,3,0"))data.drops++;
                        if(line.endsWith(",1,330,1")&&line.charAt(line.indexOf(',')+1)!='3')data.contacts++;
                    }else if(line.startsWith("NODE ")||line.startsWith("AXIS ")||line.startsWith("ERROR ")||line.startsWith("END ")||line.startsWith("READY ")){
                        data.meta.append(line).append('\n');
                        if(line.startsWith("ERROR "))err="底层异常："+line;
                        if(line.startsWith("READY ")){ready=true;ui.runOnUiThread(()->ui.ready(this));}
                        if(line.startsWith("END "))ended=true;
                    }
                }
            }
        }catch(IOException e){err="无法启动采集，请检查 Root 和模块";}
        finally{
            if(proc!=null){try{proc.getOutputStream().close();if(!proc.waitFor(1,TimeUnit.SECONDS))proc.destroy();}catch(Exception ignored){proc.destroy();}}
            String result=ready&&ended?"底层已停止 · 笔接触 "+data.contacts+" 次，丢帧标记 "+data.drops+"。请导出 ZIP。":err;
            ui.runOnUiThread(()->ui.finished(this,result));
        }
    },"PenRead").start();}
}
