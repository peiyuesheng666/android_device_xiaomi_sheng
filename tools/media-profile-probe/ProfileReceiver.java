package org.sheng.mediaprofileprobe;
import android.content.*;
import android.media.*;
import java.io.*;
public final class ProfileReceiver extends BroadcastReceiver {
  public void onReceive(Context context, Intent intent) {
    StringBuilder out=new StringBuilder("uid="+android.os.Process.myUid()+" pid="+android.os.Process.myPid()+"\n");
    try {
      for(int q:new int[]{4,5,6,8}) {
        out.append("HAS_PROFILE ").append(q).append(" ").append(CamcorderProfile.hasProfile(0,q)).append("\n");
        EncoderProfiles p=CamcorderProfile.getAll("0",q);
        if(p!=null)for(EncoderProfiles.VideoProfile v:p.getVideoProfiles())
          out.append("PROFILE ").append(q).append(" ").append(v.getWidth()).append("x").append(v.getHeight()).append(" fps=").append(v.getFrameRate()).append(" mime=").append(v.getMediaType()).append(" depth=").append(v.getBitDepth()).append("\n");
      }
      for(int width:new int[]{1920,3840}) {
        MediaFormat f=MediaFormat.createVideoFormat("video/avc",width,width==3840?2160:1080);
        f.setInteger(MediaFormat.KEY_FRAME_RATE,60);
        f.setInteger(MediaFormat.KEY_BIT_RATE,width==3840?60000000:24000000);
        f.setInteger(MediaFormat.KEY_COLOR_FORMAT,MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
        out.append("SELECTED ").append(width).append(" ").append(new MediaCodecList(MediaCodecList.REGULAR_CODECS).findEncoderForFormat(f)).append("\n");
      }
    } catch(Throwable t) {out.append("ERROR ").append(t).append("\n");}
    try(FileOutputStream f=new FileOutputStream(new File(context.getExternalFilesDir(null),"profiles.txt"))) {
      f.write(out.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
    } catch(Exception e) {android.util.Log.e("ShengMediaProfileProbe","write",e);}
    android.util.Log.i("ShengMediaProfileProbe",out.toString());
    setResultData(out.toString());
  }
}