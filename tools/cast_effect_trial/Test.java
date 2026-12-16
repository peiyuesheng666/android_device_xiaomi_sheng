package org.lineageos.sheng.dolby;
import java.util.List;
import android.media.AudioDeviceAttributes;
import static android.media.AudioDeviceInfo.*;
public class Test {
  public static void main(String[] args) {
    var cast=new AudioDeviceAttributes(TYPE_REMOTE_SUBMIX, "0");
    assert CastMediaRoute.select(List.of(cast))==cast;
    assert CastMediaRoute.select(List.of())==null;
    assert CastMediaRoute.select(List.of(cast,cast))==null;
    assert CastMediaRoute.select(List.of(new AudioDeviceAttributes(TYPE_REMOTE_SUBMIX,"other")))==null;
    for(int type:new int[]{TYPE_HDMI,TYPE_BUILTIN_SPEAKER,TYPE_BLUETOOTH_A2DP,TYPE_USB_HEADSET,TYPE_WIRED_HEADPHONES,TYPE_WIRED_HEADSET}) {
      var local=new AudioDeviceAttributes(type,"test");
      assert CastMediaRoute.select(List.of(local,cast))==local;
      assert CastMediaRoute.select(List.of(cast,local))==local;
      assert CastMediaRoute.select(List.of(local))==local;
      assert CastMediaRoute.select(List.of(local,local))==null;
      assert BoseHeadphones.port(type)>=0;
      if(CastMediaRoute.wired(type))assert HvsHeadphones.UUID_HP.equals(HvsHeadphones.target(type,true,true,true));
    }
    for(int type:new int[]{TYPE_HDMI,TYPE_REMOTE_SUBMIX}) {
      assert BoseHeadphones.port(type)==0;
      assert HvsHeadphones.target(type,false,true,true).equals(RoutedEffect.HISTEN_SPEAKER);
      assert ViperCure.target(type,true,true,null).equals(RoutedEffect.VIPER_SPEAKER);
      assert OReality.forOutput(type).equals(OReality.SPEAKER);
    }
    System.out.println("PASS local, remote, mirrored, DP, USB, wired, A2DP and ambiguous routes");
  }
}
