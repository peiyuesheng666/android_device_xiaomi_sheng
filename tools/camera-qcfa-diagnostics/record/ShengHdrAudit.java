package local.sheng.hdraudit;

import android.hardware.camera2.*;
import android.hardware.camera2.params.*;
import android.media.*;
import android.util.Log;
import android.util.Range;
import android.view.Surface;
import java.util.List;
import java.util.concurrent.*;

public class ShengHdrAudit extends android.app.Activity {
    @Override public void onCreate(android.os.Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(128);
        new Thread(() -> {
            try { record(getIntent().getBooleanExtra("hdr", false)); }
            catch (Exception e) { Log.e("ShengRecord", "record", e); }
            finally { runOnUiThread(this::finish); }
        }).start();
    }

    void record(boolean hdr) throws Exception {
        MediaFormat f = MediaFormat.createVideoFormat("video/hevc", 1920, 1080);
        f.setInteger("color-format", MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
        f.setInteger("frame-rate", 60);
        f.setInteger("bitrate", 24000000);
        f.setInteger("i-frame-interval", 1);
        if (hdr) {
            f.setInteger("profile", MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10);
            f.setInteger("color-standard", MediaFormat.COLOR_STANDARD_BT2020);
            f.setInteger("color-transfer", MediaFormat.COLOR_TRANSFER_HLG);
            f.setInteger("color-range", getIntent().getBooleanExtra("full", false)
                    ? MediaFormat.COLOR_RANGE_FULL : MediaFormat.COLOR_RANGE_LIMITED);
        }
        boolean dedicated = hdr && getIntent().getBooleanExtra("dedicated", true);
        MediaCodec codec = MediaCodec.createByCodecName("c2.qti.hevc.encoder" + (dedicated ? ".hdr" : ""));
        Log.i("ShengRecord", "encoder=" + codec.getName() + " request=" + f);
        MediaMuxer mux = new MediaMuxer(getExternalFilesDir(null)+ (hdr?"/hdr.mp4":"/slow.mp4"), 0);
        Surface input = null;
        ImageReader preview = null;
        try {
            codec.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            if (getIntent().getBooleanExtra("persistent", false)) {
                input = MediaCodec.createPersistentInputSurface();
                codec.setInputSurface(input);
            } else {
                input = codec.createInputSurface();
            }
            codec.start();
            CompletableFuture<CameraDevice> open = new CompletableFuture<>();
            getSystemService(CameraManager.class).openCamera("0", getMainExecutor(), new CameraDevice.StateCallback() {
                public void onOpened(CameraDevice d) { open.complete(d); }
                public void onDisconnected(CameraDevice d) { d.close(); }
                public void onError(CameraDevice d, int code) { d.close(); open.completeExceptionally(new Exception("open "+code)); }
            });
            try (CameraDevice dev = open.get(5, TimeUnit.SECONDS)) {
                OutputConfiguration out = new OutputConfiguration(input);
                if (hdr) out.setDynamicRangeProfile(DynamicRangeProfiles.HLG10);
                CompletableFuture<CameraCaptureSession> session = new CompletableFuture<>();
                List<OutputConfiguration> outputs = new java.util.ArrayList<>();
                if (getIntent().getBooleanExtra("preview", false)) {
                    preview = ImageReader.newInstance(getIntent().getBooleanExtra("fourThree", false) ? 1440 : 1920, 1080, android.graphics.ImageFormat.PRIVATE,
                            4, android.hardware.HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE);
                    preview.setOnImageAvailableListener(reader -> {
                        try (Image image = reader.acquireLatestImage()) {
                            if (image != null) Log.d("ShengPreview", "dataspace=" + image.getDataSpace());
                        }
                    }, new android.os.Handler(getMainLooper()));
                    OutputConfiguration display = new OutputConfiguration(preview.getSurface());
                    if (hdr) display.setDynamicRangeProfile(DynamicRangeProfiles.HLG10);
                    outputs.add(display);
                }
                outputs.add(out);
                CaptureRequest.Builder req = dev.createCaptureRequest(CameraDevice.TEMPLATE_RECORD);
                int eis = getIntent().getIntExtra("eis", 0);
                req.set(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, eis);
                Log.i("ShengRecord", "eis=" + eis);
                SessionConfiguration config = new SessionConfiguration(0, outputs, getMainExecutor(), new CameraCaptureSession.StateCallback() {
                    public void onConfigured(CameraCaptureSession s) { session.complete(s); }
                    public void onConfigureFailed(CameraCaptureSession s) { session.completeExceptionally(new Exception("configure")); }
                });
                config.setSessionParameters(req.build());
                dev.createCaptureSession(config);
                try (CameraCaptureSession s = session.get(5, TimeUnit.SECONDS)) {
                    req.addTarget(input);
                    if (preview != null) req.addTarget(preview.getSurface());
                    req.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, new Range<>(60,60));
                    s.setSingleRepeatingRequest(req.build(), getMainExecutor(), new CameraCaptureSession.CaptureCallback() {
                        @Override public void onCaptureCompleted(CameraCaptureSession session,
                                CaptureRequest request, TotalCaptureResult result) {
                            Log.i("ShengTiming", "frame=" + result.getFrameNumber()
                                    + " sensorNs=" + result.get(CaptureResult.SENSOR_TIMESTAMP)
                                    + " exposureNs=" + result.get(CaptureResult.SENSOR_EXPOSURE_TIME)
                                    + " iso=" + result.get(CaptureResult.SENSOR_SENSITIVITY));
                        }
                    });
                    int track = -1, frames = 0;
                    long start = System.nanoTime(), first = -1, last = -1;
                    MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
                    while (System.nanoTime()-start < 6000000000L && frames < 180) {
                        int idx = codec.dequeueOutputBuffer(info, 100000);
                        if (idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                            Log.i("ShengRecord", "format "+codec.getOutputFormat());
                            track = mux.addTrack(codec.getOutputFormat());
                            mux.start();
                        } else if (idx >= 0) {
                            if (info.size > 0 && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                                if (first < 0) first = info.presentationTimeUs;
                                last = info.presentationTimeUs;
                                Log.i("ShengTiming", "sample=" + frames + " ptsUs=" + last);
                                info.presentationTimeUs = (last-first)*(hdr?1:2);
                                mux.writeSampleData(track, codec.getOutputBuffer(idx), info);
                                frames++;
                            }
                            codec.releaseOutputBuffer(idx, false);
                        }
                    }
                    s.stopRepeating();
                    if (track >= 0) mux.stop();
                    Log.i("ShengRecord", "frames="+frames+" captureUs="+(last-first));
                }
            }
        } finally {
            if (preview != null) preview.close();
            codec.release();
            if (input != null) input.release();
            mux.release();
        }
    }
}
