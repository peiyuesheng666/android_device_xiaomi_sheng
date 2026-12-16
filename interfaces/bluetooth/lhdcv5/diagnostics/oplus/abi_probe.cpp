// SPDX-License-Identifier: Apache-2.0
#include <aidl/vendor/oplus/hardware/a2dp_offload/Lhdcv5Capabilities.h>
#include <aidl/vendor/oplus/hardware/a2dp_offload/Lhdcv5Configuration.h>
#include <android/binder_parcel.h>
#include <dlfcn.h>
#include <cstdio>
#include <unistd.h>
namespace o = aidl::vendor::oplus::hardware::a2dp_offload;
template<class T> bool cross(void* h, const char* writer, const char* reader, const T& in) {
 auto w=reinterpret_cast<binder_status_t(*)(const T*, AParcel*)>(dlsym(h,writer));
 auto r=reinterpret_cast<binder_status_t(*)(T*,const AParcel*)>(dlsym(h,reader));
 if(!w||!r) return false;
 ndk::ScopedAParcel p(AParcel_create());
 T out;
 if(w(&in,p.get())||AParcel_setDataPosition(p.get(),0)||out.readFromParcel(p.get())||!(out==in)) return false;
 ndk::ScopedAParcel q(AParcel_create());
 T back;
 return !in.writeToParcel(q.get())&&!AParcel_setDataPosition(q.get(),0)&&!r(&back,q.get())&&back==in;
}
extern "C" void _start(){
 void* h=dlopen("/data/local/tmp/sheng-oplus-abi-original.so",RTLD_NOW|RTLD_LOCAL);
 if(!h){ dprintf(1,"dlopen: %s\n",dlerror()); _exit(1); }
 o::Lhdcv5Capabilities a;
 a.sampleRateHz={48000,96000,192000}; a.channelMode={1,2}; a.bitsPerSample={16,24};
 a.codecVersion={1,2,3,4}; a.qualityIndex={0,1,6,9}; a.maxQualityIndex={1,6};
 a.minQualityIndex={0,1}; a.frameDuration={0,1}; a.dataInterval={0,1};
 a.codecSpecific_1={0,1,2}; a.codecSpecific_2={1,2,4}; a.metaData={0,17,127,255};
 if(!cross(h,"_ZNK4aidl6vendor5oplus8hardware12a2dp_offload18Lhdcv5Capabilities13writeToParcelEP7AParcel",
 "_ZN4aidl6vendor5oplus8hardware12a2dp_offload18Lhdcv5Capabilities14readFromParcelEPK7AParcel",a)) _exit(2);
 o::Lhdcv5Configuration c;
 c.sampleRateHz=192000; c.channelMode=2; c.bitsPerSample=24; c.codecVersion=1;
 c.qualityIndex=9; c.maxQualityIndex=6; c.minQualityIndex=1; c.frameDuration=1;
 c.dataInterval=1; c.codecSpecific_1=2; c.codecSpecific_2=4; c.metaData={0,17,127,255};
 if(!cross(h,"_ZNK4aidl6vendor5oplus8hardware12a2dp_offload19Lhdcv5Configuration13writeToParcelEP7AParcel",
 "_ZN4aidl6vendor5oplus8hardware12a2dp_offload19Lhdcv5Configuration14readFromParcelEPK7AParcel",c)) _exit(3);
 dprintf(1,"PASS: original Oplus library and diagnostic schema cross-read/write capabilities and 192000/24 configuration\n"); _exit(0);
}
