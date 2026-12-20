// SPDX-License-Identifier: Apache-2.0
#include "PenController.h"
#include <cerrno>
#include <cstdio>
#ifdef __ANDROID__
#include <sys/system_properties.h>
#endif
#include <cstring>
#include <fcntl.h>
#include <sys/ioctl.h>
#include <sys/socket.h>
#include <sys/un.h>
#include <time.h>
#include <unistd.h>

namespace sheng::stylus {
namespace {
class Fd {
  public:
    explicit Fd(int fd) : value(fd) {}
    ~Fd() { if (value >= 0) close(value); }
    const int value;
};
double monotonic() {
    timespec time{};
    clock_gettime(CLOCK_MONOTONIC, &time);
    return time.tv_sec + time.tv_nsec / 1e9;
}
bool panelOn() {
    Fd panel(open("/sys/class/drm/card0-DSI-1/dpms", O_RDONLY | O_CLOEXEC));
    if (panel.value < 0) return false;
    char state[16]{};
    const ssize_t count = read(panel.value, state, sizeof(state) - 1);
    return count > 0 && (!strcmp(state, "On\n") || !strcmp(state, "On"));
}

class PosixPenHardware final : public PenHardware {
    double observedOn_ = -1;
    int pressureFd_ = -1;

    pid_t typePeer_ = -1;
    int connectedType_ = 0;

