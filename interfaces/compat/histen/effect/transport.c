#include "transport.h"
#include "../direct/direct.h"
#include <dlfcn.h>
#include <errno.h>
extern int __android_log_print(int, const char *, const char *, ...);
#include <sys/resource.h>
#include <poll.h>
#include <stddef.h>
#include <string.h>
#include <sys/eventfd.h>
#include <sys/socket.h>
#include <sys/un.h>
#include <time.h>
#include <unistd.h>

_Static_assert(ATOMIC_INT_LOCK_FREE == 2 && ATOMIC_BOOL_LOCK_FREE == 2,
               "audio callback requires lock-free atomics");
enum { COLD_MS = 2500, HOT_MS = 50 };
static const struct sockaddr_un endpoint = {
    .sun_family = AF_UNIX, .sun_path = "/dev/socket/sheng_histen"};

// A single producer and a single consumer own opposite cursors of each ring.
static bool push(Queue *q, uint64_t seq, const float *pcm, bool late) {
  unsigned h = atomic_load_explicit(&q->head, memory_order_relaxed);
  if (h - atomic_load_explicit(&q->tail, memory_order_acquire) == CAPACITY)
    return false;
  Packet *p = &q->slots[h % CAPACITY];
  p->seq = seq; p->late = late;
  memcpy(p->pcm, pcm, sizeof(p->pcm));
  atomic_store_explicit(&q->head, h + 1, memory_order_release);
  return true;
}
static const Packet *front(Queue *q) {
  unsigned i = atomic_load_explicit(&q->tail, memory_order_relaxed);
  if (i == atomic_load_explicit(&q->head, memory_order_acquire))
    return NULL;
  return &q->slots[i % CAPACITY];
}
static void pop(Queue *q) {
  unsigned i = atomic_load_explicit(&q->tail, memory_order_relaxed);
  atomic_store_explicit(&q->tail, i + 1, memory_order_release);
}
static void wake_worker(Transport *t) {
  uint64_t one = 1;
  (void)write(t->wake, &one, sizeof(one));
}
void transport_submit(Transport *t, uint64_t seq, const float *pcm, bool late) {
  // A failed socket may resume once on a new playback event, never a timer.
  if (atomic_load_explicit(&t->rearm, memory_order_acquire) &&
      atomic_exchange_explicit(&t->rearm, false, memory_order_acq_rel))
    wake_worker(t);
  if (atomic_load_explicit(&t->ready, memory_order_acquire) &&
      push(&t->requests, seq, pcm, late))
    wake_worker(t);
}
bool transport_receive(Transport *t, uint64_t seq, float *pcm) {
  for (unsigned i = 0; i < CAPACITY; ++i) {
    const Packet *p = front(&t->replies);
    if (!p || p->seq > seq)
      break;
    bool match = p->seq == seq;
    if (match)
      memcpy(pcm, p->pcm, sizeof(p->pcm));
    pop(&t->replies);
    if (match)
      return true;
  }
  return false;
}
static int64_t millis(void) {
  struct timespec ts;
  clock_gettime(CLOCK_MONOTONIC, &ts);
  return (int64_t)ts.tv_sec * 1000 + ts.tv_nsec / 1000000;
}
// Socket operations and waits live exclusively on the worker. The eventfd
// interrupts both a stalled exchange and the retry delay when stopping.
static int wait_for(Transport *t, int fd, short events, int64_t deadline) {
  // With a connected but idle socket, a wake means new work and readable
  // socket data means EOF or an unsolicited reply (both invalidate framing).
  bool idle = fd >= 0 && events == 0;
  struct pollfd fds[] = {{t->wake, POLLIN, 0}, {fd, idle ? POLLIN : events, 0}};
  while (!atomic_load(&t->stopping)) {
    int64_t left = deadline ? deadline - millis() : -1;
    if (deadline && left <= 0)
      return 0;
    int rc = poll(fds, 2, (int)left);
    if (rc < 0 && errno == EINTR)
      continue;
    if (rc <= 0)
      return rc;
    if (idle && fds[1].revents)
      return -1;
    if (fds[0].revents) {
      uint64_t n;
      (void)read(t->wake, &n, sizeof(n));
      if (atomic_load(&t->stopping))
        break;
      if (fd == -1 || idle)
        return 1;
    }
    if (fds[1].revents & events)
      return 1;
    if (fds[1].revents)
      return -1;
  }
  return -1;
}
static int connect_peer(Transport *t, int64_t deadline) {
  int fd = socket(AF_UNIX, SOCK_STREAM | SOCK_NONBLOCK | SOCK_CLOEXEC, 0);
  if (fd < 0)
    return -1;
  if (connect(fd, (const struct sockaddr *)&endpoint, sizeof(endpoint)) == 0)
    return fd;
  if (errno == EINPROGRESS && wait_for(t, fd, POLLOUT, deadline) == 1) {
    int err = 0;
    socklen_t len = sizeof(err);
    if (!getsockopt(fd, SOL_SOCKET, SO_ERROR, &err, &len) && !err)
      return fd;
  }
  close(fd);
  return -1;
}
static bool transfer(Transport *t, int fd, void *data, bool send_data,
                     int64_t deadline) {
  char *p = data;
  size_t left = WORDS * sizeof(float);
  while (left && !atomic_load(&t->stopping) && millis() < deadline) {
    ssize_t n =
        send_data ? send(fd, p, left, MSG_NOSIGNAL) : recv(fd, p, left, 0);
    if (n > 0) {
      p += n;
      left -= n;
      continue;
    }
    if (n < 0 && errno == EINTR)
      continue;
    if (n < 0 && (errno == EAGAIN || errno == EWOULDBLOCK) &&
        wait_for(t, fd, send_data ? POLLOUT : POLLIN, deadline) == 1)
      continue;
    break;
  }
  return left == 0;
}
static bool exchange(Transport *t, int fd, Packet *p, int64_t deadline) {
  return transfer(t, fd, p->pcm, true, deadline) &&
         transfer(t, fd, p->pcm, false, deadline);
}
// Only the worker owns the library handle and renderer state. The presence of
// the adapter in the effect host's linker namespace opts this instance in.
_Static_assert(BLOCK == (int)SHENG_HISTEN_BLOCK && WORDS == BLOCK * SHENG_HISTEN_CHANNELS,
               "direct PCM contract");
