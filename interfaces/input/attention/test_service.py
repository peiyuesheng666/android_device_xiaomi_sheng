#!/usr/bin/env python3
# SPDX-License-Identifier: Apache-2.0
"""Exercise patched service methods with fake Binder/clock, not an Android integration test."""
from pathlib import Path
import argparse, re, subprocess, tempfile
parser=argparse.ArgumentParser()
parser.add_argument('--source',type=Path,required=True,help='Unmodified framework AttentionManagerService.java')
parser.add_argument('--patch',type=Path,default=Path(__file__).with_name('AttentionManagerService.java.patch'))
a=parser.parse_args()
here=Path(__file__).resolve().parent
with tempfile.TemporaryDirectory(prefix='sheng-attention-test.') as temp:
 work=Path(temp); patched=work/a.source.name
 subprocess.run(['patch','--batch','--forward','-F0','-o',str(patched),str(a.source)],input=a.patch.read_bytes(),check=True)
 source=patched.read_text()
 def block(marker):
  start=source.index(marker); opening=source.index('{',start); depth=1; end=opening+1
  while depth:
   if source[end]=='{':depth+=1
   elif source[end]=='}':depth-=1
   end+=1
  return re.sub(r'@\w+(?:\([^)]*\))?\s*','',source[start:end])
 parts=[block(m) for m in ['boolean checkAttention(', 'void cancelAttentionCheck(', 'private void cancelAfterTimeoutLocked(', 'static final class AttentionCheck {', 'private void handlePendingCallbackLocked(', 'protected class AttentionHandler extends Handler {', 'void cancel() {']]
 prelude=r"""
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
public class AttentionManagerService {
 interface ScreenAttentionRequest {}
 static final int ATTENTION_FAILURE_CANCELLED=3, ATTENTION_FAILURE_UNKNOWN=2;
 static final int SERVICE_BINDING_WAIT_MILLIS=1000;
 static final boolean DEBUG=false;
 static final String LOG_TAG="test";
 final Object mLock=new Object();
 boolean mIsServiceEnabled=true;
 final Privacy mPrivacyManager=new Privacy();
 final Power mPowerManager=new Power();
 long mStaleAfterMillis=1000, bindingDelay;
 IAttentionService mService;
 AttentionCheck mCurrentAttentionCheck;
 Proximity mCurrentProximityUpdate;
 Component mComponentName=new Component();
 Cache mAttentionCheckCacheBuffer;
 final AttentionHandler mAttentionHandler=new AttentionHandler();
 final AtomicInteger cacheWrites=new AtomicInteger();
 static class SystemClock {static volatile long now=100;static long uptimeMillis(){return now;}}
 static class Privacy {boolean isSensorPrivacyEnabled(int sensor){return false;}}
 static class SensorPrivacyManager {static class Sensors {static final int CAMERA=1;}}
 static class Power {boolean isInteractive(){return true;}boolean isPowerSaveMode(){return false;}}
 static class Component {String getClassName(){return "com.xiaomi.aon.AonAttentionService";}}
 static class RemoteException extends Exception {private static final long serialVersionUID=1L;}
 static class Slog {static void w(String a,String b){}static void w(String a,String b,Exception e){}static void e(String a,String b){}static void e(String a,String b,Exception e){}static void d(String a,String b){}}
 static class FrameworkStatsLog {static final int ATTENTION_MANAGER_SERVICE_RESULT_REPORTED=1;static void write(int a,int b){}}
 static class IndentingPrintWriter {void increaseIndent(){}void decreaseIndent(){}void println(String s){}}
 static abstract class AttentionCallbackInternal {abstract void onSuccess(int result,long timestamp);abstract void onFailure(int error);}
 interface IAttentionCallback {void onSuccess(int r,long t);void onFailure(int e);abstract class Stub implements IAttentionCallback {}}
 interface IAttentionService {void checkAttention(IAttentionCallback c)throws RemoteException;void cancelAttentionCheck(IAttentionCallback c)throws RemoteException;void onStartProximityUpdates(Object c)throws RemoteException;}
 static class FakeRemote implements IAttentionService {
  int checks,cancels;boolean fail;IAttentionCallback last;
  public void checkAttention(IAttentionCallback c)throws RemoteException{if(fail)throw new RemoteException();checks++;last=c;}
  public void cancelAttentionCheck(IAttentionCallback c){cancels++;}
  public void onStartProximityUpdates(Object c){}
 }
 static class AttentionCheckCache {long mLastComputed,mTimestamp;int mResult;AttentionCheckCache(long computed,int result,long timestamp){mLastComputed=computed;mResult=result;mTimestamp=timestamp;}}
 static class Cache {AttentionCheckCache value;AttentionCheckCache getLast(){return value;}}
 static class Proximity {boolean mStartedUpdates;Object mIProximityUpdateCallback;void cancelUpdates(){}}
 static class Message {int what;Object obj;Message(int w,Object o){what=w;obj=o;}}
 static class Looper {static Looper myLooper(){return new Looper();}}
 static class Handler {
  final List<Message> pending=new ArrayList<>();Handler(Looper l){}
  Message obtainMessage(int w,Object o){return new Message(w,o);}
  void sendMessageDelayed(Message m,long delay){pending.add(m);}
  void handleMessage(Message m){}
 }
 boolean isServiceAvailable(){return true;}
 void freeIfInactiveLocked(){}
 void bindLocked(){}
 void awaitServiceBinding(long timeout){SystemClock.now+=bindingDelay;}
 void appendResultToAttentionCacheBuffer(AttentionCheckCache cache){cacheWrites.incrementAndGet();}
 void cancelAndUnbindLocked(){if(mCurrentAttentionCheck!=null)cancel();}
 static class Result extends AttentionCallbackInternal {
  final AtomicInteger calls=new AtomicInteger();int result=-1,error=-1;
  void onSuccess(int r,long t){result=r;calls.incrementAndGet();}
  void onFailure(int e){error=e;calls.incrementAndGet();}
 }
 static class Screen extends Result implements ScreenAttentionRequest {}
 static void require(boolean b,String label){if(!b)throw new AssertionError(label);}
"""
 tests=r"""
 public static void main(String[] args)throws Exception {
  AttentionManagerService s=new AttentionManagerService();
  s.cancelAttentionCheck(new Screen());s.cancel();
  FakeRemote remote=new FakeRemote();s.mService=remote;
  Screen first=new Screen();require(s.checkAttention(500,first),"first start");
  AttentionCheck old=s.mCurrentAttentionCheck;
  Message oldTimer=s.mAttentionHandler.pending.get(0);
  s.cancelAttentionCheck(first);
  require(s.mCurrentAttentionCheck==null && first.calls.get()==1 && remote.cancels==1,"MiAON no cancel ack releases request");
  old.mIAttentionCallback.onSuccess(1,100);
  require(first.calls.get()==1 && s.cacheWrites.get()==0,"cancelled result cannot populate cache");
  Screen second=new Screen();require(s.checkAttention(500,second),"restart after cancel");
  AttentionCheck current=s.mCurrentAttentionCheck;
  s.mAttentionHandler.handleMessage(oldTimer);
  require(s.mCurrentAttentionCheck==current && remote.cancels==1,"old timer must not cancel next request");
  s.mAttentionHandler.handleMessage(s.mAttentionHandler.pending.get(1));
  require(s.mCurrentAttentionCheck==null && second.calls.get()==1,"current timer retires request");
  s=new AttentionManagerService();Screen waiting=new Screen();
  require(s.checkAttention(20,waiting),"pending bind accepted");
  SystemClock.now+=21;remote=new FakeRemote();s.mService=remote;s.handlePendingCallbackLocked();
  require(remote.checks==0 && s.mCurrentAttentionCheck==null && waiting.calls.get()==1,"late bind cannot start expired sensor request");
  s=new AttentionManagerService();s.mService=new FakeRemote();s.bindingDelay=100;
  require(!s.checkAttention(50,new Screen()) && s.mCurrentAttentionCheck==null,"binding time included in deadline");
  s=new AttentionManagerService();remote=new FakeRemote();s.mService=remote;
  s.mAttentionCheckCacheBuffer=new Cache();s.mAttentionCheckCacheBuffer.value=new AttentionCheckCache(SystemClock.now,0,SystemClock.now);
  Result ordinary=new Result();require(s.checkAttention(50,ordinary) && ordinary.calls.get()==1 && remote.checks==0,"other clients retain cache");
  Screen fresh=new Screen();require(s.checkAttention(50,fresh) && fresh.calls.get()==0 && remote.checks==1,"screen recheck bypasses stale absent cache");
  s=new AttentionManagerService();remote=new FakeRemote();remote.fail=true;s.mService=remote;
  require(!s.checkAttention(50,new Screen()) && s.mCurrentAttentionCheck==null,"dispatch failure releases request");
  remote.fail=false;require(s.checkAttention(50,new Screen()),"retry after Binder failure");
  s=new AttentionManagerService();s.checkAttention(50,new Screen());remote=new FakeRemote();remote.fail=true;s.mService=remote;
  AttentionCheck failed=s.mCurrentAttentionCheck;s.handlePendingCallbackLocked();
  require(s.mCurrentAttentionCheck==null && ((Result)failed.mCallbackInternal).calls.get()==1,"pending Binder failure releases request");
  failed.mIAttentionCallback.onSuccess(1,SystemClock.now);
  require(((Result)failed.mCallbackInternal).calls.get()==1 && s.cacheWrites.get()==0,"late result after pending failure ignored");
  s=new AttentionManagerService();remote=new FakeRemote();s.mService=remote;Screen expiredResult=new Screen();
  s.checkAttention(10,expiredResult);SystemClock.now+=11;remote.last.onSuccess(1,SystemClock.now);
  require(expiredResult.result==-1 && expiredResult.calls.get()==1 && s.cacheWrites.get()==0,"late success before queued timeout ignored");
  final AttentionManagerService races=new AttentionManagerService();
  ExecutorService pool=Executors.newFixedThreadPool(3);
  try {
   for(int i=0;i<3000;i++){
    Result callback=new Result();AttentionCheck check=new AttentionCheck(callback,races);
    CountDownLatch start=new CountDownLatch(1);
    Future<?> a=pool.submit(()->{await(start);check.mIAttentionCallback.onSuccess(1,0);});
    Future<?> b=pool.submit(()->{await(start);check.mIAttentionCallback.onFailure(2);});
    Future<?> c=pool.submit(()->{await(start);check.cancelInternal();});
    start.countDown();a.get();b.get();c.get();
    require(callback.calls.get()==1,"exactly one completion in race "+i);
   }
  }finally{pool.shutdownNow();}
  System.out.println("PASS: no-ack cancel, old/current timeout, late binding, cache scope, Binder failure, 3000 triple completion races");
 }
 static void await(CountDownLatch latch){try{latch.await();}catch(InterruptedException e){throw new RuntimeException(e);}}
}
"""
 java=work/'AttentionManagerService.java';java.write_text(prelude+'\n'.join(parts)+tests)
 subprocess.run(['javac','-Xlint:all','-d',str(work),str(java)],check=True)
 subprocess.run(['java','-cp',str(work),'AttentionManagerService'],check=True)
