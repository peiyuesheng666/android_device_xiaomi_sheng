// SPDX-License-Identifier: Apache-2.0
// Capture and reprocess matching native-size YUV and metadata; no resize or fabricated result.
import android.content.Context;
import android.hardware.camera2.*;
import android.hardware.camera2.params.*;
import android.media.*;
import android.os.*;
import java.io.*;
import java.nio.*;
import java.util.*;
import java.util.concurrent.*;
public final class CameraReprocessCapture {
 static CameraDevice device; static CameraCaptureSession session; static ImageWriter writer;
 static ImageReader yuv,jpeg; static Handler handler; static Image pending; static TotalCaptureResult result;
 static CountDownLatch done=new CountDownLatch(1); static boolean submitted=false,success=false;
 static String path;
 static void fail(String stage,Exception e){System.out.println(stage+" "+e);done.countDown();}
 static void maybeSubmit(){try{
  if(submitted || pending==null || result==null)return;
  Long timestamp=result.get(CaptureResult.SENSOR_TIMESTAMP);
  if(timestamp==null || timestamp!=pending.getTimestamp())throw new IllegalStateException("Image/result timestamp mismatch");
  System.out.println("MATCHED timestamp="+timestamp+" frame="+result.getFrameNumber()+" size="+pending.getWidth()+"x"+pending.getHeight());
  CaptureRequest.Builder b=device.createReprocessCaptureRequest(result);
  b.addTarget(jpeg.getSurface()); b.set(CaptureRequest.JPEG_QUALITY,(byte)95);
  b.set(CaptureRequest.NOISE_REDUCTION_MODE,CaptureRequest.NOISE_REDUCTION_MODE_HIGH_QUALITY);
  b.set(CaptureRequest.EDGE_MODE,CaptureRequest.EDGE_MODE_HIGH_QUALITY);
  writer.queueInputImage(pending);pending=null;submitted=true;
  session.capture(b.build(),new CameraCaptureSession.CaptureCallback(){
   public void onCaptureCompleted(CameraCaptureSession s,CaptureRequest q,TotalCaptureResult r){System.out.println("REPROCESS_RESULT frame="+r.getFrameNumber()+" timestamp="+r.get(CaptureResult.SENSOR_TIMESTAMP));}
   public void onCaptureFailed(CameraCaptureSession s,CaptureRequest q,CaptureFailure f){System.out.println("REPROCESS_FAILED reason="+f.getReason());done.countDown();}
  },handler);
 }catch(Exception e){fail("REPROCESS_ERROR",e);}}
 public static void main(String[] args){
  Thread guard=new Thread(()->{try{Thread.sleep(19000);}catch(Exception e){}System.err.println("AUDIT_TIMEOUT");Runtime.getRuntime().halt(124);});guard.setDaemon(true);guard.start();
  HandlerThread thread=null;
  try{
   String id=args[0];int w=Integer.parseInt(args[1]),h=Integer.parseInt(args[2]);path="/data/local/tmp/sheng-reprocess-"+w+"x"+h+".jpg";
   Looper.prepareMainLooper();Class<?> at=Class.forName("android.app.ActivityThread");Object act=at.getMethod("systemMain").invoke(null);Context ctx=(Context)at.getMethod("getSystemContext").invoke(act);
   thread=new HandlerThread("sheng-reprocess-capture");thread.start();handler=new Handler(thread.getLooper());
   yuv=ImageReader.newInstance(w,h,35,3);jpeg=ImageReader.newInstance(w,h,256,2);
   yuv.setOnImageAvailableListener(reader->{try{Image image=reader.acquireNextImage();if(image==null)return;if(pending!=null||submitted){image.close();return;}pending=image;System.out.println("YUV timestamp="+image.getTimestamp());maybeSubmit();}catch(Exception e){fail("YUV_ERROR",e);}},handler);
   jpeg.setOnImageAvailableListener(reader->{try(Image image=reader.acquireNextImage()){
    if(image==null)return;ByteBuffer b=image.getPlanes()[0].getBuffer();byte[] bytes=new byte[b.remaining()];b.get(bytes);try(FileOutputStream f=new FileOutputStream(path)){f.write(bytes);}success=true;System.out.println("JPEG_SAVED "+path+" bytes="+bytes.length);done.countDown();
   }catch(Exception e){fail("JPEG_ERROR",e);}},handler);
   ctx.getSystemService(CameraManager.class).openCamera(id,new CameraDevice.StateCallback(){
    public void onOpened(CameraDevice d){device=d;System.out.println("OPENED "+id);try{
     SessionConfiguration config=new SessionConfiguration(0,Arrays.asList(new OutputConfiguration(yuv.getSurface()),new OutputConfiguration(jpeg.getSurface())),handler::post,new CameraCaptureSession.StateCallback(){
      public void onConfigured(CameraCaptureSession s){session=s;try{writer=ImageWriter.newInstance(s.getInputSurface(),2);System.out.println("CONFIGURED reprocessable="+s.isReprocessable());CaptureRequest.Builder b=d.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE);b.addTarget(yuv.getSurface());b.set(CaptureRequest.NOISE_REDUCTION_MODE,CaptureRequest.NOISE_REDUCTION_MODE_HIGH_QUALITY);s.capture(b.build(),new CameraCaptureSession.CaptureCallback(){
       public void onCaptureCompleted(CameraCaptureSession ss,CaptureRequest q,TotalCaptureResult r){result=r;System.out.println("SOURCE_RESULT frame="+r.getFrameNumber()+" timestamp="+r.get(CaptureResult.SENSOR_TIMESTAMP)+" iso="+r.get(CaptureResult.SENSOR_SENSITIVITY));maybeSubmit();}
       public void onCaptureFailed(CameraCaptureSession ss,CaptureRequest q,CaptureFailure f){System.out.println("SOURCE_FAILED reason="+f.getReason());done.countDown();}
      },handler);}catch(Exception e){fail("CONFIGURED_ERROR",e);}}
      public void onConfigureFailed(CameraCaptureSession s){session=s;System.out.println("CONFIGURE_FAILED");done.countDown();}
     });config.setInputConfiguration(new InputConfiguration(w,h,35));d.createCaptureSession(config);
    }catch(Exception e){fail("CONFIGURE_ERROR",e);}}
    public void onDisconnected(CameraDevice d){device=d;System.out.println("DISCONNECTED");done.countDown();}
    public void onError(CameraDevice d,int e){device=d;System.out.println("OPEN_ERROR "+e);done.countDown();}
   },handler);
   if(!done.await(15,TimeUnit.SECONDS))System.out.println("CAPTURE_TIMEOUT");
  }catch(Exception e){fail("AUDIT_ERROR",e);}
  finally{try{if(session!=null)session.close();if(device!=null)device.close();if(pending!=null)pending.close();if(writer!=null)writer.close();if(yuv!=null)yuv.close();if(jpeg!=null)jpeg.close();if(thread!=null)thread.quitSafely();}catch(Exception e){System.out.println("CLOSE_ERROR "+e);}System.out.println("AUDIT_DONE success="+success);System.out.flush();}
  System.exit(success?0:2);
 }
}