typedef struct {
  void *library;
  struct sheng_histen_direct *instance;
  __typeof__(&sheng_histen_direct_process) process;
  __typeof__(&sheng_histen_direct_close) close;
} Direct;

static void direct_close(Direct *d) {
  if (d->instance)
    d->close(d->instance);
  if (d->library)
    dlclose(d->library);
  *d = (Direct){0};
}

static bool direct_open(Direct *d) {
  d->library = dlopen("libsheng_histen_direct.so", RTLD_NOW | RTLD_LOCAL);
  if (!d->library)
    return false;
  __typeof__(&sheng_histen_direct_open) open = dlsym(d->library, "sheng_histen_direct_open");
  d->process = dlsym(d->library, "sheng_histen_direct_process");
  d->close = dlsym(d->library, "sheng_histen_direct_close");
  if (open && d->process && d->close && !open(&d->instance) && d->instance)
    return true;
  direct_close(d);
  return false;
}

static bool render(Transport *t, Direct *d, int fd, Packet *p, int64_t deadline) {
  if (d->instance)
    return d->process(d->instance, p->pcm, p->pcm) == 0;
  return fd >= 0 && exchange(t, fd, p, deadline);
}
static void *worker(void *arg) {
  Transport *t = arg;
  // Keep the renderer below mixer priority. Never modify the binder pool.
  pthread_setname_np(pthread_self(), "ShengPCM1273");
  if (getpriority(PRIO_PROCESS, 0) > -16)
    (void)setpriority(PRIO_PROCESS, 0, -16);
  bool try_direct = true;
  bool resumed = false, late = false;
  uint64_t start = 0; unsigned events = 0;
  while (!atomic_load(&t->stopping)) {
    Direct d = {0};
    try_direct = try_direct && direct_open(&d);
    int64_t deadline = millis() + COLD_MS;
    int fd = try_direct ? -1 : connect_peer(t, deadline);
    Packet p = {0}; // One ordinary silent PCM block primes the new renderer.
    bool healthy = render(t, &d, fd, &p, deadline);
    if (healthy) {
      while (front(&t->requests))
        pop(&t->requests);
      atomic_store(&t->ready, true);
      bool first = true;
      uint64_t next = 0;
      while (!atomic_load(&t->stopping)) {
        const Packet *head = front(&t->requests);
        if (!head) {
          if (wait_for(t, fd, 0, 0) < 0)
            break;
          continue;
        }
        p = *head;
        pop(&t->requests);
        if (!first && next != p.seq)
          break;
        first = false;
        next = p.seq + 1;
        healthy = render(t, &d, fd, &p, millis() + HOT_MS);
        if (!healthy)
          break;
        push(&t->replies, p.seq, p.pcm, false);
        if (late != p.late) {
          late = p.late;
          if (late) start = p.seq;
          if (events < 48) {
            ++events;
            __android_log_print(4,"ShengPCM1273","%s block=%llu gap_ms=%llu",late?"late":"restored",(unsigned long long)p.seq,(unsigned long long)(late?0:(p.seq-start)*5));
          }
        }
      }
    }
    atomic_store(&t->ready, false);
    if (d.library) {
      direct_close(&d);
      // A sequence gap needs a fresh renderer. An ABI error switches this
      // worker to the existing socket backend until the next activation.
      if (!healthy)
        try_direct = false;
      continue;
    }
    if (fd >= 0)
      close(fd);
    if (resumed || atomic_load(&t->stopping)) break;
    resumed = true;
    atomic_store(&t->rearm, true);
    while (atomic_load(&t->rearm) && !atomic_load(&t->stopping)) {
      if (wait_for(t, -1, 0, 0) < 0) return NULL;
    }
  }
  return NULL;
}
int transport_start(Transport *t) {
  atomic_init(&t->requests.head, 0);
  atomic_init(&t->requests.tail, 0);
  atomic_init(&t->replies.head, 0);
  atomic_init(&t->replies.tail, 0);
  atomic_init(&t->stopping, false);
  atomic_init(&t->rearm, false);
  atomic_store(&t->ready, false);
  t->wake = eventfd(0, EFD_NONBLOCK | EFD_CLOEXEC);
  if (t->wake < 0)
    return -errno;
  int rc = pthread_create(&t->thread, NULL, worker, t);
  if (rc) {
    close(t->wake);
    return -rc;
  }
  t->started = true;
  return 0;
}
void transport_request_stop(Transport *t) {
  if (t->started) {
    atomic_store(&t->stopping, true);
    wake_worker(t);
  }
}
void transport_stop(Transport *t) {
  if (!t->started)
    return;
  transport_request_stop(t);
  pthread_join(t->thread, NULL);
  close(t->wake);
  t->started = false;
}