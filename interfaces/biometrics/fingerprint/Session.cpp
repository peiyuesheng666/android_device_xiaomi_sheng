/*
 * Copyright (C) 2024-2025 The LineageOS Project
 *
 * SPDX-License-Identifier: Apache-2.0
 */

#include <cerrno>
#include <android-base/stringprintf.h>
#include <thread>

#include "Legacy2Aidl.h"
#include "Session.h"

#include "CancellationSignal.h"

namespace aidl::android::hardware::biometrics::fingerprint {

void onClientDeath(void* cookie) {
    ALOGI("FingerprintService has died");
    Session* session = static_cast<Session*>(cookie);
    if (session) {
        session->markClientDead();
        if (!session->isClosed()) {
            session->close();
        }
    }
}

void Session::markClientDead() {
    mClientDead.store(true, std::memory_order_release);
}

bool Session::ensureOpenForOp(const char* op) {
    if (!mClosed.load(std::memory_order_acquire)) {
        return true;
    }
    if (mClientDead.load(std::memory_order_acquire) || mDevice == nullptr || mCb == nullptr) {
        ALOGW("Session::%s cannot revive session=%p dead=%d dev=%p cb=%p",
              op, this, mClientDead.load(std::memory_order_acquire) ? 1 : 0, mDevice, mCb.get());
        return false;
    }
    ALOGW("Session::%s reviving prematurely-closed live session=%p", op, this);
    mClosed.store(false, std::memory_order_release);
    const int grpRet = openUserGroup();
    if (grpRet != 0) {
        ALOGW("Session::%s openUserGroup on revive returned %d", op, grpRet);
    }
    return true;
}

Session::Session(fingerprint_device_t* device, UdfpsHandler* udfpsHandler, int userId,
                 std::shared_ptr<ISessionCallback> cb, LockoutTracker lockoutTracker)
    : mDevice(device),
      mLockoutTracker(lockoutTracker),
      mUserId(userId),
      mCb(cb),
      mUdfpsHandler(udfpsHandler) {
    mDeathRecipient = AIBinder_DeathRecipient_new(onClientDeath);
}

int Session::openUserGroup() {
    if (mClosed.load(std::memory_order_acquire)) {
        ALOGE("openUserGroup called on a closed session");
        return -EINVAL;
    }

    auto path = ::android::base::StringPrintf("/data/vendor_de/%d/fpdata/", mUserId);
    if (mDevice == nullptr) return -ENODEV;
    const int ret = mDevice->set_active_group(mDevice, mUserId, path.c_str());
    if (ret != 0) {
        ALOGE("set_active_group failed for user %d: %d", mUserId, ret);
    } else {
        ALOGI("set_active_group opened for user %d", mUserId);
    }
    return ret;
}

ndk::ScopedAStatus Session::generateChallenge() {
#ifndef IMPL_V2
    uint64_t challenge = mDevice->pre_enroll(mDevice);
    mCb->onChallengeGenerated(challenge);
#else
    uint64_t challenge = mDevice->generate_challenge(mDevice);
#endif
    ALOGI("generateChallenge: %ld", challenge);

    return ndk::ScopedAStatus::ok();
}

ndk::ScopedAStatus Session::revokeChallenge(int64_t challenge) {
    ALOGI("revokeChallenge: %ld", challenge);

#ifndef IMPL_V2
    mDevice->post_enroll(mDevice);
    mCb->onChallengeRevoked(challenge);
#else
    mDevice->revoke_challenge(mDevice, challenge);
#endif

    return ndk::ScopedAStatus::ok();
}

ndk::ScopedAStatus Session::enroll(const HardwareAuthToken& hat,
                                   std::shared_ptr<ICancellationSignal>* out) {
    ALOGI("Session::enroll session=%p mClosed=%d mDevice=%p",
          this, mClosed.load(std::memory_order_acquire) ? 1 : 0, mDevice);
    if (!ensureOpenForOp("enroll")) {
        if (mCb != nullptr) mCb->onError(Error::UNABLE_TO_PROCESS, 0);
        *out = SharedRefBase::make<CancellationSignal>(this);
        return ndk::ScopedAStatus::ok();
    }
    hw_auth_token_t authToken;
    translate(hat, authToken);
#ifndef IMPL_V2
    int error = mDevice->enroll(mDevice, &authToken, mUserId, 60);
#else
    int error = mDevice->enroll(mDevice, &authToken);
#endif
    if (error) {
        ALOGE("enroll failed: %d", error);
        mCb->onError(Error::UNABLE_TO_PROCESS, error);
    }

    *out = SharedRefBase::make<CancellationSignal>(this);
    return ndk::ScopedAStatus::ok();
}

ndk::ScopedAStatus Session::authenticate(int64_t operationId,
                                         std::shared_ptr<ICancellationSignal>* out) {
    ALOGI("Session::authenticate session=%p mClosed=%d mDevice=%p",
          this, mClosed.load(std::memory_order_acquire) ? 1 : 0, mDevice);
    if (!ensureOpenForOp("authenticate")) {
        if (mCb != nullptr) mCb->onError(Error::UNABLE_TO_PROCESS, 0);
        *out = SharedRefBase::make<CancellationSignal>(this);
        return ndk::ScopedAStatus::ok();
    }
    checkSensorLockout();
#ifndef IMPL_V2
    int error = mDevice->authenticate(mDevice, operationId, mUserId);
#else
    int error = mDevice->authenticate(mDevice, operationId);
#endif
    if (error) {
        ALOGE("authenticate failed: %d", error);
        mCb->onError(Error::UNABLE_TO_PROCESS, error);
    }

    *out = SharedRefBase::make<CancellationSignal>(this);
    return ndk::ScopedAStatus::ok();
}

ndk::ScopedAStatus Session::detectInteraction(std::shared_ptr<ICancellationSignal>* out) {
    ALOGD("Detect interaction is not supported");
    mCb->onError(Error::UNABLE_TO_PROCESS, 0 /* vendorCode */);

    *out = SharedRefBase::make<CancellationSignal>(this);
    return ndk::ScopedAStatus::ok();
}

ndk::ScopedAStatus Session::enumerateEnrollments() {
    auto token = mEnumeration.begin();
    if (!token) return ndk::ScopedAStatus::fromExceptionCode(EX_ILLEGAL_STATE);

    // The callback interface is synchronous. Keep vendor execution and any
    // immediate terminal callback off the Binder request thread. WorkerThread
    // blocks on its condition variable while idle; no polling or retry.
    bool queued = mEnumerationWorker.schedule(Callable::from([this, token = *token] {
        if (!mEnumeration.isActive(token)) return;
        int error = mDevice->enumerate(mDevice);
        if (error) ALOGE("enumerate failed: %d", error);
        sendEnumerationResult(mEnumeration.finishStart(token, error));
    }));
    if (!queued) {
        mEnumeration.abort(*token);
        return ndk::ScopedAStatus::fromExceptionCode(EX_ILLEGAL_STATE);
    }
    return ndk::ScopedAStatus::ok();
}

void Session::sendEnumerationResult(EnumerationState::Result result) {
    if (result.kind == EnumerationState::Kind::None || !mEnumeration.canDeliver(result.token)) return;
    if (result.kind == EnumerationState::Kind::Error) {
        // Preserve the real errno in the log; non-VENDOR AIDL errors use code 0.
        mCb->onError(Error::UNABLE_TO_PROCESS, 0 /* vendorCode */);
    } else {
        mCb->onEnrollmentsEnumerated(result.ids);
    }
}

ndk::ScopedAStatus Session::removeEnrollments(const std::vector<int32_t>& enrollmentIds) {
    ALOGI("removeEnrollments, size: %zu", enrollmentIds.size());

#ifndef IMPL_V2
    for (int32_t fid : enrollmentIds) {
        int error = mDevice->remove(mDevice, mUserId, fid);
        if (error) {
            ALOGE("remove failed: %d", error);
        }
    }
#else
    std::vector<uint32_t> fids(enrollmentIds.begin(), enrollmentIds.end());
    int error = mDevice->remove(mDevice, fids.data(), static_cast<uint32_t>(fids.size()));
    if (error) {
        ALOGE("Failed to remove enrollments: %d", error);
    }
#endif
    return ndk::ScopedAStatus::ok();
}

ndk::ScopedAStatus Session::getAuthenticatorId() {
    uint64_t auth_id = mDevice->get_authenticator_id(mDevice);
    ALOGI("getAuthenticatorId: %ld", auth_id);
#ifndef IMPL_V2
    mCb->onAuthenticatorIdRetrieved(auth_id);
#endif
    return ndk::ScopedAStatus::ok();
}

ndk::ScopedAStatus Session::invalidateAuthenticatorId() {
#ifndef IMPL_V2
    uint64_t auth_id = mDevice->get_authenticator_id(mDevice);
    mCb->onAuthenticatorIdInvalidated(auth_id);
#else
    uint64_t auth_id = mDevice->invalidate_authenticator_id(mDevice);
#endif
    ALOGI("invalidateAuthenticatorId: %ld", auth_id);
    return ndk::ScopedAStatus::ok();
}

ndk::ScopedAStatus Session::resetLockout(const HardwareAuthToken& hat) {
#ifdef IMPL_V2
    hw_auth_token_t authToken;
    translate(hat, authToken);

    int resetResult = mDevice->reset_lockout(mDevice, &authToken);
    if (resetResult != 0) {
        ALOGE("Failed to reset lockout: %d", resetResult);
    }
#endif

    clearLockout(true);
    if (mIsLockoutTimerStarted) mIsLockoutTimerAborted = true;

    return ndk::ScopedAStatus::ok();
}

ndk::ScopedAStatus Session::onPointerDown(int32_t /*pointerId*/, int32_t x, int32_t y, float minor,
                                          float major) {
    if (mUdfpsHandler) {
        mUdfpsHandler->onFingerDown(x, y, minor, major);
    }
    return ndk::ScopedAStatus::ok();
}

ndk::ScopedAStatus Session::onPointerUp(int32_t /*pointerId*/) {
    if (mUdfpsHandler) {
        mUdfpsHandler->onFingerUp();
    }

    return ndk::ScopedAStatus::ok();
}

ndk::ScopedAStatus Session::onUiReady() {
    // TODO: stub

    return ndk::ScopedAStatus::ok();
}

ndk::ScopedAStatus Session::authenticateWithContext(
        int64_t operationId, const common::OperationContext& /*context*/,
        std::shared_ptr<common::ICancellationSignal>* out) {
    return authenticate(operationId, out);
}

ndk::ScopedAStatus Session::enrollWithContext(const keymaster::HardwareAuthToken& hat,
                                              const common::OperationContext& /*context*/,
                                              std::shared_ptr<common::ICancellationSignal>* out) {
    return enroll(hat, out);
}

ndk::ScopedAStatus Session::detectInteractionWithContext(
        const common::OperationContext& /*context*/,
        std::shared_ptr<common::ICancellationSignal>* out) {
    return detectInteraction(out);
}

ndk::ScopedAStatus Session::onPointerDownWithContext(const PointerContext& context) {
    return onPointerDown(context.pointerId, context.x, context.y, context.minor, context.major);
}

ndk::ScopedAStatus Session::onPointerUpWithContext(const PointerContext& context) {
    return onPointerUp(context.pointerId);
}

ndk::ScopedAStatus Session::onContextChanged(const common::OperationContext& /*context*/) {
    return ndk::ScopedAStatus::ok();
}

ndk::ScopedAStatus Session::onPointerCancelWithContext(const PointerContext& /*context*/) {
    return ndk::ScopedAStatus::ok();
}

ndk::ScopedAStatus Session::setIgnoreDisplayTouches(bool /*shouldIgnore*/) {
    return ndk::ScopedAStatus::ok();
}

ndk::ScopedAStatus Session::cancel() {
    const bool closed = mClosed.load(std::memory_order_acquire);
    const bool dead = mClientDead.load(std::memory_order_acquire);
    ALOGI("Session::cancel session=%p mClosed=%d dead=%d mDevice=%p", this, closed ? 1 : 0, dead ? 1 : 0, mDevice);
    if (dead || mDevice == nullptr) {
        return ndk::ScopedAStatus::fromExceptionCode(EX_ILLEGAL_STATE);
    }
    if (closed) {
        ALOGW("Session::cancel forcing vendor cancel + Error::CANCELED on closed live session=%p", this);
        mEnumeration.abort();
        if (mUdfpsHandler) mUdfpsHandler->cancel();
        int ret = mDevice->cancel(mDevice);
        if (ret != 0) {
            ALOGW("vendor cancel (closed session) returned %d", ret);
        }
        if (mCb != nullptr) {
            mCb->onError(Error::CANCELED, 0 /* vendorCode */);
        }
        return ndk::ScopedAStatus::ok();
    }
    mEnumeration.abort();
    if (mUdfpsHandler) {
        mUdfpsHandler->cancel();
    }

    int ret = mDevice->cancel(mDevice);
    if (ret != 0) {
        ALOGW("vendor cancel returned %d; emitting Error::CANCELED to avoid scheduler hang", ret);
    }
    if (mCb != nullptr) {
        mCb->onError(Error::CANCELED, 0 /* vendorCode */);
    }
    return ret == 0 ? ndk::ScopedAStatus::ok() : ndk::ScopedAStatus::fromServiceSpecificError(ret);
}

ndk::ScopedAStatus Session::close() {
    const bool wasClosed = mClosed.exchange(true, std::memory_order_acq_rel);
    ALOGI("Session::close session=%p wasClosed=%d", this, wasClosed ? 1 : 0);
    if (wasClosed) {
        return ndk::ScopedAStatus::ok();
    }
    mEnumeration.close();
    if (mUdfpsHandler) mUdfpsHandler->cancel();
    if (mDevice) {
        const int ret = mDevice->cancel(mDevice);
        if (ret != 0) ALOGW("cancel during close failed: %d", ret);
    }
    mCb->onSessionClosed();
    if (mDeathRecipient != nullptr) {
        AIBinder_DeathRecipient_delete(mDeathRecipient);
        mDeathRecipient = nullptr;
    }
    return ndk::ScopedAStatus::ok();
}

binder_status_t Session::linkToDeath(AIBinder* binder) {
    return AIBinder_linkToDeath(binder, mDeathRecipient, this);
}

bool Session::isClosed() {
    return mClosed.load(std::memory_order_acquire);
}

// Translate from errors returned by traditional HAL (see fingerprint.h) to
// AIDL-compliant Error
Error Session::VendorErrorFilter(int32_t error, int32_t* vendorCode) {
    *vendorCode = 0;

    switch (error) {
        case FINGERPRINT_ERROR_HW_UNAVAILABLE:
            return Error::HW_UNAVAILABLE;
        case FINGERPRINT_ERROR_UNABLE_TO_PROCESS:
            return Error::UNABLE_TO_PROCESS;
        case FINGERPRINT_ERROR_TIMEOUT:
            return Error::TIMEOUT;
        case FINGERPRINT_ERROR_NO_SPACE:
            return Error::NO_SPACE;
        case FINGERPRINT_ERROR_CANCELED:
            return Error::CANCELED;
        case FINGERPRINT_ERROR_UNABLE_TO_REMOVE:
            return Error::UNABLE_TO_REMOVE;
        case FINGERPRINT_ERROR_LOCKOUT: {
            *vendorCode = FINGERPRINT_ERROR_LOCKOUT;
            return Error::VENDOR;
        }
        default:
            if (error >= FINGERPRINT_ERROR_VENDOR_BASE) {
                // vendor specific code.
                *vendorCode = error - FINGERPRINT_ERROR_VENDOR_BASE;
                return Error::VENDOR;
            }
    }
    ALOGE("Unknown error from fingerprint vendor library: %d", error);
    return Error::UNABLE_TO_PROCESS;
}

// Translate acquired messages returned by traditional HAL (see fingerprint.h)
// to AIDL-compliant AcquiredInfo
AcquiredInfo Session::VendorAcquiredFilter(int32_t info, int32_t* vendorCode) {
    *vendorCode = 0;

    switch (info) {
        case FINGERPRINT_ACQUIRED_GOOD:
            return AcquiredInfo::GOOD;
        case FINGERPRINT_ACQUIRED_PARTIAL:
            return AcquiredInfo::PARTIAL;
        case FINGERPRINT_ACQUIRED_INSUFFICIENT:
            return AcquiredInfo::INSUFFICIENT;
        case FINGERPRINT_ACQUIRED_IMAGER_DIRTY:
            return AcquiredInfo::SENSOR_DIRTY;
        case FINGERPRINT_ACQUIRED_TOO_SLOW:
            return AcquiredInfo::TOO_SLOW;
        case FINGERPRINT_ACQUIRED_TOO_FAST:
            return AcquiredInfo::TOO_FAST;
        default:
            if (info >= FINGERPRINT_ACQUIRED_VENDOR_BASE) {
                // vendor specific code.
                *vendorCode = info - FINGERPRINT_ACQUIRED_VENDOR_BASE;
                return AcquiredInfo::VENDOR;
            }
    }
    ALOGE("Unknown acquired message from fingerprint vendor library: %d", info);
    return AcquiredInfo::UNKNOWN;
}

bool Session::checkSensorLockout() {
    LockoutTracker::LockoutMode lockoutMode = mLockoutTracker.getMode();
    if (lockoutMode == LockoutTracker::LockoutMode::kPermanent) {
        ALOGE("Fail: lockout permanent");
        mCb->onLockoutPermanent();
        mIsLockoutTimerAborted = true;
        return true;
    }
    if (lockoutMode == LockoutTracker::LockoutMode::kTimed) {
        int64_t timeLeft = mLockoutTracker.getLockoutTimeLeft();
        ALOGE("Fail: lockout timed: %ld", timeLeft);
        mCb->onLockoutTimed(timeLeft);
        if (!mIsLockoutTimerStarted) startLockoutTimer(timeLeft);
        return true;
    }
    return false;
}

void Session::clearLockout(bool clearAttemptCounter) {
    mLockoutTracker.reset(clearAttemptCounter);
    mCb->onLockoutCleared();
}

void Session::startLockoutTimer(int64_t timeout) {
    std::function<void()> action = std::bind(&Session::lockoutTimerExpired, this);
    std::thread([timeout, action]() {
        std::this_thread::sleep_for(std::chrono::milliseconds(timeout));
        action();
    }).detach();

    mIsLockoutTimerStarted = true;
}

void Session::lockoutTimerExpired() {
    if (!mIsLockoutTimerAborted) clearLockout(false);

    mIsLockoutTimerStarted = false;
    mIsLockoutTimerAborted = false;
}

void Session::notify(const fingerprint_msg_t* msg) {
    if (mClosed.load(std::memory_order_acquire)) {
        ALOGW("Dropping fingerprint callback after session close");
        return;
    }
    // const uint64_t devId = reinterpret_cast<uint64_t>(mDevice);
    switch (msg->type) {
        case FINGERPRINT_ERROR: {
            mEnumeration.abort();
            int32_t vendorCode = 0;
            Error result = VendorErrorFilter(msg->data.error, &vendorCode);
            ALOGD("onError(%hhd, %d)", result, vendorCode);
            mCb->onError(result, vendorCode);
        } break;
        case FINGERPRINT_ACQUIRED: {
            int32_t vendorCode = 0;
            AcquiredInfo result =
                    VendorAcquiredFilter(msg->data.acquired.acquired_info, &vendorCode);
            ALOGD("onAcquired(%hhd, %d)", result, vendorCode);
            if (mUdfpsHandler) {
                mUdfpsHandler->onAcquired(static_cast<int32_t>(result), vendorCode);
            }
            // don't process vendor messages further since frameworks try to disable
            // udfps display mode on vendor acquired messages but our sensors send a
            // vendor message during processing...
            if (result != AcquiredInfo::VENDOR) {
                mCb->onAcquired(result, vendorCode);
            }
        } break;
        case FINGERPRINT_TEMPLATE_ENROLLING: {
#ifndef IMPL_V2
            ALOGD("onEnrollResult(fid=%d, gid=%d, rem=%d)", msg->data.enroll.finger.fid,
                  msg->data.enroll.finger.gid, msg->data.enroll.samples_remaining);
#else
            ALOGD("onEnrollResult(fid=%d, rem=%d)", msg->data.enroll.finger.fid,
                  msg->data.enroll.samples_remaining);
#endif
            mCb->onEnrollmentProgress(msg->data.enroll.finger.fid,
                                      msg->data.enroll.samples_remaining);

        } break;
        case FINGERPRINT_TEMPLATE_REMOVED: {
#ifndef IMPL_V2
            ALOGD("onRemove(fid=%d, gid=%d, rem=%d)", msg->data.removed.finger.fid,
                  msg->data.removed.finger.gid, msg->data.removed.remaining_templates);
            std::vector<int> enrollments;
            enrollments.push_back(msg->data.removed.finger.fid);
            mCb->onEnrollmentsRemoved(enrollments);
#else
            std::vector<int32_t> enrollments;
            enrollments.reserve(NUM_FINGERS);
            for (unsigned int i = 0; i < NUM_FINGERS; i++) {
                int32_t fid = msg->data.removed.fingers[i].fid;
                if (!fid) break;
                ALOGD("onRemove(fid=%d)", fid);
                enrollments.push_back(fid);
            }
            mCb->onEnrollmentsRemoved(enrollments);
#endif
        } break;
        case FINGERPRINT_AUTHENTICATED: {
#ifndef IMPL_V2
            ALOGD("onAuthenticated(fid=%d, gid=%d)", msg->data.authenticated.finger.fid,
                  msg->data.authenticated.finger.gid);
#else
            ALOGD("onAuthenticated(fid=%d)", msg->data.authenticated.finger.fid);
#endif
            if (msg->data.authenticated.finger.fid != 0) {
                const hw_auth_token_t hat = msg->data.authenticated.hat;
                HardwareAuthToken authToken;
                translate(hat, authToken);

                if (mUdfpsHandler) {
                    mUdfpsHandler->onAuthenticationSucceeded();
                }
                mCb->onAuthenticationSucceeded(msg->data.authenticated.finger.fid, authToken);
                mLockoutTracker.reset(true);
            } else {
                if (mUdfpsHandler) {
                    mUdfpsHandler->onAuthenticationFailed();
                }
                mCb->onAuthenticationFailed();
                mLockoutTracker.addFailedAttempt();
                checkSensorLockout();
            }
        } break;
        case FINGERPRINT_TEMPLATE_ENUMERATING: {
#ifndef IMPL_V2
            ALOGD("onEnumerate(fid=%d, gid=%d, rem=%d)", msg->data.enumerated.finger.fid,
                  msg->data.enumerated.finger.gid, msg->data.enumerated.remaining_templates);
            sendEnumerationResult(mEnumeration.onLegacy(
                    msg->data.enumerated.finger.fid, msg->data.enumerated.remaining_templates));
#else
            std::vector<int32_t> enrollments;
            enrollments.reserve(NUM_FINGERS);
            for (unsigned int i = 0; i < NUM_FINGERS; i++) {
                int32_t fid = msg->data.enumerated.fingers[i].fid;
                if (!fid) break;
                ALOGD("onEnumerate(fid=%d)", fid);
                enrollments.push_back(fid);
            }
            sendEnumerationResult(mEnumeration.onBatch(std::move(enrollments)));
#endif
        } break;
#ifdef IMPL_V2
        case FINGERPRINT_CHALLENGE_GENERATED: {
            ALOGD("onChallengeGenerated(%lu)", msg->data.challenge.value);
            mCb->onChallengeGenerated(msg->data.challenge.value);
        } break;
        case FINGERPRINT_CHALLENGE_REVOKED: {
            ALOGD("onChallengeRevoked(%lu)", msg->data.challenge.value);
            mCb->onChallengeRevoked(msg->data.challenge.value);
        } break;
        case FINGERPRINT_AUTHENTICATOR_ID_RETRIEVED: {
            ALOGD("onAuthenticatorIdRetrieved(%lu)", msg->data.authenticator.id);
            mCb->onAuthenticatorIdRetrieved(msg->data.authenticator.id);
        } break;
        case FINGERPRINT_AUTHENTICATOR_ID_INVALIDATED: {
            ALOGD("onAuthenticatorIdInvalidated(%lu)", msg->data.authenticator.id);
            mCb->onAuthenticatorIdInvalidated(msg->data.authenticator.id);
        } break;
        case FINGERPRINT_RESET_LOCKOUT: {
            ALOGD("onLockoutCleared");
            clearLockout(true);
        } break;
#endif
    }
}

}  // namespace aidl::android::hardware::biometrics::fingerprint
