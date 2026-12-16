package android.media;
public record AudioDeviceAttributes(int getType,String getAddress) {
  public int getRole(){return 2;}
  public int getInternalType(){return 0x8000;}
}
