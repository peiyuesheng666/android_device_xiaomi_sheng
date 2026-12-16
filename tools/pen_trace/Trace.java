// SPDX-License-Identifier: Apache-2.0
package org.sheng.pentrace;
import java.io.*;
import java.util.*;
import java.util.zip.*;

final class Trace {
    final StringBuilder rows = new StringBuilder("event_ms,delivery_ms,down_ms,action,device,pointer,tool,x_px,y_px,pressure,tilt_rad,orientation_rad,distance,size,buttons,flags,source,historical,contact_gap_ms\n");
    final StringBuilder notes = new StringBuilder();
    final HashMap<Long,Long> last = new HashMap<>();
    int samples, downs, ups, cancels, gaps, marks, fingers, zero, pen;
    long maxGap;
    boolean full;
    final ByteArrayOutputStream raw=new ByteArrayOutputStream();
    final StringBuilder meta=new StringBuilder();
    volatile int contacts,drops;
    void note(long t,String text){if(notes.length()<200000) notes.append(t).append(' ').append(text).append('\n');}
    void mark(long t){note(t,"USER_MARK #"+(++marks)+" after_row="+samples);}
    long put(long t,long delivery,long start,String action,int dev,int id,int tool,float x,float y,float pressure,float tilt,float orientation,float distance,float size,int buttons,int flags,int source,boolean hist){
        if(rows.length()>=6000000){full=true;return -1;}
        long key=((long)dev<<32)|(id&0xffffffffL);
        boolean stylus=tool==2||tool==4;
        long gap=-1;
        if(tool==1) fingers++;
        if(!stylus){x=-1;y=-1;}
        if(stylus){
            pen++;
            if(action.equals("DOWN")){downs++;last.put(key,t);}
            if(action.equals("MOVE")){
                Long prev=last.put(key,t);
                if(prev!=null && t>=prev){gap=t-prev;maxGap=Math.max(gap,maxGap);if(gap>=50)gaps++;}
                if(pressure==0)zero++;
            }
            if(action.equals("UP")){ups++;last.remove(key);}
            if(action.equals("CANCEL")){cancels++;last.remove(key);}
        }
        samples++;
        rows.append(t).append(',').append(delivery).append(',').append(start).append(',').append(action).append(',').append(dev).append(',').append(id).append(',').append(tool).append(',').append(x).append(',').append(y).append(',').append(pressure).append(',').append(tilt).append(',').append(orientation).append(',').append(distance).append(',').append(size).append(',').append(buttons).append(',').append(flags).append(',').append(source).append(',').append(hist?1:0).append(',').append(gap).append('\n');
        return gap;
    }
    String summary(){return "笔采样 "+pen+"    落笔 "+downs+"    抬笔 "+ups+"    取消 "+cancels+"    标记 "+marks;}
    void save(OutputStream out)throws IOException{
        try(ZipOutputStream z=new ZipOutputStream(out)){
            entry(z,"summary.txt",summary()+"\nrows="+samples+" finger_rows="+fingers+" zero_pressure_moves="+zero+" gap_50ms="+gaps+" max_move_gap_ms="+maxGap+" full="+full+"\n时间为相对开始的毫秒。工具 1 手指，2 笔，4 橡皮。停笔也会产生长间隔，请结合 USER_MARK 分析。\n"+notes);
            entry(z,"events.csv",rows.toString());
            if(meta.length()>0){
                entry(z,"nvt.txt",meta.toString());
                z.putNextEntry(new ZipEntry("nvt.csv"));
                z.write("monotonic_us,node,type,code,value\n".getBytes("US-ASCII"));raw.writeTo(z);z.closeEntry();
            }
        }
    }
    private void entry(ZipOutputStream z,String name,String data)throws IOException{
        z.putNextEntry(new ZipEntry(name));z.write(data.getBytes("UTF-8"));z.closeEntry();
    }
}
