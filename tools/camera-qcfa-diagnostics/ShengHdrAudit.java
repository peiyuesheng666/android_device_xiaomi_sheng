package local.sheng.hdraudit;
import android.hardware.camera2.*;
import android.hardware.camera2.params.*;
import android.media.*;
import android.graphics.*;
import android.os.*;
import java.util.*;
import java.util.concurrent.*;
public class ShengHdrAudit extends android.app.Activity {
 boolean started;
 public void onResume(){
  super.onResume();
  if(started)return;
  started=true;
  getWindow().addFlags(128);
  new Thread(()->{
   for(String mode:List.of("hlg","pair","triple")){
    android.util.Log.i("ShengAudit",mode);
    try{runProbe(new String[]{mode});}
    catch(Exception e){android.util.Log.e("ShengAudit",mode,e);}
   }
   runOnUiThread(this::finish);
  }).start();
 }
 void runProbe(String[] args) throws Exception {
  CameraManager m=getSystemService(CameraManager.class);
  CameraCharacteristics c=m.getCameraCharacteristics("0");
  StreamConfigurationMap map=c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
  System.out.println("highspeed="+Arrays.toString(map.getHighSpeedVideoSizes())+" jpegR="+Arrays.toString(map.getOutputSizes(ImageFormat.JPEG_R))+" profiles="+c.get(CameraCharacteristics.REQUEST_AVAILABLE_DYNAMIC_RANGE_PROFILES));
  Executor ex=getMainExecutor();
  CompletableFuture<CameraDevice> opened=new CompletableFuture<>();
  m.openCamera("0",ex,new CameraDevice.StateCallback(){public void onOpened(CameraDevice d){opened.complete(d);} public void onDisconnected(CameraDevice d){d.close();} public void onError(CameraDevice d,int e){opened.completeExceptionally(new Exception("open "+e));d.close();}});
  try(CameraDevice d=opened.get(5,TimeUnit.SECONDS)){
   boolean pair=args[0].equals("pair")||args[0].equals("triple");
   int fmt=args[0].equals("hdr")?ImageFormat.JPEG:ImageFormat.YCBCR_P010;
   HandlerThread ht=new HandlerThread("drain");ht.start();
   try(ImageReader ir=ImageReader.newInstance(1920,1080,fmt,3);ImageReader preview=ImageReader.newInstance(1280,720,ImageFormat.YUV_420_888,3);ImageReader sdr=ImageReader.newInstance(1920,1080,ImageFormat.YUV_420_888,3)){
    preview.setOnImageAvailableListener(reader->{try(Image i=reader.acquireLatestImage()){}},new Handler(ht.getLooper()));
    boolean video=fmt!=ImageFormat.JPEG;
    OutputConfiguration out=new OutputConfiguration(ir.getSurface());
    if(video)out.setDynamicRangeProfile(DynamicRangeProfiles.HLG10);
    List<OutputConfiguration> outputs=new ArrayList<>();
    outputs.add(out);
    if(pair)outputs.add(new OutputConfiguration(sdr.getSurface()));
    if(!video||args[0].equals("triple"))outputs.add(new OutputConfiguration(preview.getSurface()));
    CompletableFuture<CameraCaptureSession> ready=new CompletableFuture<>();
    SessionConfiguration config=new SessionConfiguration(0,outputs,ex,new CameraCaptureSession.StateCallback(){public void onConfigured(CameraCaptureSession s){ready.complete(s);}public void onConfigureFailed(CameraCaptureSession s){ready.completeExceptionally(new Exception("configure failed"));}});
    System.out.println("format="+fmt+" supported="+d.isSessionConfigurationSupported(config));
    d.createCaptureSession(config);
    try(CameraCaptureSession s=ready.get(6,TimeUnit.SECONDS)){
     CaptureRequest.Builder b=d.createCaptureRequest(2);b.addTarget(ir.getSurface());
     if(pair)b.addTarget(sdr.getSurface());
     if(!video||args[0].equals("triple")){
      CaptureRequest.Builder p=d.createCaptureRequest(1);p.addTarget(preview.getSurface());
      if(args[0].equals("hdr")){for(CaptureRequest.Builder req:List.of(p,b)){req.set(CaptureRequest.CONTROL_MODE,2);req.set(CaptureRequest.CONTROL_SCENE_MODE,18);}}
      s.setSingleRepeatingRequest(p.build(),ex,new CameraCaptureSession.CaptureCallback(){});
      Thread.sleep(1500);
     }
     CompletableFuture<TotalCaptureResult> result=new CompletableFuture<>();
     s.captureSingleRequest(b.build(),ex,new CameraCaptureSession.CaptureCallback(){public void onCaptureCompleted(CameraCaptureSession s,CaptureRequest q,TotalCaptureResult r){result.complete(r);}public void onCaptureFailed(CameraCaptureSession s,CaptureRequest q,CaptureFailure f){result.completeExceptionally(new Exception("capture failed "+f.getReason()));}});
     TotalCaptureResult r=result.get(6,TimeUnit.SECONDS);
     System.out.println("scene="+r.get(CaptureResult.CONTROL_SCENE_MODE)+" timestamp="+r.get(CaptureResult.SENSOR_TIMESTAMP));
     Thread.sleep(250);
     if(pair)try(Image base=sdr.acquireNextImage()){System.out.println("sdrTs="+base.getTimestamp());}
     try(Image im=ir.acquireNextImage()){System.out.println("image="+im.getFormat()+" timestamp="+im.getTimestamp()+" dataspace="+im.getDataSpace());if(video){Image.Plane y=im.getPlanes()[0];java.nio.ByteBuffer pixels=y.getBuffer().order(java.nio.ByteOrder.LITTLE_ENDIAN);int[] bins=new int[4];for(int row=0;row<im.getHeight();row++)for(int col=0;col<im.getWidth();col++)bins[(pixels.getShort(row*y.getRowStride()+col*y.getPixelStride())>>>6)&3]++;System.out.println("lowBits="+Arrays.toString(bins));}else{java.nio.ByteBuffer buf=im.getPlanes()[0].getBuffer();byte[] data=new byte[buf.remaining()];buf.get(data);System.out.println("gainmap="+BitmapFactory.decodeByteArray(data,0,data.length).hasGainmap());}}
    }
   }finally{ht.quitSafely();}
  }
 }
}
