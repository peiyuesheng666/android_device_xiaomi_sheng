#!/usr/bin/env python3
# SPDX-License-Identifier: Apache-2.0
"""Compile actual patched Detector with fake Android services/clock; not device validation."""
from pathlib import Path
import argparse, subprocess, tempfile
p=argparse.ArgumentParser();p.add_argument('--source',type=Path,required=True);a=p.parse_args()
here=Path(__file__).resolve().parent
PREFIX = r"""import java.util.concurrent.atomic.*;
import java.io.PrintWriter;
import java.util.Set;
public class AttentionDetector {
static String NAMESPACE_ATTENTION_MANAGER_SERVICE="attention";
static class Handler {
 Handler(Object looper){} Runnable pending;long due;
 final java.util.ArrayList<Runnable> immediate=new java.util.ArrayList<>();
 void removeCallbacks(Runnable r){if(r==pending) pending=null;}
 void post(Runnable r){immediate.add(r);}
 void drain(){while(!immediate.isEmpty()){var r=immediate.remove(0);r.run();}}
 void postAtTime(Runnable r,long t){pending=r;due=t;}
 void advance(long t){SystemClock.now=t;drain();if(pending!=null && due<=t){var r=pending;pending=null;r.run();}drain();}
}
static class SystemClock {static long now;static long uptimeMillis(){return now;}}
static class PowerManagerInternal {static final int WAKEFULNESS_AWAKE=1;}
static class PowerManager {static final int USER_ACTIVITY_EVENT_ATTENTION=1,USER_ACTIVITY_EVENT_TOUCH=2,USER_ACTIVITY_EVENT_BUTTON=3,USER_ACTIVITY_EVENT_ACCESSIBILITY=4,USER_ACTIVITY_EVENT_OTHER=5;}
static class AttentionService {static final int ATTENTION_SUCCESS_PRESENT=1,ATTENTION_SUCCESS_ABSENT=0;}
static class AttentionManagerInternal {
 int calls,cancels;long timeout;boolean send=true;AttentionCallbackInternal cb;
 boolean isAttentionServiceSupported(){return true;}
 boolean checkAttention(long t,AttentionCallbackInternal c){calls++;timeout=t;cb=c;return send;}
 void cancelAttentionCheck(AttentionCallbackInternal c){cancels++;c.onFailure(3);}
}
interface ScreenAttentionRequest {}
abstract static class AttentionCallbackInternal {public abstract void onSuccess(int r,long t); public abstract void onFailure(int e);}
static class WindowManagerInternal {boolean locked; boolean isKeyguardShowingAndNotOccluded(){return locked;}}
static class ContentResolver {void registerContentObserver(Object a,boolean b,Object c,int d){}}
static class Context {ContentResolver getContentResolver(){return new ContentResolver();}Object getMainLooper(){return null;}Context getResources(){return this;}int getInteger(int k){return 360000;} Object getMainExecutor(){return null;}}
static class ContentObserver {ContentObserver(Handler h){}public void onChange(boolean change){}}
static class LocalServices {static <T> T getService(Class<T> c){try{return c.getDeclaredConstructor().newInstance();}catch(Exception e){throw new Error(e);}}}
static class ActivityManager {static ActivityManager getService(){return new ActivityManager();}void registerUserSwitchObserver(Object o,String t)throws RemoteException{}}
static class SynchronousUserSwitchObserver {public void onUserSwitching(int id)throws RemoteException{}}
static class RemoteException extends Exception {private static final long serialVersionUID=1L;}
static class UserHandle {static int USER_CURRENT=0,USER_ALL=-1;}
static class Settings { static class Secure {static int enabled=1;static String ADAPTIVE_SLEEP="sleep"; static Object getUriFor(String s){return null;}static int getIntForUser(ContentResolver r,String s,int d,int u){return enabled;}}}
static class DeviceConfig { static long getLong(String n,String k,long d){return d;}static void addOnPropertiesChangedListener(String s,Object e,java.util.function.Consumer<DeviceConfig> f){} Set<String> getKeyset(){return Set.of();}}
static class Slog {static void i(String a,String b){}static void v(String a,String b){}static void d(String a,String b){}static void w(String a,String b){}}
static class FrameworkStatsLog {static int SCREEN_TIMEOUT_EXTENSION_REPORTED; static void write(int x,long y){}}
@interface VisibleForTesting {} @interface NonNull {}
public static void main(String[] args){
 for(int i=0;i<12;i++){
  int[] wake={0};Settings.Secure.enabled=1;
  var d=new AttentionDetector(()->wake[0]++,new Object());d.systemReady(new Context());
  var h=d.mDimHandler;var m=d.mAttentionManager;
  h.advance(50000);assert d.updateUserActivity(53000,7000)==51000;assert m.calls==0;
  h.advance(51000);d.updateUserActivity(53000,7000);assert m.calls==1 && m.timeout==9000;
  var first=m.cb;
  if(i==0){h.advance(59999);first.onSuccess(1,0);assert wake[0]==1 && m.calls==1;continue;}
  if(i==1){h.advance(60000);first.onSuccess(1,0);assert wake[0]==0;continue;}
  if(i==2){d.onWakefulnessChangeStarted(3);assert m.cancels==1;first.onSuccess(1,0);assert wake[0]==0;continue;}
  if(i==3){first.onFailure(3);h.advance(53000);assert m.calls==1;continue;}
  h.advance(51600);first.onSuccess(0,0);assert h.pending!=null && wake[0]==0;
  if(i==4)d.onUserActivity(52000,2);
  if(i==5)d.mWindowManager.locked=true;
  if(i==6){Settings.Secure.enabled=0;d.updateEnabledFromSettings(new Context());}
  if(i==7)d.onWakefulnessChangeStarted(3);
  h.advance(53000);if(i<=7){assert m.calls==1; continue;}
  assert m.calls==2 && m.timeout==7000;
  first.onSuccess(1,0);first.onFailure(3);assert wake[0]==0 && d.mRequested.get();
  if(i==8){h.advance(57000);m.cb.onSuccess(1,0);assert wake[0]==1;}
  if(i==9){m.cb.onSuccess(0,0);h.advance(59999);assert m.calls==2 && wake[0]==0;}
  if(i==10){h.advance(60001);m.cb.onSuccess(1,0);assert wake[0]==0;}
  if(i==11){d.onUserActivity(54000,2);assert m.cancels==1;m.cb.onSuccess(1,0);assert wake[0]==0;}
 }
 // A queued old failure is delivered only after a newer request has started.
 var d=new AttentionDetector(()->{},new Object());Settings.Secure.enabled=1;d.systemReady(new Context());
 d.mDimHandler.advance(51000);d.updateUserActivity(53000,7000);
 var old=d.mAttentionManager.cb;old.onFailure(3);
 d.onUserActivity(52000,2);d.mDimHandler.advance(81000);d.updateUserActivity(83000,7000);
 assert d.mRequested.get();old.onFailure(3);d.mDimHandler.drain();assert d.mRequested.get();
 // Failure delivery must not synchronously acquire PowerManager's lock.
 synchronized(d.mLock){
  Thread callback=new Thread(()->d.mAttentionManager.cb.onFailure(3));callback.start();
  try{callback.join(1000);}catch(InterruptedException e){throw new RuntimeException(e);}
  assert !callback.isAlive();
 }
 d.mDimHandler.drain();assert !d.mRequested.get();
 System.out.println("PASS: 12 dim/return scenarios, deferred old failure and callback lock-order checks");
}


"""
with tempfile.TemporaryDirectory(prefix='sheng-detector-test.') as temp:
 work=Path(temp);staged=work/a.source.name
 subprocess.run(['patch','--batch','--forward','-F0','-o',str(staged),str(a.source)],input=(here/(a.source.name+'.patch')).read_bytes(),check=True)
 source=staged.read_text();body=source[source.index('    private static final String TAG'):]
 staged.write_text(PREFIX+body)
 resources=work/'R.java';resources.write_text('package com.android.internal; public class R { public static class integer { public static final int config_attentionMaximumExtension=1; }}')
 subprocess.run(['javac','-Xlint:all','-d',str(work),str(staged),str(resources)],check=True)
 subprocess.run(['java','-ea','-cp',str(work),'AttentionDetector'],check=True)
