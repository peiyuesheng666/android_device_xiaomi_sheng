// SPDX-License-Identifier: Apache-2.0
#define LOG_TAG "vendor.lineage.touch-service.sheng"
#include "TouchReportRate.h"
#include <aidl/vendor/lineage/touch/BnHighTouchPollingRate.h>
#include <android-base/logging.h>
#include <android-base/properties.h>
#include <android/binder_manager.h>
#include <android/binder_process.h>
#include <mutex>

using aidl::vendor::lineage::touch::BnHighTouchPollingRate;
using namespace sheng::touch;

class HighReport final : public BnHighTouchPollingRate {
    std::mutex mutex;
  public:
    // ShengTouch replays the preference on display wake and service registration.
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
        const Result result = applyReportRate(*io, *transport, enabled);
        if (result == Deferred && io->panelOn()) {
            return ndk::ScopedAStatus::fromServiceSpecificError(3);
        }
        if (result != Applied && result != Deferred) {
            LOG(ERROR) << "THP report command failed: " << result;
            return ndk::ScopedAStatus::fromServiceSpecificError(1);
        }
        if (!android::base::SetProperty(kHighReportProperty, enabled ? "1" : "0")) {
            if (result == Applied) applyReportRate(*io, *transport, previous ? 1 : 0);
            return ndk::ScopedAStatus::fromServiceSpecificError(2);
        }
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
    ABinderProcess_joinThreadPool();
    return 1;
}
