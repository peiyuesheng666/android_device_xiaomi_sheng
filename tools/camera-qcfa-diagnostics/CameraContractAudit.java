// SPDX-License-Identifier: Apache-2.0
// Read-only sheng QCFA contract audit; opens no camera and changes no settings.
import android.content.Context;
import android.hardware.camera2.*;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.util.Size;
import java.lang.reflect.*;
import java.util.*;
public final class CameraContractAudit {
 public static void main(String[] args) throws Exception {
  Thread limit = new Thread(() -> { try { Thread.sleep(15000); } catch (InterruptedException e) {} System.err.println("AUDIT_TIMEOUT"); System.err.flush(); Runtime.getRuntime().halt(124); }, "audit-limit"); limit.setDaemon(true); limit.start();
  System.out.println("AUDIT_START");
  android.os.Looper.prepareMainLooper();
  Class<?> at = Class.forName("android.app.ActivityThread");
  Object thread = at.getMethod("systemMain").invoke(null);
  Context context = (Context)at.getMethod("getSystemContext").invoke(thread);
  for (Constructor<?> ctor : TotalCaptureResult.class.getDeclaredConstructors())
   System.out.println("RESULT_CONSTRUCTOR " + ctor);
  for (Field field : TotalCaptureResult.class.getDeclaredFields())
   System.out.println("TOTAL_FIELD " + field);
  for (Method method : CaptureResult.class.getDeclaredMethods())
   if (method.getName().toLowerCase().contains("native"))
    System.out.println("RESULT_NATIVE_METHOD " + method);
  CameraManager manager = context.getSystemService(CameraManager.class);
  System.out.println("MANAGER_READY");
  String[] ids = manager.getCameraIdList();
  System.out.println("IDS " + Arrays.toString(ids));
  for (String id : ids) {
   try {
    CameraCharacteristics c = manager.getCameraCharacteristics(id);
    Integer role = c.get(new CameraCharacteristics.Key<Integer>("com.xiaomi.cameraid.role.cameraId", Integer.class));
    System.out.println("CAMERA " + id + " ROLE " + role + " CAPS " + Arrays.toString(c.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)));
    System.out.println("SENSOR " + id + " FACING " + c.get(CameraCharacteristics.LENS_FACING)
      + " ORIENTATION " + c.get(CameraCharacteristics.SENSOR_ORIENTATION)
      + " PIXEL_ARRAY " + c.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE)
      + " ACTIVE_ARRAY " + c.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)
      + " JPEG_BUDGET " + c.get(new CameraCharacteristics.Key<Integer>("android.jpeg.maxSize", Integer.class)));
    android.hardware.camera2.params.DynamicRangeProfiles profiles =
      c.get(CameraCharacteristics.REQUEST_AVAILABLE_DYNAMIC_RANGE_PROFILES);
    System.out.println("DYNAMIC_RANGE " + id + " " + (profiles == null ? "null" : profiles.getSupportedProfiles()));
    StreamConfigurationMap maximum = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP_MAXIMUM_RESOLUTION);
    for (int format : new int[]{35,256}) {
      System.out.println("MAX_RES_OUTPUT " + id + " FORMAT " + format + " SIZES "
        + (maximum == null ? "null" : Arrays.toString(maximum.getOutputSizes(format))));
    }
    int[] declared = c.get(new CameraCharacteristics.Key<int[]>("xiaomi.scaler.availableStreamConfigurations", int[].class));
    if (declared != null && declared.length % 4 == 0) {
     for (int i=0; i<declared.length; i+=4) {
      if (declared[i+1] == 8160 && declared[i+2] == 6120)
       System.out.println("OEM_FULL_STREAM " + id + " " + Arrays.toString(Arrays.copyOfRange(declared,i,i+4)));
     }
    }
    StreamConfigurationMap m = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
    if (m == null) continue;
    for (int f : m.getInputFormats()) {
     System.out.println("INPUT " + id + " FORMAT " + f + " SIZES " + Arrays.toString(m.getInputSizes(f)) + " OUTPUT_FORMATS " + Arrays.toString(m.getValidOutputFormatsForInput(f)));
    }
    for (int f : new int[]{35,256}) {
     Size[] sizes = m.getOutputSizes(f);
     if(sizes != null) System.out.println("OUTPUT " + id + " FORMAT " + f + " SIZES " + Arrays.toString(sizes));
    }
   } catch (Exception e) { System.out.println("CAMERA_ERROR " + id + " " + e); }
  }
  System.out.println("AUDIT_DONE");
  System.exit(0);
 }
}
