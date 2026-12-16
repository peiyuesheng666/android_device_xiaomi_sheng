// SPDX-License-Identifier: Apache-2.0
package org.sheng.pentrace;
import java.io.*;
import java.util.zip.*;
class TraceTest {
 static Trace t=new Trace();
 static void sample(int time,String action,int tool){t.put(time,time+1,0,action,4,tool,tool,100,200,.5f,0,0,0,0,0,0,0,false);}
 public static void main(String[] args)throws Exception{
  sample(0,"DOWN",2);sample(4,"MOVE",2);sample(70,"MOVE",2);sample(71,"CANCEL",2);t.mark(80);
  sample(200,"DOWN",2);sample(205,"UP",2);sample(222,"DOWN",1);sample(225,"HOVER_MOVE",2);
  assert t.maxGap==66 && t.gaps==1 && t.downs==2 && t.cancels==1 && t.ups==1 && t.fingers==1 && t.marks==1;
  ByteArrayOutputStream b=new ByteArrayOutputStream(); t.save(b);
  try(ZipInputStream in=new ZipInputStream(new ByteArrayInputStream(b.toByteArray()))){
   assert in.getNextEntry().getName().equals("summary.txt");assert new String(in.readAllBytes(),"UTF-8").contains("80 USER_MARK #1 after_row=4");
   assert in.getNextEntry().getName().equals("events.csv");String[] rows=new String(in.readAllBytes(),"UTF-8").split("\n");assert rows.length==9;for(String r:rows)assert r.split(",").length==19;assert in.getNextEntry()==null;
  }
  assert t.rows.toString().contains("222,223,0,DOWN,4,1,1,-1.0,-1.0,");
  t.meta.append("READY 1000\n");t.raw.write("1010000,1,1,330,1\n".getBytes());b.reset();t.save(b);
  try(ZipInputStream in=new ZipInputStream(new ByteArrayInputStream(b.toByteArray()))){
    in.getNextEntry();in.getNextEntry();assert in.getNextEntry().getName().equals("nvt.txt");assert in.getNextEntry().getName().equals("nvt.csv");assert new String(in.readAllBytes()).contains("1010000,1,1,330,1");
  }
  System.out.println("PASS dual ZIP and finger coordinate redaction");
  for(int i=0;i<150000&&!t.full;i++)sample(i,"MOVE",2);assert t.full;System.out.println("PASS gap, cancel, resumed stroke, mixed input, mark, ZIP, CSV, capture limit");
 }
}
