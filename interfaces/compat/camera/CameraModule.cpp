// SPDX-License-Identifier: Apache-2.0
#define LOG_TAG "ShengCameraOrientation"
#include <hardware/camera_common.h>
#include <hardware/camera3.h>
#include <memory>
#include <log/log.h>
#include <system/camera_metadata.h>

#include <cerrno>
#include <cstddef>
#include <cstring>
#include <dlfcn.h>
#include <map>
#include <mutex>
#include <vector>
#include <algorithm>

// CamX inserts two torch-strength callbacks before init. Its provider reads
// strength at 0x130 and physical info at 0x140; the platform camera_module_t
// puts physical info at 0x130. Preserve the complete observed 376-byte object.
struct OemCameraApi {
    hw_module_t common;
    decltype(camera_module_t::get_number_of_cameras) get_number_of_cameras;
    decltype(camera_module_t::get_camera_info) get_camera_info;
    decltype(camera_module_t::set_callbacks) set_callbacks;
    decltype(camera_module_t::get_vendor_tag_ops) get_vendor_tag_ops;
    decltype(camera_module_t::open_legacy) open_legacy;
    decltype(camera_module_t::set_torch_mode) set_torch_mode;
    int (*turn_on_torch_with_strength_level)(const char*, int32_t);
    int (*get_torch_strength_level)(const char*, int32_t*);
    decltype(camera_module_t::init) init;
    decltype(camera_module_t::get_physical_camera_info) get_physical_camera_info;
    decltype(camera_module_t::is_stream_combination_supported) is_stream_combination_supported;
    decltype(camera_module_t::notify_device_state_change) notify_device_state_change;
    void* reserved[4];
};
static_assert(sizeof(camera_module_t) == 344 && sizeof(OemCameraApi) == 376);
static_assert(offsetof(OemCameraApi, set_torch_mode) == 0x120);
static_assert(offsetof(OemCameraApi, turn_on_torch_with_strength_level) == 0x128);
static_assert(offsetof(OemCameraApi, get_torch_strength_level) == 0x130);
static_assert(offsetof(OemCameraApi, init) == 0x138);
static_assert(offsetof(OemCameraApi, get_physical_camera_info) == 0x140);
static_assert(offsetof(OemCameraApi, is_stream_combination_supported) == 0x148);
static_assert(offsetof(OemCameraApi, notify_device_state_change) == 0x150);
struct OemCameraModule {
    OemCameraApi api;
};
extern "C" {
__attribute__((visibility("default"))) OemCameraModule HAL_MODULE_INFO_SYM = {};
}

