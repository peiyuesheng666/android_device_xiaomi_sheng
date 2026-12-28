/*
 * SPDX-License-Identifier: Apache-2.0
 * Task-local enumeration lifecycle repair; no authentication policy.
 */
#pragma once

#include <cstdint>
#include <mutex>
#include <optional>
#include <utility>
#include <vector>

namespace aidl::android::hardware::biometrics::fingerprint {

// One non-interrupting enumerate request per Session. Never hold this mutex
// across a vendor call or a Binder callback: enumerate may notify synchronously.
class EnumerationState {
  public:
    enum class Kind { None, Success, Error };
    struct Result {
        Kind kind = Kind::None;
        uint64_t token = 0;
        std::vector<int32_t> ids;
    };

    std::optional<uint64_t> begin() {
        std::lock_guard lock(mMutex);
        if (mClosed || mActive) return std::nullopt;
        ++mToken;
        mActive = true;
        mStarting = true;
        mComplete = false;
        mIds.clear();
        return mToken;
    }

    bool isActive(uint64_t token) {
        std::lock_guard lock(mMutex);
        return !mClosed && mActive && mToken == token;
    }

    bool canDeliver(uint64_t token) {
        std::lock_guard lock(mMutex);
        return !mClosed && mToken == token;
    }

    Result finishStart(uint64_t token, int error) {
        std::lock_guard lock(mMutex);
        if (mClosed || !mActive || token != mToken) return {};
        mStarting = false;
        // A nonzero return is failure, even if an inconsistent vendor already
        // sent a synchronous final enumeration callback. Never fake empty success.
        if (error) return finishLocked(Kind::Error);
        return mComplete ? finishLocked(Kind::Success) : Result{};
    }

    Result onLegacy(uint32_t fid, uint32_t remaining) {
        std::lock_guard lock(mMutex);
        if (mClosed || !mActive || mComplete) return {};
        // Legacy fingerprint.h defines (fid=0, remaining=0) as the genuine
        // no-enrollments sentinel. Zero is never an enrollment identifier.
        if (fid != 0) mIds.push_back(static_cast<int32_t>(fid));
        if (remaining != 0) return {};
        mComplete = true;
        return mStarting ? Result{} : finishLocked(Kind::Success);
    }

    Result onBatch(std::vector<int32_t> ids) {
        std::lock_guard lock(mMutex);
        if (mClosed || !mActive || mComplete) return {};
        mIds.clear();
        for (int32_t id : ids) {
            if (id != 0) mIds.push_back(id);
        }
        mComplete = true;
        return mStarting ? Result{} : finishLocked(Kind::Success);
    }

    void abort(std::optional<uint64_t> token = std::nullopt) {
        std::lock_guard lock(mMutex);
        if (!token || *token == mToken) {
            resetLocked();
            ++mToken; // invalidate any terminal result not yet dispatched
        }
    }

    void close() {
        std::lock_guard lock(mMutex);
        mClosed = true;
        resetLocked();
    }

  private:
    Result finishLocked(Kind kind) {
        Result result{kind, mToken, {}};
        if (kind == Kind::Success) result.ids = std::move(mIds);
        resetLocked();
        return result;
    }

    void resetLocked() {
        mIds.clear();
        mActive = false;
        mStarting = false;
        mComplete = false;
    }

    std::mutex mMutex;
    uint64_t mToken = 0;
    bool mClosed = false;
    bool mActive = false;
    bool mStarting = false;
    bool mComplete = false;
    std::vector<int32_t> mIds;
};

}  // namespace aidl::android::hardware::biometrics::fingerprint
