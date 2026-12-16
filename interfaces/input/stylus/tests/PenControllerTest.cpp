// SPDX-License-Identifier: Apache-2.0
#include "PenController.h"
#include "PenLeaseJournal.h"
#include <csignal>
#include <string>
#include <sys/wait.h>
#include <unistd.h>
#include <cstdio>
#include <cstdlib>
#include <vector>
#include <utility>

using namespace sheng::stylus;
namespace {
unsigned assertions = 0;
void require(bool valid, const char* text) {
    ++assertions;
    if (!valid) { fprintf(stderr, "FAILED: %s\n", text); exit(1); }
}
class FakeHardware final : public PenHardware {
  public:
    bool on = true, failNotify = false, failConnect = false, failDisconnect = false;
    bool failReady = false, failPressure = false;
    int failMode = -1;
    int connections = 0, disconnects = 0, pressureWrites = 0;
    std::vector<std::pair<int, int>> modes;
    std::vector<int> notifications;
    int mask = 0;
    bool stuckMask = false;
    int maskAfterNotify = -1;
    Result profile = Result::Applied;
    std::vector<int> profiles;
    Result prepareProfile(int type) override { profiles.push_back(type); return profile; }
    int modelMask() override { return mask; }
    bool stableOn() override { return on; }
    bool notifyType(int value) override {
        notifications.push_back(value);
        if (failNotify) { failNotify = false; return false; }
        if (maskAfterNotify >= 0) mask = maskAfterNotify;
        return true;
    }
    bool setMode(int mode, int value) override {
        modes.emplace_back(mode, value);
        if (mode == failMode) { failMode = -1; return false; }
        if (mode == 37 && failReady) { failReady = false; return false; }
        if (mode == 20) {
            if (value & 16) {
                if (failConnect) { failConnect = false; return false; }
                ++connections;
                mask |= 1 << (value & 15);
            } else {
                if (failDisconnect) { failDisconnect = false; return false; }
                if (stuckMask) return true;
                ++disconnects; --connections;
                mask &= ~(1 << value);
                require(connections >= 0, "driver connection count cannot become negative");
            }
        }
        return true;
    }
    bool pressure(const uint8_t*, size_t) override {
        ++pressureWrites;
        return !failPressure;
    }
};

void deathWhileOff() {
    FakeHardware hw;
    PenController pen(hw);
    require(pen.acquire(8) == Result::Applied, "acquire Pro");
    require(pen.setMode(37, 1) == Result::Applied, "ready");
    hw.on = false;
    const size_t commands = hw.modes.size();
    require(pen.release() == Result::Deferred, "client death defers release while Off");
    require(hw.modes.size() == commands, "no Off controller command");
    require(pen.acquire(3) == Result::Busy, "new owner cannot hide unreleased connection");
    require(pen.setMode(37, 1) == Result::Busy, "dead owner cannot write while cleanup pending");
    hw.on = true;
    require(pen.release() == Result::Applied, "wake drains release");
    require(hw.modes[commands] == std::make_pair(37, 0), "ready cleared before disconnect");
    require(hw.connections == 0 && hw.disconnects == 1, "one driver disconnect");
    require(pen.release() == Result::Applied && hw.disconnects == 1, "duplicate death/release is harmless");
    require(pen.acquire(3) == Result::Applied, "ordinary owner may acquire after debt cleared");
    require(pen.release() == Result::Applied, "ordinary owner release");
}

void partialAcquisition(bool notificationFailure) {
    FakeHardware hw;
    hw.failNotify = notificationFailure;
    hw.failConnect = !notificationFailure;
    PenController pen(hw);
    require(pen.acquire(8) == Result::Error, "partial acquisition reports failure");
    require(pen.needsRelease() && !pen.ownsConnection(), "THP debt does not fabricate driver ownership");
    hw.on = false;
    require(pen.release() == Result::Deferred, "partial cleanup respects panel Off");
    hw.on = true;
    require(pen.release() == Result::Applied, "partial type notification reset");
    require(hw.disconnects == 0 && hw.connections == 0, "no decrement after failed connect");
    require(hw.notifications.back() == 8, "THP selector restored");
}

void partialRelease() {
    FakeHardware hw;
    PenController pen(hw);
    require(pen.acquire(8) == Result::Applied && pen.setMode(37, 1) == Result::Applied, "release fixture");
    hw.failDisconnect = true;
    require(pen.release() == Result::Error, "failed ioctl release retained");
    const size_t notifications = hw.notifications.size(), modes = hw.modes.size();
    require(pen.release() == Result::Applied, "retry remaining release");
    require(hw.notifications.size() == notifications, "do not repeat acknowledged THP disconnect");
    require(hw.modes.size() == modes + 1 && hw.modes.back() == std::make_pair(20, 8), "retry only incomplete driver operation");
    require(hw.disconnects == 1 && hw.connections == 0, "retry decrement exactly once");
    require(pen.release() == Result::Applied && hw.disconnects == 1, "no post-cleanup decrement");
}

void pressureBoundaries() {
    FakeHardware hw;
    PenController pen(hw);
    uint8_t report[15]{5, 0xff, 0x3f};
    require(pen.acquire(99) == Result::Invalid && hw.modes.empty(), "unsupported pen rejected");
    require(pen.acquire(3) == Result::Applied && pen.setMode(37, 1) == Result::Applied, "ordinary fixture");
    require(pen.forwardPressure(report, sizeof(report)) == Result::Applied && hw.pressureWrites == 1,
            "descriptor-verified ordinary pressure is forwarded");
    require(pen.setMode(29, 1) == Result::Invalid, "Pro active command excluded from ordinary");
    require(pen.release() == Result::Applied && pen.acquire(8) == Result::Applied, "Pro fixture");
    require(pen.forwardPressure(report, sizeof(report)) == Result::Busy, "no pressure before ready");
    require(pen.setMode(37, 1) == Result::Applied, "Pro ready");
    require(pen.forwardPressure(report, sizeof(report)) == Result::Applied, "16383 pressure retained");
    report[1] = 0; report[2] = 0x40;
    require(pen.forwardPressure(report, sizeof(report)) == Result::Applied, "HID logical maximum retained");
    report[1] = 1;
    require(pen.forwardPressure(report, sizeof(report)) == Result::Invalid, "out-of-range report rejected");
    require(pen.forwardPressure(report, 14) == Result::Invalid, "raw format requires report ID byte");
    report[0] = 2;
    require(pen.forwardPressure(report, sizeof(report)) == Result::Invalid, "keyboard report rejected");
    report[0] = 5; report[1] = 0; report[2] = 0;
    hw.on = false;
    require(pen.forwardPressure(report, sizeof(report)) == Result::Deferred, "no Off pressure write");
    hw.on = true; hw.failPressure = true;
    require(pen.forwardPressure(report, sizeof(report)) == Result::Error && hw.pressureWrites == 4,
            "uncertain pressure ACK is not replayed");
    require(pen.setMode(20, 8) == Result::Invalid, "public setter cannot bypass release ownership");
    require(pen.release() == Result::Applied, "pressure fixture release");
}

void wakeRequiresReady() {
    FakeHardware hw;
    PenController pen(hw);
    uint8_t report[15]{5, 10, 0};
    require(pen.acquire(8) == Result::Applied && pen.setMode(37, 1) == Result::Applied, "wake fixture");
    pen.observePanel(false);
    hw.on = false;
    require(pen.forwardPressure(report, sizeof(report)) == Result::Busy, "observed Off suspends pressure");
    hw.on = true;
    pen.observePanel(true);
    require(pen.forwardPressure(report, sizeof(report)) == Result::Busy && hw.pressureWrites == 0,
            "stable On alone cannot replay pressure before client resumes timing");
    require(pen.setMode(22, 1) == Result::Applied && pen.setMode(22, 259) == Result::Applied,
            "reuse cached two-phase IDs after wake");
    require(pen.forwardPressure(report, sizeof(report)) == Result::Busy, "IDs alone do not enable pressure");
    require(pen.setMode(37, 1) == Result::Applied && pen.forwardPressure(report, sizeof(report)) == Result::Applied,
            "explicit ready resumes pressure");
    require(hw.connections == 1 && hw.disconnects == 0, "wake does not change connection count");
    require(pen.release() == Result::Applied && hw.disconnects == 1, "wake fixture releases once");
}

void transientPanelPause() {
    for (const int type : {3, 8}) {
        FakeHardware hw;
        PenController pen(hw);
        uint8_t report[15]{5, 20, 0};
        require(!pen.needsResume(), "no resume before acquisition");
        require(pen.acquire(type) == Result::Applied && pen.setMode(37, 1) == Result::Applied,
                "transient pause fixture ready");
        require(!pen.needsResume(), "ready panel has no resume debt");
        pen.observePanel(false);
        require(pen.needsResume(), "native-only pause is visible to the client");
        pen.observePanel(true);
        require(pen.needsResume(), "stable On cannot hide pending timing restoration");
        require(pen.forwardPressure(report, sizeof(report)) == Result::Busy,
                "no pressure before explicit resume");
        require(pen.setMode(37, 0) == Result::Applied && !pen.needsResume(),
                "client begins ordered resume without duplicate requests");
        require(pen.setMode(22, 1) == Result::Applied && pen.setMode(22, 259) == Result::Applied,
                "resume restores both timing IDs");
        require(pen.setMode(37, 1) == Result::Applied && !pen.needsResume(), "resume clears native pause");
        require(pen.forwardPressure(report, sizeof(report)) == Result::Applied,
                "pressure resumes after native-only panel pause");
        require(hw.connections == 1 && hw.disconnects == 0, "resume preserves connection ownership");
        require(pen.release() == Result::Applied && !pen.needsResume(), "release clears resume state");
    }
}

void failedModeRequiresRelease() {
    for (const auto& command : std::vector<std::pair<int, int>>{{37, 0}, {37, 1}, {22, 1}, {29, 1}}) {
        FakeHardware hw;
        PenController pen(hw);
        uint8_t report[15]{5, 10, 0};
        require(pen.acquire(8) == Result::Applied && pen.setMode(37, 1) == Result::Applied,
                "failed-mode fixture starts with a ready Pro owner");
        if (command == std::make_pair(37, 1)) {
            require(pen.setMode(37, 0) == Result::Applied, "clear ready before a failed resume");
        }
        hw.failMode = command.first;
        require(pen.setMode(command.first, command.second) == Result::Error,
                "uncertain controller programming returns an error");
        require(pen.forwardPressure(report, sizeof(report)) == Result::Busy && hw.pressureWrites == 0,
                "no pressure may pass between a failed mode and client release");
        require(pen.needsRelease() && hw.connections == 1 && hw.disconnects == 0,
                "a failed mode preserves the exact owned cleanup debt");
        const size_t modes = hw.modes.size();
        require(pen.setMode(37, 1) == Result::Busy && hw.modes.size() == modes,
                "an uncertain owner cannot resume before release");
        hw.on = false;
        require(pen.release() == Result::Deferred && hw.modes.size() == modes,
                "failed-mode cleanup still respects panel Off");
        hw.on = true;
        require(pen.release() == Result::Applied && hw.modes[modes] == std::make_pair(37, 0),
                "cleanup clears attempted ready before the owned disconnect");
        require(hw.connections == 0 && hw.disconnects == 1 && !pen.needsRelease(),
                "failed-mode cleanup finishes one connection");
        require(pen.release() == Result::Applied && hw.disconnects == 1,
                "repeated failed-mode cleanup cannot decrement again");
    }
}

void replayInterrupted(int type, bool legacy) {
    char directory[] = "/tmp/sheng-stylus-recovery-XXXXXX";
    require(mkdtemp(directory) != nullptr, "create recovery fixture");
    if (legacy) {
        const std::string path = std::string(directory) + "/lease";
        FILE* f = fopen(path.c_str(), "wx");
        require(f && fputs("sheng-stylus-connection-intent-v1\n", f) >= 0 && fclose(f) == 0,
                "read the exact marker left by the earlier service");
    } else {
        PenLeaseJournal aborted(directory);
        require(aborted.begin(type), "v2 records the outgoing model");
    }
    FakeHardware hw;
    hw.connections = 1;
    const int bit = 1 << type;
    const int other = type == 3 ? 8 : 3;
    {
        PenLeaseJournal journal(directory);
        hw.on = false;
        require(recoverInterrupted(journal, hw, type) == Result::Deferred, "wait for stable panel");
        hw.on = true;
        for (int mask : {-1, 1 << other, 2}) {
            hw.mask = mask;
            require(recoverInterrupted(journal, hw, type) != Result::Applied, "protect ambiguous driver state");
        }
        hw.mask = bit;
        if (legacy) {
            require(recoverInterrupted(journal, hw, other) == Result::Error, "v1 requires matching HID");
        }
        require(hw.modes.empty() && hw.notifications.empty(), "do not disturb unrelated connections");
        hw.failReady = true;
        require(recoverInterrupted(journal, hw, type) == Result::Deferred, "failed ready reset is retryable");
        require(journal.interruptedType() == type && hw.notifications.empty(), "type is durable before THP");
    }
    {
        PenLeaseJournal journal(directory);
        require(journal.interruptedType() == type, "restart after interrupted cleanup retains model");
        hw.failNotify = true;
        require(recoverInterrupted(journal, hw, type) == Result::Deferred && hw.disconnects == 0,
                "THP failure preserves driver ownership");
        hw.mask = bit;
        hw.stuckMask = true;
        require(recoverInterrupted(journal, hw, type) == Result::Deferred && journal.blocked(),
                "positive ioctl acknowledgement requires driver readback");
        hw.stuckMask = false;
        require(recoverInterrupted(journal, hw, type) == Result::Applied && !journal.blocked(),
                "stable driver readback completes recovery");
        require(hw.connections == 0 && hw.disconnects == 1, "exactly one successful disconnect");
        require(recoverInterrupted(journal, hw, type) == Result::Error && hw.disconnects == 1,
                "completed recovery cannot replay disconnect");
        PenController pen(hw);
        uint8_t report[15]{5, 1, 0};
        require(journal.begin(type) && pen.acquire(type) == Result::Applied && pen.setMode(37, 1) == Result::Applied
                && pen.forwardPressure(report, sizeof(report)) == Result::Applied, "next verified lease forwards pressure");
        require(pen.release() == Result::Applied && journal.finish(), "release the new lease");
    }
    require(rmdir(directory) == 0, "no stale markers after recovery");
}

void mixedModelRecovery(int type) {
    char directory[] = "/tmp/sheng-stylus-mixed-XXXXXX";
    require(mkdtemp(directory) != nullptr, "create mixed-model fixture");
    {
        PenLeaseJournal interrupted(directory);
        require(interrupted.begin(type), "record one model before simulated process death");
    }
    FakeHardware hw;
    const int bit = 1 << type;
    const int other = 1 << (type == 3 ? 8 : 3);
    hw.mask = bit | other;
    hw.connections = 1;
    {
        PenLeaseJournal journal(directory);
        require(recoverInterrupted(journal, hw, type) == Result::Deferred && hw.modes.empty()
                && hw.notifications.empty(), "keep shared THP readiness while another model is active");
        hw.mask = bit;
        hw.maskAfterNotify = bit | other;
        require(recoverInterrupted(journal, hw, type) == Result::Deferred && hw.disconnects == 0,
                "recheck active models after THP acknowledgement");
        hw.mask = bit;
        hw.maskAfterNotify = 0;
        require(recoverInterrupted(journal, hw, type) == Result::Applied && hw.disconnects == 0,
                "skip duplicate ioctl if THP already removed the model");
        require(!journal.blocked(), "clear only the recovered lease marker");
    }
    require(rmdir(directory) == 0, "mixed-model fixture is empty");
}

void interruptedServerJournal() {
    char directory[] = "/tmp/sheng-stylus-test-XXXXXX";
    require(mkdtemp(directory) != nullptr, "temporary journal fixture");
    {
        sheng::stylus::PenLeaseJournal first(directory);
        require(!first.blocked() && first.begin(8), "commit connection intent before driver writes");
        require(!first.begin(8), "same process cannot mark a second connection");
        sheng::stylus::PenLeaseJournal replacement(directory);
        require(replacement.blocked() && !replacement.begin(8), "concurrent replacement cannot increment driver");
        require(first.finish(), "acknowledged cleanup removes intent");
    }
    int pipeFds[2];
    require(pipe(pipeFds) == 0, "crash handshake pipe");
    const pid_t child = fork();
    require(child >= 0, "fork journal owner");
    if (child == 0) {
        close(pipeFds[0]);
        sheng::stylus::PenLeaseJournal owner(directory);
        const char result = owner.begin(8) ? 1 : 0;
        if (write(pipeFds[1], &result, 1) != 1) _exit(2);
        for (;;) pause();
    }
    close(pipeFds[1]);
    char result = 0;
    require(read(pipeFds[0], &result, 1) == 1 && result == 1, "child committed driver intent");
    close(pipeFds[0]);
    require(kill(child, SIGKILL) == 0, "kill actual owning process before cleanup");
    int status = 0;
    require(waitpid(child, &status, 0) == child && WIFSIGNALED(status), "owning process really died");
    {
        sheng::stylus::PenLeaseJournal replacement(directory);
        require(replacement.blocked() && !replacement.begin(8), "SIGKILL marker prevents guessed re-acquisition");
        require(!replacement.finish(), "replacement cannot erase another process's ambiguous debt");
    }
    require(unlink((std::string(directory) + "/lease").c_str()) == 0, "remove only fixture marker");
    require(rmdir(directory) == 0, "remove empty temporary fixture");
    sheng::stylus::PenLeaseJournal missing(directory);
    require(missing.blocked() && !missing.begin(8), "unavailable journal fails closed");
}
}  // namespace
int main() {
    FakeHardware hw;
    PenController pen(hw);
    hw.profile = Result::Deferred;
    require(pen.acquire(3) == Result::Deferred && !pen.needsRelease() && hw.notifications.empty(),
            "no commands during THP restart");
    hw.profile = Result::Applied;
    require(pen.acquire(3) == Result::Applied && pen.acquire(8) == Result::Busy,
            "profile ready before acquire, no change during ownership");
    require(pen.release() == Result::Applied && pen.acquire(8) == Result::Applied &&
            hw.profiles == std::vector<int>({3,3,8}), "Pro selected only after release");
    deathWhileOff(); partialAcquisition(false); partialAcquisition(true);
    partialRelease(); pressureBoundaries(); wakeRequiresReady(); transientPanelPause();
    failedModeRequiresRelease(); interruptedServerJournal();
    for (int type : {3, 8}) {
        replayInterrupted(type, true); replayInterrupted(type, false); mixedModelRecovery(type);
    }
    printf("PASS assertions=%u: Off death, partial acquire/release, pressure/identity boundaries\n", assertions);
    return 0;
}