namespace {
OemCameraApi* original = nullptr;

// Expose only the OEM-declared QCFA JPEG output size; the session adapter
// below selects the original full-resolution capture path for these streams.
// Do not claim Android UHR support or alter the original camera metadata.
uint32_t vendorTag(const char* section, const char* name) {
    static vendor_tag_ops_t ops{};
    if (!original || !original->get_vendor_tag_ops) return 0;
    static std::once_flag vendorOpsOnce; std::call_once(vendorOpsOnce, [] { original->get_vendor_tag_ops(&ops); });
    if (!ops.get_tag_count || !ops.get_all_tags || !ops.get_section_name || !ops.get_tag_name) return 0;
    int count = ops.get_tag_count(&ops);
    if (count <= 0 || count > 10000) return 0;
    std::vector<uint32_t> tags(count);
    ops.get_all_tags(&ops, tags.data());
    for (uint32_t tag : tags) {
        const char* sec = ops.get_section_name(&ops, tag);
        const char* key = ops.get_tag_name(&ops, tag);
        if (sec && key && !std::strcmp(sec, section) && !std::strcmp(key, name)) return tag;
    }
    return 0;
}
int bridgeQcfaJpeg(camera_metadata_t* copy, const camera_metadata_t* input) {
    camera_metadata_ro_entry_t facing{}, enabled{}, dimension{}, configs{};
    uint32_t isQcfa = vendorTag("org.codeaurora.qcamera3.quadra_cfa", "is_qcfa_sensor");
    uint32_t dims = vendorTag("org.codeaurora.qcamera3.quadra_cfa", "qcfa_dimension");
    uint32_t streams = vendorTag("org.codeaurora.qcamera3.quadra_cfa", "availableStreamConfigurations");
    camera_metadata_ro_entry_t privateConfigs{};
    if (!isQcfa || !dims || !streams ||
        find_camera_metadata_ro_entry(input, ANDROID_LENS_FACING, &facing) ||
        facing.type != TYPE_BYTE || facing.count != 1 || facing.data.u8[0] != ANDROID_LENS_FACING_BACK ||
        find_camera_metadata_ro_entry(input, isQcfa, &enabled) || enabled.type != TYPE_BYTE ||
        enabled.count != 1 || !enabled.data.u8[0] ||
        find_camera_metadata_ro_entry(input, dims, &dimension) || dimension.type != TYPE_INT32 || dimension.count != 2 ||
        find_camera_metadata_ro_entry(input, streams, &privateConfigs) || privateConfigs.type != TYPE_INT32 || privateConfigs.count % 4 ||
        find_camera_metadata_ro_entry(input, ANDROID_SCALER_AVAILABLE_STREAM_CONFIGURATIONS, &configs) || configs.type != TYPE_INT32 || configs.count % 4) return 0;
    int32_t w = dimension.data.i32[0], h = dimension.data.i32[1];
    if (w != 8160 || h != 6120) return 0;
    bool declared = false;
    for (size_t i=0; i<privateConfigs.count; i+=4)
        if (privateConfigs.data.i32[i]==33 && privateConfigs.data.i32[i+1]==w && privateConfigs.data.i32[i+2]==h && privateConfigs.data.i32[i+3]==0) declared=true;
    if (!declared) return 0;
    for (size_t i=0; i<configs.count; i+=4)
        if (configs.data.i32[i]==33 && configs.data.i32[i+1]==w && configs.data.i32[i+2]==h && configs.data.i32[i+3]==0) return 0;
    // Keep the OEM bytes-per-pixel buffer budget when exposing its full-size stream.
    // Otherwise CameraService retains the binned JPEG allocation for a 4x area.
    camera_metadata_ro_entry_t jpegMax{};
    int64_t oldArea = 0;
    for (size_t i=0; i<configs.count; i+=4)
        if (configs.data.i32[i]==33 && configs.data.i32[i+3]==0)
            oldArea = std::max(oldArea, int64_t(configs.data.i32[i+1])*configs.data.i32[i+2]);
    if (oldArea <= 0 || find_camera_metadata_ro_entry(input, ANDROID_JPEG_MAX_SIZE, &jpegMax) ||
        jpegMax.type != TYPE_INT32 || jpegMax.count != 1 || jpegMax.data.i32[0] <= 0) return -EINVAL;
    int64_t fullBudget = (int64_t(jpegMax.data.i32[0])*w*h+oldArea-1)/oldArea;
    if (fullBudget > INT32_MAX) return -EINVAL;
    int32_t newBudget = static_cast<int32_t>(fullBudget);
    camera_metadata_entry_t bufferEntry{};
    if (find_camera_metadata_entry(copy, ANDROID_JPEG_MAX_SIZE, &bufferEntry) ||
        update_camera_metadata_entry(copy,bufferEntry.index,&newBudget,1,nullptr)) return -EINVAL;
    ALOGI("QCFA JPEG buffer budget %d -> %d",jpegMax.data.i32[0],newBudget);
    std::vector<int32_t> values(configs.data.i32, configs.data.i32+configs.count);
    values.insert(values.end(), {33,w,h,0});
    camera_metadata_entry_t entry{};
    if (find_camera_metadata_entry(copy, ANDROID_SCALER_AVAILABLE_STREAM_CONFIGURATIONS, &entry)) return -EINVAL;
    int result=update_camera_metadata_entry(copy,entry.index,values.data(),values.size(),nullptr);
    if (!result) ALOGI("QCFA JPEG output bridge %dx%d",w,h);
    return result;
}

// Surface only the normal-session PRIVATE modes verified through QTI encoding.
// The OEM custom-HFR table must independently declare each tuple.
int bridgeHfr(camera_metadata_t* copy, const camera_metadata_t* input) {
    camera_metadata_ro_entry_t table{}, facing{}, fps{}, durations{};
    uint32_t tag = vendorTag("org.quic.camera2.customhfrfps.info", "CustomHFRFpsTable");
    if (!tag || find_camera_metadata_ro_entry(input, ANDROID_LENS_FACING, &facing) ||
        facing.count != 1 || facing.data.u8[0] != ANDROID_LENS_FACING_BACK ||
        find_camera_metadata_ro_entry(input, tag, &table) || table.type != TYPE_INT32 || table.count % 4 ||
        find_camera_metadata_ro_entry(input, ANDROID_CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES, &fps) ||
        fps.type != TYPE_INT32 || fps.count % 2 ||
        find_camera_metadata_ro_entry(input, ANDROID_SCALER_AVAILABLE_MIN_FRAME_DURATIONS, &durations) ||
        durations.type != TYPE_INT64 || durations.count % 4) return 0;
    auto declared = [&](int64_t w, int64_t h) {
        if (!((w == 1920 && h == 1080) || (w == 3840 && h == 2160))) return false;
        for (size_t i=0; i<table.count; i+=4)
            if (table.data.i32[i] == w && table.data.i32[i+1] == h && table.data.i32[i+2] == 60) return true;
        return false;
    };
    std::vector<int64_t> values(durations.data.i64, durations.data.i64 + durations.count);
    bool changed = false;
    for (size_t i=0; i<values.size(); i+=4)
        if (values[i] == 34 && declared(values[i+1], values[i+2]) && values[i+3] > 16666667) {
            values[i+3] = 16666667;
            changed = true;
        }
    if (!changed) return 0;
    camera_metadata_entry_t entry{};
    if (find_camera_metadata_entry(copy, ANDROID_SCALER_AVAILABLE_MIN_FRAME_DURATIONS, &entry) ||
        update_camera_metadata_entry(copy, entry.index, values.data(), values.size(), nullptr)) return -EINVAL;
    std::vector<int32_t> ranges(fps.data.i32, fps.data.i32 + fps.count);
    bool has60 = false;
    for (size_t i=0; i<ranges.size(); i+=2) has60 |= ranges[i] == 60 && ranges[i+1] == 60;
    if (!has60) ranges.insert(ranges.end(), {60,60});
    if (find_camera_metadata_entry(copy, ANDROID_CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES, &entry) ||
        update_camera_metadata_entry(copy, entry.index, ranges.data(), ranges.size(), nullptr)) return -EINVAL;
    ALOGI("Exposed OEM-declared and measured 60fps PRIVATE recording modes");
    return 0;
}

struct MetadataCache {
    std::mutex mutex;
    std::map<const camera_metadata_t*, camera_metadata_t*> copies;
};

int correctedMetadata(const camera_metadata_t* input, const camera_metadata_t** output, bool primary = false) {
    *output = input;
    if (!input) return 0;
    camera_metadata_ro_entry_t facing{}, orientation{};
    if (find_camera_metadata_ro_entry(input, ANDROID_LENS_FACING, &facing) ||
        find_camera_metadata_ro_entry(input, ANDROID_SENSOR_ORIENTATION, &orientation) ||
        facing.type != TYPE_BYTE || facing.count != 1 ||
        orientation.type != TYPE_INT32 || orientation.count != 1) return 0;
    // Camera module characteristics must remain valid for the provider lifetime.
    // Keep the OEM buffer read-only and retain one stable clone per OEM buffer.
    static MetadataCache* cache = new MetadataCache;
    std::lock_guard<std::mutex> lock(cache->mutex);
    auto found = cache->copies.find(input);
    if (found != cache->copies.end()) {
        *output = found->second;
        return 0;
    }
    camera_metadata_t* copy = allocate_camera_metadata(get_camera_metadata_entry_count(input)+8, get_camera_metadata_data_count(input)+8192);
    if (copy && append_camera_metadata(copy,input)) { free_camera_metadata(copy); return -EINVAL; }
    if (!copy) return -ENOMEM;
    // Preserve both OEM sensor orientations when adding capture modes.
    int result = bridgeQcfaJpeg(copy,input);
    if (!result) result = bridgeHfr(copy,input);
    camera_metadata_entry_t caps{}, profiles{};
    if (!result && primary && facing.data.u8[0] == ANDROID_LENS_FACING_BACK &&
        !find_camera_metadata_entry(copy, ANDROID_REQUEST_AVAILABLE_DYNAMIC_RANGE_PROFILES_MAP, &profiles) &&
        profiles.count == 3 && profiles.data.i64[0] == ANDROID_REQUEST_AVAILABLE_DYNAMIC_RANGE_PROFILES_MAP_HLG10 &&
        !find_camera_metadata_entry(copy, ANDROID_REQUEST_AVAILABLE_CAPABILITIES, &caps)) {
        std::vector<uint8_t> values(caps.data.u8, caps.data.u8 + caps.count);
        constexpr uint8_t ten = ANDROID_REQUEST_AVAILABLE_CAPABILITIES_DYNAMIC_RANGE_TEN_BIT;
        if (std::find(values.begin(), values.end(), ten) == values.end()) {
            values.push_back(ten);
            result = update_camera_metadata_entry(copy, caps.index, values.data(), values.size(), nullptr);
        }
    }
    if (result) { free_camera_metadata(copy); return -EINVAL; }
    cache->copies.emplace(input, copy);
    *output = copy;
    return 0;
}

int getCameraInfo(int id, camera_info* info) {
    int result = original->get_camera_info(id, info);
    if (result || !info) return result;
    result = correctedMetadata(info->static_camera_characteristics,
                               &info->static_camera_characteristics, id == 0);
    if (result) return result;
    camera_metadata_ro_entry_t entry{};
    if (info->static_camera_characteristics &&
        !find_camera_metadata_ro_entry(info->static_camera_characteristics,
                                       ANDROID_SENSOR_ORIENTATION, &entry) &&
        entry.type == TYPE_INT32 && entry.count == 1) info->orientation = entry.data.i32[0];
    return 0;
}

int getPhysicalInfo(int id, camera_metadata_t** metadata) {
    int result = original->get_physical_camera_info(id, metadata);
    if (result || !metadata) return result;
    const camera_metadata_t* corrected = nullptr;
    result = correctedMetadata(*metadata, &corrected);
    if (!result) *metadata = const_cast<camera_metadata_t*>(corrected);
    return result;
}


// Translate the stock full-resolution still path only; normal streams retain
// their OEM operation mode. Constants follow the stock MiuiCamera app.
struct CameraSessionAdapter {
    camera3_device_ops_t* originalOps;
    camera3_device_ops_t ops;
    int (*close)(hw_device_t*);
    bool qcfa = false;
};
std::mutex sessionMutex;
std::map<const camera3_device_t*, std::shared_ptr<CameraSessionAdapter>> sessions;
std::shared_ptr<CameraSessionAdapter> sessionFor(const camera3_device_t* device) {
    std::lock_guard<std::mutex> lock(sessionMutex);
    auto it = sessions.find(device);
    return it == sessions.end() ? nullptr : it->second;
}
bool fullQcfaStream(const camera3_stream_t* stream) {
    return stream && stream->stream_type == CAMERA3_STREAM_OUTPUT &&
           stream->format == 33 && stream->width == 8160 && stream->height == 6120;
}
int configureCamera(const camera3_device_t* device, camera3_stream_configuration_t* config) {
    auto state = sessionFor(device);
    if (!state || !config) return -EINVAL;
    bool qcfa = false;
    for (uint32_t i = 0; i < config->num_streams; ++i)
        qcfa |= fullQcfaStream(config->streams[i]);
    uint32_t savedMode = config->operation_mode;
    const camera_metadata_t* savedParameters = config->session_parameters;
    camera_metadata_t* parameters = nullptr;
    if (qcfa && config->operation_mode == CAMERA3_STREAM_CONFIGURATION_NORMAL_MODE) {

        const camera_metadata_t* defaults = config->session_parameters;
        if (!defaults) defaults = state->originalOps->construct_default_request_settings(device, CAMERA3_TEMPLATE_PREVIEW);
        if (defaults) parameters = clone_camera_metadata(defaults);
        if (!parameters) return -ENOMEM;
        config->operation_mode = 0x80f3;
        config->session_parameters = parameters;
    }
    uint32_t actualMode = config->operation_mode;
    // CamX only negotiates P010 buffers for JPEG/R if it selects the dataspace.
    for (uint32_t i = 0; i < config->num_streams; ++i) {
        auto* s = config->streams[i];
        if (s->stream_type == CAMERA3_STREAM_OUTPUT && s->format == HAL_PIXEL_FORMAT_YCBCR_P010 &&
            s->data_space == HAL_DATASPACE_BT2020_ITU_HLG) s->data_space = HAL_DATASPACE_UNKNOWN;
    }
    int result = state->originalOps->configure_streams(device, config);
    config->operation_mode = savedMode;
    config->session_parameters = savedParameters;
    if (parameters) free_camera_metadata(parameters);
    if (!result) state->qcfa = qcfa && actualMode == 0x80f3;
    ALOGI("QCFA session configured full=%d operation=0x%x result=%d", state->qcfa, actualMode, result);
    return result;
}
int captureCamera(const camera3_device_t* device, camera3_capture_request_t* request) {
    auto state = sessionFor(device);
    if (!state || !request) return -EINVAL;
    if (!state->qcfa || !request->settings)
        return state->originalOps->process_capture_request(device, request);
    uint32_t tag = vendorTag("xiaomi.remosaic", "enabled");
    if (!tag) return -EINVAL;
    uint8_t enabled = 0;
    for (uint32_t i = 0; i < request->num_output_buffers; ++i)
        enabled |= fullQcfaStream(request->output_buffers[i].stream);
    camera_metadata_t* settings = allocate_camera_metadata(
        get_camera_metadata_entry_count(request->settings) + 1,
        get_camera_metadata_data_count(request->settings) + 8);
    if (!settings) return -ENOMEM;
    int result = append_camera_metadata(settings, request->settings);
    camera_metadata_entry_t entry{};
    if (!result) {
        if (!find_camera_metadata_entry(settings, tag, &entry))
            result = update_camera_metadata_entry(settings, entry.index, &enabled, 1, nullptr);
        else result = add_camera_metadata_entry(settings, tag, &enabled, 1);
    }
    if (!result) {
        // Preserve the complete incoming OEM request, including private tail fields.
        const camera_metadata_t* savedSettings = request->settings;
        request->settings = settings;
        result = state->originalOps->process_capture_request(device, request);
        request->settings = savedSettings;
    }
    free_camera_metadata(settings);
    return result;
}
int closeCamera(hw_device_t* raw) {
    auto* device = reinterpret_cast<camera3_device_t*>(raw);
    auto state = sessionFor(device);
    if (!state) return -EINVAL;
    device->ops = state->originalOps;
    raw->close = state->close;
    int result = state->close(raw);
    std::lock_guard<std::mutex> lock(sessionMutex);
    sessions.erase(device);
    return result;
}
int openCamera(const hw_module_t*, const char* name, hw_device_t** raw) {
    int result = original->common.methods->open(&original->common, name, raw);
    if (result || !raw || !*raw || !name || std::strcmp(name, "0")) return result;
    auto* device = reinterpret_cast<camera3_device_t*>(*raw);
    if (device->common.version < CAMERA_DEVICE_API_VERSION_3_5 || !device->ops ||
        !device->ops->configure_streams || !device->ops->process_capture_request ||
        !device->ops->construct_default_request_settings || !device->common.close) return result;
    auto state = std::make_shared<CameraSessionAdapter>();
    state->originalOps = device->ops;
    state->ops = *device->ops;
    state->close = device->common.close;
    state->ops.configure_streams = configureCamera;
    state->ops.process_capture_request = captureCamera;
    {
        std::lock_guard<std::mutex> lock(sessionMutex);
        sessions[device] = state;
    }
    device->ops = &state->ops;
    device->common.close = closeCamera;
    return result;
}

int openLegacy(const hw_module_t*, const char* name, uint32_t version, hw_device_t** device) {
    return original->open_legacy(&original->common, name, version, device);
}

hw_module_methods_t methods = {.open = openCamera};

void installAdapter(OemCameraModule* raw) {
    original = &raw->api;
    HAL_MODULE_INFO_SYM = *raw;
    HAL_MODULE_INFO_SYM.api.common.methods = &methods;
    HAL_MODULE_INFO_SYM.api.get_camera_info = getCameraInfo;
    if (original->open_legacy) HAL_MODULE_INFO_SYM.api.open_legacy = openLegacy;
    if (original->get_physical_camera_info) HAL_MODULE_INFO_SYM.api.get_physical_camera_info = getPhysicalInfo;
}

#ifndef SHENG_CAMERA_TEST
__attribute__((constructor)) void initialize() {
    void* handle = dlopen("/odm/lib64/hw/camera.xiaomi.so", RTLD_NOW | RTLD_LOCAL);
    if (!handle) {
        ALOGE("Cannot load original camera module: %s", dlerror());
        return;
    }
    auto* raw = static_cast<OemCameraModule*>(dlsym(handle, HAL_MODULE_INFO_SYM_AS_STR));
    auto* module = raw ? &raw->api : nullptr;
    if (!module || module->common.tag != HARDWARE_MODULE_TAG || !module->common.id ||
        std::strcmp(module->common.id, CAMERA_HARDWARE_MODULE_ID) ||
        module->common.module_api_version < CAMERA_MODULE_API_VERSION_2_4 ||
        module->common.module_api_version > CAMERA_MODULE_API_VERSION_2_5 ||
        !module->get_camera_info || !module->common.methods || !module->common.methods->open) {
        ALOGE("Unexpected original camera module ABI");
        dlclose(handle);
        return;
    }
    module->common.dso = handle;
    installAdapter(raw);
    ALOGI("Loaded OEM module with original sensor orientations");
}
#endif
}  // namespace
