// SPDX-License-Identifier: Apache-2.0
#define LOG_TAG "vendor.lineage.touch-service.sheng"
#include "TouchReportRate.h"
#include <aidl/vendor/lineage/touch/BnHighTouchPollingRate.h>
#include <android-base/logging.h>
#include <android-base/properties.h>
#include <android/binder_manager.h>
#include <android/binder_process.h>
#include <sys/system_properties.h>
#include <mutex>
#include <cstring>

using aidl::vendor::lineage::touch::BnHighTouchPollingRate;
using namespace sheng::touch;

class HighReport final : public BnHighTouchPollingRate {
    std::mutex mutex;
    // DisplayPowerController publishes this before powering the panel. DPMS
    // and the stock transport still decide whether a command can be sent.
    static constexpr char kScreen[] = "debug.tracing.screen_state";
    struct Screen {
        const prop_info* property;
        uint32_t serial = 0;
        bool on = false;

        void read() {
            __system_property_read_callback(property, [](void* data, const char*,
                    const char* value, uint32_t version) {
                auto& state = *static_cast<Screen*>(data);
                state.serial = version;
                state.on = !strcmp(value, "2");  // Display.STATE_ON
            }, this);
        }
        static bool changed(void* data) {
            auto& state = *static_cast<Screen*>(data);
            Screen current{state.property};
            current.read();
            return current.serial != state.serial;
        }
    };
    uint32_t appliedSerial = 0;
    bool applied = false;

  public:
    // The main thread owns the blocking wait for the lifetime of the service.
    // A serial change during setup or a rapid off/on cannot be lost.
    void restoreAfterWake() {
        CHECK(android::base::WaitForPropertyCreation(kScreen));
        Screen screen{__system_property_find(kScreen)};
        CHECK(screen.property);
        auto io = makePosixIo();
        auto transport = makeRateTransport();
        const timespec retry{1, 0};
        uint32_t next;
        for (;;) {
            screen.read();
            if (screen.on) {
                for (int attempt = 1; attempt <= 5; ++attempt) {
                    {
                        std::lock_guard<std::mutex> lock(mutex);
                        if ((applied && appliedSerial == screen.serial) || Screen::changed(&screen)) break;
                        const bool desired = android::base::GetBoolProperty(kHighReportProperty, false);
                        const Result result = applyReportRate(*io, *transport, desired,
                                                              Screen::changed, &screen);
                        if (result == Applied) {
                            appliedSerial = screen.serial;
                            applied = true;
                            LOG(INFO) << "mode=202 report_high=" << desired << "; stock daemon acknowledged";
                            break;
                        }
                        if (attempt == 5) {
                            LOG(ERROR) << "mode=202 wake restore failed: " << result;
                            break;
                        }
                    }
                    if (__system_property_wait(screen.property, screen.serial, &next, &retry)) break;
                }
            }
            __system_property_wait(screen.property, screen.serial, &next, nullptr);
        }
    }
    ndk::ScopedAStatus getEnabled(bool* enabled) override {
        std::lock_guard<std::mutex> lock(mutex);
        // Requested state persists across sleep; this vendor HAL reapplies
        // it after a stable wake. A socket acknowledgement is not IC scan rate.
        *enabled = android::base::GetBoolProperty(kHighReportProperty, false);
        return ndk::ScopedAStatus::ok();
    }
    ndk::ScopedAStatus setEnabled(bool enabled) override {
        std::lock_guard<std::mutex> lock(mutex);
        const bool previous = android::base::GetBoolProperty(kHighReportProperty, false);
        auto io = makePosixIo();
        auto transport = makeRateTransport();
        Screen screen{__system_property_find(kScreen)};
        if (screen.property) screen.read();
        const Result result = screen.on ? applyReportRate(*io, *transport, enabled,
                                                          Screen::changed, &screen) : Deferred;
        if (result != Applied && result != Deferred) {
            LOG(ERROR) << "THP report command failed: " << result;
            return ndk::ScopedAStatus::fromServiceSpecificError(1);
        }
        if (!android::base::SetProperty(kHighReportProperty, enabled ? "1" : "0")) {
            if (result == Applied) applyReportRate(*io, *transport, previous ? 1 : 0);
            applied = false;
            return ndk::ScopedAStatus::fromServiceSpecificError(2);
        }
        applied = result == Applied;
        appliedSerial = screen.serial;
        if (result == Applied) {
            LOG(INFO) << "mode=202 report_high=" << enabled << "; stock daemon acknowledged";
        }
        return ndk::ScopedAStatus::ok();
    }
};

int main() {
    ABinderProcess_setThreadPoolMaxThreadCount(1);
    ABinderProcess_startThreadPool();
    auto service = ndk::SharedRefBase::make<HighReport>();
    const std::string instance = std::string(HighReport::descriptor)+"/default";
    CHECK_EQ(AServiceManager_addService(service->asBinder().get(), instance.c_str()), STATUS_OK);
    service->restoreAfterWake();
    return 1;
}
