// SPDX-License-Identifier: Apache-2.0
// Temporary sheng ColorOS boundary candidate. Not installed by product builds.
#include <aidl/vendor/oplus/hardware/a2dp_offload/Lhdcv5Capabilities.h>
#include <aidl/vendor/oplus/hardware/a2dp_offload/Lhdcv5Configuration.h>
#include <aidl/vendor/qti/hardware/bluetooth/audio/classicVendorCapabilities.h>
#include <aidl/vendor/qti/hardware/bluetooth/audio/classicVendorConfiguration.h>
#include <algorithm>
extern "C" int __android_log_print(int,const char*,const char*,...);
namespace q=aidl::vendor::qti::hardware::bluetooth::audio;
namespace o=aidl::vendor::oplus::hardware::a2dp_offload;
using QC=q::classicVendorCapabilities;
using QF=q::classicVendorConfiguration;
template<class T,class V> bool has(const T& a,V v){return std::find(a.begin(),a.end(),v)!=a.end();}
const char* o::Lhdcv5Capabilities::descriptor="vendor.qti.hardware.bluetooth.audio.classicVendorCapabilities";
const char* o::Lhdcv5Configuration::descriptor="vendor.qti.hardware.bluetooth.audio.classicVendorConfiguration";
binder_status_t o::Lhdcv5Capabilities::readFromParcel(const AParcel* p){
 __android_log_print(4,"ShengLhdcBridge","caps entry pos=%d size=%d",AParcel_getDataPosition(p),AParcel_getDataSize(p));
 QC in;
 auto rc=in.readFromParcel(p);
 __android_log_print(4,"ShengLhdcBridge","caps parsed rc=%d type=%d tag=%d",rc,(int)in.vendorCodecType,(int)in.capabilities.getTag());
 if(rc || in.vendorCodecType!=q::VendorCodecType::LHDC || in.capabilities.getTag()!=QC::CodecSpecific::lhdcCapabilities) return STATUS_BAD_VALUE;
 const auto& opt=in.capabilities.get<QC::CodecSpecific::lhdcCapabilities>();
 if(!opt) return STATUS_BAD_VALUE;
 const auto& c=*opt;
 if(!has(c.version,q::LhdcVersion::LHDC_V5)||!has(c.channelMode,q::LhdcChannelMode::STEREO)||!has(c.qualityIndex,static_cast<q::LhdcQualityIndex>(8))||!has(c.mode,q::LhdcMode::HQ)) return STATUS_BAD_VALUE;
 for(int rate:{48000,96000,192000}) if(has(c.sampleRateHz,rate)) sampleRateHz.push_back(rate);
 for(int8_t bits:{16,24}) if(has(c.bitsPerSample,bits)) bitsPerSample.push_back(bits);
 channelMode={2}; codecVersion={1}; qualityIndex={10};
 // Peer raw bitrate category zero is 1000/64 Kbps. Oplus encoder indices are 8/0.
 if(!has(c.maxTargetBitrate,static_cast<q::LhdcMaxTargetBitrate>(0)) || !has(c.minTargetBitrate,static_cast<q::LhdcMinTargetBitrate>(0))) return STATUS_BAD_VALUE;
 maxQualityIndex={9}; minQualityIndex={1}; frameDuration={1}; dataInterval={1,2};
 codecSpecific_1={0}; codecSpecific_2={0}; metaData.clear();
 __android_log_print(4,"ShengLhdcBridge","QTI capabilities translated: rates=%zu bits=%zu V5 stereo ABR",sampleRateHz.size(),bitsPerSample.size());
 return STATUS_OK;
}
binder_status_t o::Lhdcv5Configuration::writeToParcel(AParcel* p) const{
 __android_log_print(4,"ShengLhdcBridge","Oplus selection rate=%d bits=%d channel=%d version=%d quality=%d max=%d min=%d frame=%d interval=%d specific=%d/%d metadata=%zu",sampleRateHz,bitsPerSample,channelMode,codecVersion,qualityIndex,maxQualityIndex,minQualityIndex,frameDuration,dataInterval,codecSpecific_1,codecSpecific_2,metaData.size());
 if((sampleRateHz!=48000&&sampleRateHz!=96000&&sampleRateHz!=192000)||(bitsPerSample!=16&&bitsPerSample!=24)||channelMode!=2||codecVersion!=1||qualityIndex!=10||maxQualityIndex!=9||minQualityIndex!=1||frameDuration!=1||(dataInterval!=1&&dataInterval!=2)||codecSpecific_1||codecSpecific_2||std::any_of(metaData.begin(),metaData.end(),[](auto b){return b!=0;})) return STATUS_BAD_VALUE;
 QF::LhdcConfiguration c;
 c.sampleRateHz=sampleRateHz; c.bitsPerSample=bitsPerSample; c.channelMode=q::LhdcChannelMode::STEREO;
 c.version=q::LhdcVersion::LHDC_V5; c.qualityIndex=static_cast<q::LhdcQualityIndex>(8); c.mode=q::LhdcMode::HQ;
 c.maxTargetBitrate=static_cast<q::LhdcMaxTargetBitrate>(0); c.minTargetBitrate=static_cast<q::LhdcMinTargetBitrate>(0);
 QF out; out.vendorCodecType=q::VendorCodecType::LHDC; out.config.set<QF::CodecSpecific::lhdcConfig>(c);
 return out.writeToParcel(p);
}
// These directions are not used by the Bluetooth source. Explicitly reject them.
binder_status_t o::Lhdcv5Capabilities::writeToParcel(AParcel*) const{return STATUS_INVALID_OPERATION;}
binder_status_t o::Lhdcv5Configuration::readFromParcel(const AParcel* p){
 QF in; auto rc=in.readFromParcel(p);
 if(rc || in.vendorCodecType!=q::VendorCodecType::LHDC || in.config.getTag()!=QF::CodecSpecific::lhdcConfig) return STATUS_BAD_VALUE;
 const auto& opt=in.config.get<QF::CodecSpecific::lhdcConfig>();
 if(!opt) return STATUS_BAD_VALUE;
 const auto& c=*opt;
 if(c.version!=q::LhdcVersion::LHDC_V5 || c.channelMode!=q::LhdcChannelMode::STEREO || (int)c.qualityIndex!=8 || c.mode!=q::LhdcMode::HQ || (int)c.maxTargetBitrate || (int)c.minTargetBitrate) return STATUS_BAD_VALUE;
 sampleRateHz=c.sampleRateHz; bitsPerSample=c.bitsPerSample; channelMode=2; codecVersion=1;
 qualityIndex=10; maxQualityIndex=9; minQualityIndex=1; frameDuration=1; dataInterval=1; codecSpecific_1=0; codecSpecific_2=0; metaData.clear();
 __android_log_print(4,"ShengLhdcBridge","QTI configuration translated rate=%d bits=%d",sampleRateHz,bitsPerSample);
 return STATUS_OK;
}
