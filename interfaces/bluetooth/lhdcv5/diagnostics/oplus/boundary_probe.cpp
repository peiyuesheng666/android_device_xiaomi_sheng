// SPDX-License-Identifier: Apache-2.0
#include "../../offload.h"
#include <aidl/vendor/oplus/hardware/a2dp_offload/Lhdcv5Capabilities.h>
#include <aidl/vendor/oplus/hardware/a2dp_offload/Lhdcv5Configuration.h>
#include <aidl/android/hardware/bluetooth/audio/SessionType.h>
#include <dlfcn.h>
#include <cstdio>
#include <unistd.h>
namespace a=aidl::android::hardware::bluetooth::audio;
namespace o=aidl::vendor::oplus::hardware::a2dp_offload;
namespace q=aidl::vendor::qti::hardware::bluetooth::audio;
namespace aidl::android::hardware::bluetooth::audio {class BluetoothAudioCodecs{public:static bool IsOffloadCodecConfigurationValid(const SessionType&,const CodecConfiguration&);};}
extern "C" void _start(){
 void* h=dlopen("/data/local/tmp/sheng-oplus-qti-boundary.so",RTLD_NOW|RTLD_LOCAL);
 if(!h){dprintf(1,"dlopen %s\n",dlerror());_exit(1);}
 auto readcaps=reinterpret_cast<binder_status_t(*)(o::Lhdcv5Capabilities*,const AParcel*)>(dlsym(h,"_ZN4aidl6vendor5oplus8hardware12a2dp_offload18Lhdcv5Capabilities14readFromParcelEPK7AParcel"));
 auto writecfg=reinterpret_cast<binder_status_t(*)(const o::Lhdcv5Configuration*,AParcel*)>(dlsym(h,"_ZNK4aidl6vendor5oplus8hardware12a2dp_offload19Lhdcv5Configuration13writeToParcelEP7AParcel"));
 if(!readcaps||!writecfg)_exit(2);
 uint8_t bytes[1024]; auto n=read(0,bytes,sizeof bytes); ndk::ScopedAParcel p(AParcel_create()); a::CodecCapabilities outer;
 if(n<=0||AParcel_unmarshal(p.get(),bytes,n)||AParcel_setDataPosition(p.get(),0)||outer.readFromParcel(p.get()))_exit(3);
 auto caps=sheng::lhdc::capabilities(outer);if(!caps)_exit(4);
 q::classicVendorCapabilities raw;raw.vendorCodecType=q::VendorCodecType::LHDC;raw.capabilities.set<q::classicVendorCapabilities::CodecSpecific::lhdcCapabilities>(*caps);
 ndk::ScopedAParcel wire(AParcel_create());o::Lhdcv5Capabilities oc;
 if(raw.writeToParcel(wire.get())||AParcel_setDataPosition(wire.get(),0)||readcaps(&oc,wire.get()))_exit(5);
 if(oc.sampleRateHz!=std::vector<int32_t>({48000,96000,192000})||oc.channelMode!=std::vector<uint8_t>({2}))_exit(6);
 for(int rate:{48000,96000,192000}){
 o::Lhdcv5Configuration c;c.sampleRateHz=rate;c.channelMode=2;c.bitsPerSample=24;c.codecVersion=1;c.qualityIndex=10;c.maxQualityIndex=9;c.minQualityIndex=1;c.frameDuration=1;c.dataInterval=2;c.metaData.resize(8);
 ndk::ScopedAParcel cfg(AParcel_create());q::classicVendorConfiguration qc;
 if(writecfg(&c,cfg.get())||AParcel_setDataPosition(cfg.get(),0)||qc.readFromParcel(cfg.get()))_exit(7);
 a::CodecConfiguration out;a::CodecConfiguration::VendorConfiguration v;v.vendorId=0x53a;v.codecId=0x4c35;
 if(v.codecConfig.setParcelable(qc))_exit(8);out.codecType=a::CodecType::VENDOR;out.config.set<a::CodecConfiguration::CodecSpecific::vendorConfig>(v);
 if(!a::BluetoothAudioCodecs::IsOffloadCodecConfigurationValid(a::SessionType::A2DP_HARDWARE_OFFLOAD_ENCODING_DATAPATH,out))_exit(9);
 dprintf(1,"PASS boundary to real QTI validator: %d/24, ColorOS vendorId=0x53a codecId=0x4c35\n",rate);
 c.codecSpecific_1=2;ndk::ScopedAParcel invalid(AParcel_create());if(writecfg(&c,invalid.get())==STATUS_OK)_exit(10);
 }
 _exit(0);
}