    static int connectThp(pid_t* pid = nullptr) {
        Fd socketFd(socket(AF_UNIX, SOCK_STREAM | SOCK_CLOEXEC, 0));
        if (socketFd.value < 0) return -1;
        const timeval timeout{1, 0};
        if (setsockopt(socketFd.value, SOL_SOCKET, SO_RCVTIMEO, &timeout, sizeof(timeout)) < 0
                || setsockopt(socketFd.value, SOL_SOCKET, SO_SNDTIMEO, &timeout, sizeof(timeout)) < 0) return -1;
        sockaddr_un address{};
        address.sun_family = AF_UNIX;
        constexpr char name[] = "thp_socket";
        memcpy(address.sun_path + 1, name, sizeof(name) - 1);
        if (connect(socketFd.value, reinterpret_cast<sockaddr*>(&address),
                    offsetof(sockaddr_un, sun_path) + sizeof(name)) < 0) return -1;
        ucred peer{};
        socklen_t length = sizeof(peer);
        if (getsockopt(socketFd.value, SOL_SOCKET, SO_PEERCRED, &peer, &length) < 0
                || length != sizeof(peer) || peer.uid != 1000 || peer.pid <= 0) return -1;
        if (pid) *pid = peer.pid;
        return fcntl(socketFd.value, F_DUPFD_CLOEXEC, 0);
    }
    static bool exchange(int fd, TouchCommand& command, bool* disconnectedBeforeWrite = nullptr) {
        if (fd < 0 || !panelOn()) return false;
        const double deadline = monotonic() + 3;
        for (const bool sending : {true, false}) {
            size_t done = 0;
            while (done < sizeof(command)) {
                if (monotonic() >= deadline || (sending && !panelOn())) return false;
                const ssize_t n = sending
                        ? send(fd, reinterpret_cast<char*>(&command) + done, sizeof(command) - done, MSG_NOSIGNAL)
                        : recv(fd, reinterpret_cast<char*>(&command) + done, sizeof(command) - done, 0);
                if (n < 0 && errno == EINTR) continue;
                if (n <= 0) {
                    if (disconnectedBeforeWrite && sending && done == 0 && n < 0
                            && (errno == EPIPE || errno == ECONNRESET || errno == ENOTCONN)) {
                        *disconnectedBeforeWrite = true;
                    }
                    return false;
                }
                done += static_cast<size_t>(n);
            }
        }
        return true;
    }
  public:
    ~PosixPenHardware() override { if (pressureFd_ >= 0) close(pressureFd_); }
    int modelMask() override {
        Fd fd(open("/sys/module/nt36532_touch/parameters/sheng_pen_model_mask", O_RDONLY | O_CLOEXEC));
        if (fd.value < 0) return -1;
        char buf[16];
        const ssize_t n = read(fd.value, buf, sizeof(buf));
        if (n < 2 || n >= static_cast<ssize_t>(sizeof(buf)) || buf[n-1] != '\n') return -1;
        int mask = 0;
        for (ssize_t i = 0; i < n-1; ++i) {
            if (buf[i] < '0' || buf[i] > '9' || mask > 256) return -1;
            mask = mask * 10 + buf[i] - '0';
        }
        return mask;
    }
    Result prepareProfile(int type) override {
#ifdef __ANDROID__
        constexpr char active[] = "/dev/sheng-thp/active";
        constexpr char next[] = "/dev/sheng-thp/next";
        constexpr char reload[] = "vendor.sheng.thp.reload";
        constexpr char pro[] = "/odm/firmware/n81a_nova_thp_p81c.ini";
        constexpr char ordinary[] = "/odm/firmware/n81a_nova_thp_m80p.ini";
        char pending[PROP_VALUE_MAX]{};
        __system_property_get(reload, pending);
        if (pending[0] == '1') return Result::Deferred;
        char current[128]{};
        const ssize_t len = readlink(active, current, sizeof(current) - 1);
        if (len < 0 || (strcmp(current, pro) && strcmp(current, ordinary))) return Result::Error;
        const char* target = type == 3 ? ordinary : pro;
        if (!strcmp(current, target)) {
            // onrestart acknowledges exit, not socket readiness. Reuse bounded acquire retries.
            Fd probe(connectThp());
            return probe.value < 0 ? Result::Deferred : Result::Applied;
        }
        const int mask = modelMask();
        if (mask > 0 && mask != (1 << type)) return Result::Deferred;
        if (unlink(next) && errno != ENOENT) return Result::Error;
        if (symlink(target, next) || rename(next, active)) return Result::Error;
        if (__system_property_set(reload, "1")) {
            if (!symlink(current, next)) rename(next, active);
            return Result::Error;
        }
        if (pressureFd_ >= 0) { close(pressureFd_); pressureFd_ = -1; }
        return Result::Deferred;
#elif defined(SHENG_PEN_HOST_TRANSPORT_TEST)
        // Host transport fixture has no Android init or ODM firmware mount.
        return type == 3 || type == 8 ? Result::Applied : Result::Invalid;
#else
        (void)type;
        return Result::Error;
#endif
    }
    bool stableOn() override {
        if (!panelOn()) { observedOn_ = -1; return false; }
        const double current = monotonic();
        if (observedOn_ < 0) observedOn_ = current;
        return current - observedOn_ >= 1;
    }
    bool notifyType(int value) override {
        if (value != 3 && value != 8 && value != 19 && value != 24) return false;
        if (pressureFd_ >= 0) { close(pressureFd_); pressureFd_ = -1; }
        connectedType_ = 0;
        pid_t pid = -1;
        Fd fd(connectThp(&pid));
        if (!sendType(fd.value, value)) return false;
        typePeer_ = pid;
        if (value & 16) connectedType_ = value;
        return true;
    }
  private:
    static bool sendType(int fd, int value) {
        TouchCommand command;
        command.mode = 20;
        command.data[0] = value;
        return exchange(fd, command) && command.panel == 0 && command.operation == 0
                && command.mode == 20 && (command.count == 0 || command.count == 65535);
    }
    int connectPressure() {
        pid_t pid = -1;
        int fd = connectThp(&pid);
        if (fd < 0) return -1;
        // THP forgets the pen model on restart even when the driver and
        // profile symlink still identify Pro. Restore it on the same stream
        // before forwarding any HID bytes, never on every pressure sample.
        if (!connectedType_ || (pid != typePeer_ && !sendType(fd, connectedType_))) {
            close(fd);
            return -1;
        }
        typePeer_ = pid;
        return fd;
    }
  public:
    bool setMode(int mode, int value) override {
        if (!panelOn()) return false;
        Fd fd(open("/dev/xiaomi-touch", O_RDWR | O_CLOEXEC));
        if (fd.value < 0 || ioctl(fd.value, 0x5403, nullptr) < 0 || !panelOn()) return false;
        TouchCommand command;
        command.mode = static_cast<uint16_t>(mode);
        command.data[0] = value;
        return ioctl(fd.value, 0xc2085400, &command) >= 0;
    }
    bool pressure(const uint8_t* report, size_t length) override {
        if (!report || length != 15 || report[0] != 5) return false;
        const bool reused = pressureFd_ >= 0;
        if (!reused) pressureFd_ = connectPressure();
        TouchCommand command;
        command.operation = 7;
        command.mode = 1088;
        command.count = static_cast<uint16_t>(length);
        for (size_t i = 0; i < length; ++i) command.data[i] = report[i];
        bool disconnectedBeforeWrite = false;
        bool exchanged = exchange(pressureFd_, command, &disconnectedBeforeWrite);
        // A THP restart can leave a cached stream pointing at the old server.
        // Retry only if the kernel accepted zero bytes on that stream.
        if (reused && disconnectedBeforeWrite) {
            close(pressureFd_);
            pressureFd_ = connectPressure();
            exchanged = exchange(pressureFd_, command);
        }
        const bool applied = exchanged && command.panel == 0
                && command.operation == 7 && command.mode == 1088 && command.count == 0;
        if (!applied && pressureFd_ >= 0) {
            close(pressureFd_); pressureFd_ = -1;
            // Never replay an uncertain packet after a partial write/ACK error.
        }
        return applied;
    }
};
}  // namespace
std::unique_ptr<PenHardware> makePosixPenHardware() { return std::make_unique<PosixPenHardware>(); }
}  // namespace sheng::stylus
