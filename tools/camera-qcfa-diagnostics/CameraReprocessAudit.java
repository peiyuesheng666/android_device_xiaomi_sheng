// SPDX-License-Identifier: Apache-2.0
// Bounded configuration-only audit of OEM full-resolution YUV reprocessing.
// Does not submit capture requests or alter camera metadata/settings.
import android.content.Context;
import android.hardware.camera2.*;
import android.hardware.camera2.params.*;
import android.media.*;
import android.os.*;
import java.util.*;
import java.util.concurrent.*;
public final class CameraReprocessAudit {
 public static void main(String[] args) {
  Thread guard=new Thread(()->{try{Thread.sleep(16000);}catch(Exception e){}System.err.println("AUDIT_TIMEOUT");System.err.flush();Runtime.getRuntime().halt(124);});guard.setDaemon(true);guard.start();
  int rc=1; HandlerThread thread=null; CameraDevice[] device={null}; CameraCaptureSession[] session={null}; ImageReader reader=null; ImageWriter[] writer={null};
  try {
   Looper.prepareMainLooper();Class<?> at=Class.forName("android.app.ActivityThread");Object activity=at.getMethod("systemMain").invoke(null);Context context=(Context)at.getMethod("getSystemContext").invoke(activity);
   int w=Integer.parseInt(args[1]),h=Integer.parseInt(args[2]);String id=args[0];
   thread=new HandlerThread("reprocess-audit");thread.start();Handler handler=new Handler(thread.getLooper());CountDownLatch done=new CountDownLatch(1);boolean[] success={false};
   reader=ImageReader.newInstance(w,h,256,2);final ImageReader jpeg=reader;
   context.getSystemService(CameraManager.class).openCamera(id,new CameraDevice.StateCallback(){
    public void onOpened(CameraDevice d){device[0]=d;System.out.println("OPENED "+d.getId());try{
     SessionConfiguration sc=new SessionConfiguration(0,Arrays.asList(new OutputConfiguration(jpeg.getSurface())),r->handler.post(r),new CameraCaptureSession.StateCallback(){
      public void onConfigured(CameraCaptureSession s){session[0]=s;try{System.out.println("CONFIGURED reprocessable="+s.isReprocessable()+" input="+s.getInputSurface());writer[0]=ImageWriter.newInstance(s.getInputSurface(),2);System.out.println("IMAGE_WRITER_READY");success[0]=true;}catch(Exception e){System.out.println("WRITER_ERROR "+e);}finally{done.countDown();}}
      public void onConfigureFailed(CameraCaptureSession s){session[0]=s;System.out.println("CONFIGURE_FAILED");done.countDown();}
     });sc.setInputConfiguration(new InputConfiguration(w,h,35));sc.setSessionParameters(d.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).build());d.createCaptureSession(sc);
    }catch(Exception e){System.out.println("CONFIGURE_ERROR "+e);done.countDown();}}
    public void onDisconnected(CameraDevice d){device[0]=d;System.out.println("DISCONNECTED");done.countDown();}
    public void onError(CameraDevice d,int e){device[0]=d;System.out.println("OPEN_ERROR "+e);done.countDown();}
   },handler);
   if(!done.await(10,TimeUnit.SECONDS))System.out.println("CONFIGURE_TIMEOUT");
   rc=success[0]?0:2;
  }catch(Exception e){System.out.println("AUDIT_ERROR "+e);e.printStackTrace(System.out);}
  finally{try{if(session[0]!=null)session[0].close();if(device[0]!=null)device[0].close();if(writer[0]!=null)writer[0].close();if(reader!=null)reader.close();if(thread!=null)thread.quitSafely();}catch(Exception e){System.out.println("CLOSE_ERROR "+e);}System.out.println("AUDIT_DONE rc="+rc);System.out.flush();}
  System.exit(rc);
 }
}
