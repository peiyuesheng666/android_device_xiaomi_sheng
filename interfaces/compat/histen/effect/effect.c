#include "transport.h"
#include <errno.h>
#include <hardware/audio_effect.h>
#include <math.h>
#include <pthread.h>
#include <stdlib.h>
#include <string.h>

static const effect_descriptor_t descriptor = {
    .type = {0x5e59b162,
             0xce5e,
             0x4420,
             0xb601,
             {0xd5, 0x3d, 0xf8, 0xdc, 0x3a, 0x90}},
    .uuid = {0x20cc2639,
             0xf52a,
             0x44e0,
             0x916b,
             {0x7b, 0xee, 0xad, 0x83, 0x9d, 0x54}},
    .apiVersion = EFFECT_CONTROL_API_VERSION,
    .flags = EFFECT_FLAG_TYPE_INSERT | EFFECT_FLAG_DEVICE_IND |
             EFFECT_FLAG_NOT_ELIGIBLE_SUSPEND,
    .name = "sheng Histen speaker music",
    .implementor = "sheng / Huawei Histen",
};

enum { MIN_DELAY = 4, HISTORY_BLOCKS = CAPACITY };
_Static_assert(__atomic_always_lock_free(sizeof(uint64_t), 0),
               "lock-free diagnostic counter required");
typedef struct {
  struct effect_interface_s *ops;
  pthread_mutex_t lock;
  effect_config_t config;
  _Atomic enum { IDLE, ACTIVE, DRAIN } state;
  uint32_t mix_device;
  Transport link;
  uint64_t block;
  size_t pos, remaining;
  bool wet_before, wet_now, aligned;
  float dry[WORDS];
  size_t delay;
  bool audible_wet, partial_failed;
  _Atomic uint64_t wet_blocks;
  float history[HISTORY_BLOCKS][WORDS], ready[WORDS];
} Instance;

static void clear_audio(Instance *s) {
  s->pos = s->block = s->remaining = 0;
  s->aligned = s->wet_before = s->wet_now = false;
  s->delay = MIN_DELAY;
  s->audible_wet = s->partial_failed = false;
  atomic_store_explicit(&s->wet_blocks, 0, memory_order_relaxed);
  memset(s->history, 0, sizeof(s->history));
}

// Each delayed slot contains the exact dry input for its sequence. Only a
// complete, matching reply can replace it, and only at a block boundary.
static uint64_t render(Instance *s, const float *in, float *out,
                       size_t frames) {
  const bool add =
      s->config.outputCfg.accessMode == EFFECT_BUFFER_ACCESS_ACCUMULATE;
  // Give the worker a complete mixer period to process a large batch, plus
  // 10 ms margin at 40 ms mixer periods; keep short periods unchanged.
  size_t blocks = (frames + BLOCK - 1) / BLOCK;
  if (s->state == ACTIVE && blocks >= MIN_DELAY) {
    size_t target = blocks + (blocks == 8 ? 2 : MIN_DELAY);
    if (target > HISTORY_BLOCKS)
      target = HISTORY_BLOCKS;
    if (target > s->delay)
      s->delay = target;
  }
  uint64_t completed = 0;
  while (frames) {
    if (!s->mix_device || s->state == IDLE) {
      for (size_t i = 0; i < frames * 2; ++i)
        out[i] = add ? out[i] + in[i] : in[i];
      return completed;
    }
    float *slot = s->history[s->block % HISTORY_BLOCKS];
    if (!s->pos) {
      s->audible_wet = s->partial_failed = false;
      // Fallback after losing wet uses dry history at the same delay.
      uint64_t source = s->block - s->delay;
      memcpy(s->dry, s->history[source % HISTORY_BLOCKS], sizeof(s->dry));
      if (s->wet_now) s->aligned = true;
      s->wet_before = s->wet_now;
      s->wet_now = s->block >= s->delay &&
                   transport_receive(&s->link, s->block - s->delay, s->ready);
    }
    size_t n = BLOCK - s->pos;
    if (n > frames)
      n = frames;
    if (s->state == DRAIN && n > s->remaining)
      n = s->remaining;
    if (s->state == ACTIVE)
      memcpy(slot + 2 * s->pos, in, n * 2 * sizeof(float));
    // After first wet output never skip/replay 50 ms on a late reply.
    // Copy dry samples before overwriting a history slot at capacity.
    for (size_t i = 0; i < n * 2; ++i) {
      size_t idx = 2 * s->pos + i;
      float sample = s->aligned ? s->dry[idx] : in[i];
      if (s->wet_now) {
        if (s->wet_before) sample = s->ready[idx];
        else sample += (s->ready[idx] - sample) * ((float)(s->pos + i/2 + 1) / BLOCK);
      }
      out[i] = add ? out[i] + sample : sample;
      if (s->wet_now && !s->audible_wet) {
        float wet = s->ready[2 * s->pos + i];
        if (!s->wet_before)
          wet *= (float)(s->pos + i / 2 + 1) / BLOCK;
        // -100 dBFS rejects the stock renderer's residual on digital silence.
        const float floor = 1.0e-5f;
        s->audible_wet = isfinite(wet) && fabsf(wet) >= floor &&
                         isfinite(out[i]) && fabsf(out[i]) >= floor;
      }
    }
    s->pos += n;
    if (s->pos == BLOCK) {
      if (s->audible_wet && !s->partial_failed)
        ++completed;
      if (s->state == ACTIVE)
        transport_submit(&s->link, s->block, slot, s->aligned && !s->wet_now);
      ++s->block;
      s->pos = 0;
    }
    if (s->state == DRAIN && !(s->remaining -= n)) {
      s->state = IDLE;
      transport_request_stop(&s->link);
    }
    frames -= n;
    in += 2 * n;
    out += 2 * n;
  }
  return completed;
}
static void defaults(Instance *s) {
  buffer_config_t port = {.samplingRate = 48000,
                          .channels = AUDIO_CHANNEL_OUT_STEREO,
                          .format = AUDIO_FORMAT_PCM_FLOAT,
                          .accessMode = EFFECT_BUFFER_ACCESS_READ,
                          .mask = EFFECT_CONFIG_ALL};
  s->config.inputCfg = port;
  port.accessMode = EFFECT_BUFFER_ACCESS_ACCUMULATE;
  s->config.outputCfg = port;
}

static int configure_port(buffer_config_t *base, const buffer_config_t *p,
                          bool output) {
  if (p->mask & ~EFFECT_CONFIG_ALL)
    return -EINVAL;
  if ((p->mask & EFFECT_CONFIG_CHANNELS) &&
      p->channels != AUDIO_CHANNEL_OUT_STEREO)
    return -EINVAL;
  if (p->mask & EFFECT_CONFIG_FORMAT) {
    if (p->format != AUDIO_FORMAT_PCM_FLOAT)
      return -EINVAL;
    base->format = p->format;
  }
  if ((p->mask & EFFECT_CONFIG_SMP_RATE) && p->samplingRate != 48000)
    return -EINVAL;
  if (p->mask & EFFECT_CONFIG_ACC_MODE) {
    if (output ? (p->accessMode != EFFECT_BUFFER_ACCESS_WRITE &&
                  p->accessMode != EFFECT_BUFFER_ACCESS_ACCUMULATE)
               : p->accessMode != EFFECT_BUFFER_ACCESS_READ)
      return -EINVAL;
    base->accessMode = p->accessMode;
  }
  if (p->mask & EFFECT_CONFIG_BUFFER) {
    if (p->buffer.frameCount > PTRDIFF_MAX / (2 * sizeof(float)) ||
        (uintptr_t)p->buffer.raw % _Alignof(float))
      return -EINVAL;
    base->buffer = p->buffer;
  }
  if (!!p->bufferProvider.getBuffer != !!p->bufferProvider.releaseBuffer)
    return -EINVAL;
  base->bufferProvider = p->bufferProvider;
  return 0;
}

typedef struct {
  audio_buffer_t data;
  const buffer_provider_t *owner;
} Lease;
static int acquire(Lease *b, const audio_buffer_t *arg,
                   const buffer_config_t *cfg, size_t hint) {
  if (arg)
    b->data = *arg;
  else if (cfg->buffer.raw)
    b->data = cfg->buffer;
  else if (cfg->bufferProvider.getBuffer) {
    b->data.frameCount = hint ? hint : cfg->buffer.frameCount;
    int rc =
        cfg->bufferProvider.getBuffer(cfg->bufferProvider.cookie, &b->data);
    if (rc)
      return rc;
    b->owner = &cfg->bufferProvider;
  } else
    return -EINVAL;
  if (!b->data.raw || !b->data.frameCount ||
      b->data.frameCount > PTRDIFF_MAX / 8 ||
      (uintptr_t)b->data.raw % _Alignof(float))
    return -EINVAL;
  return 0;
}
static int put(Lease *b) {
  return b->owner ? b->owner->releaseBuffer(b->owner->cookie, &b->data) : 0;
}
static int process(effect_handle_t h, audio_buffer_t *in, audio_buffer_t *out) {
  if (!h)
    return -EINVAL;
  Instance *s = (Instance *)h;
  if (pthread_mutex_trylock(&s->lock))
    return -EAGAIN;
  int rc = 0;
  if (s->state == IDLE)
    rc = -ENODATA;
  uint64_t completed = 0;
  Lease a = {0}, b = {0};
  if (!rc)
    rc = acquire(&a, in, &s->config.inputCfg,
                 out ? out->frameCount : s->config.outputCfg.buffer.frameCount);
  if (!rc)
    rc = acquire(&b, out, &s->config.outputCfg, a.data.frameCount);
  if (!rc) {
    uintptr_t x = (uintptr_t)a.data.raw, y = (uintptr_t)b.data.raw;
    size_t frames = a.data.frameCount;

    if (frames != b.data.frameCount ||
        (x != y && (x > y ? x - y : y - x) < frames * 8))
      rc = -EINVAL;
    else
      completed = render(s, a.data.f32, b.data.f32, frames);
  }
  // An invalid descriptor or failed peer acquisition consumed neither port.
  if (rc)
    a.data.frameCount = b.data.frameCount = 0;
  int release_out = put(&b);
  int release_in = put(&a);
  if (!rc && (release_in || release_out)) {
    rc = release_out ? release_out : release_in;
    if (s->pos)
      s->partial_failed = true;
  } else if (completed) {
    // Process and lifecycle commands serialize writers. Readers only load.
    uint64_t old = atomic_load_explicit(&s->wet_blocks, memory_order_relaxed);
    uint64_t next = completed > UINT64_MAX - old ? UINT64_MAX : old + completed;
    atomic_store_explicit(&s->wet_blocks, next, memory_order_relaxed);
  }
  pthread_mutex_unlock(&s->lock);
  return rc;
}

static int control(Instance *s, uint32_t cmd, uint32_t size, void *data,
                   uint32_t *capacity, void *reply) {
  if (cmd == EFFECT_CMD_GET_CONFIG) {
    if (size || !reply || !capacity || *capacity < sizeof(s->config))
      return -EINVAL;
    memcpy(reply, &s->config, sizeof(s->config));
    *capacity = sizeof(s->config);
    return 0;
  }
  if (cmd == EFFECT_CMD_RESET) {
    if (size)
      return -EINVAL;
    transport_stop(&s->link);
    clear_audio(s);
    if (capacity)
      *capacity = 0;
    if (s->state == ACTIVE && s->mix_device) {
      int rc = transport_start(&s->link);
      if (rc)
        s->state = IDLE;
      return rc;
    }
    if (s->state == DRAIN)
      s->state = IDLE;
    return 0;
  }
  if (cmd != EFFECT_CMD_INIT && cmd != EFFECT_CMD_ENABLE &&
      cmd != EFFECT_CMD_DISABLE && cmd != EFFECT_CMD_SET_CONFIG &&
      cmd != EFFECT_CMD_SET_DEVICE)
    return -EINVAL;
  size_t want = cmd == EFFECT_CMD_SET_CONFIG   ? sizeof(effect_config_t)
                : cmd == EFFECT_CMD_SET_DEVICE ? sizeof(uint32_t)
                                               : 0;
  if (size != want || (size && !data))
    return -EINVAL;
  bool status_reply = capacity && reply && *capacity >= sizeof(int32_t);
  if (!status_reply && cmd != EFFECT_CMD_SET_DEVICE)
    return -EINVAL;
  int32_t rc = 0;
  switch (cmd) {
  case EFFECT_CMD_INIT:
    transport_stop(&s->link);
    clear_audio(s);
    defaults(s);
    s->state = IDLE;
    break;
  case EFFECT_CMD_SET_CONFIG: {
    effect_config_t next = s->config, req;
    memcpy(&req, data, sizeof(req));
    // AudioFlinger may renegotiate this effect after ENABLE. Parse into a
    // private copy, validate both ports, then atomically publish while holding
    // the command mutex. A compatible live update leaves renderer/history intact.
    rc = configure_port(&next.inputCfg, &req.inputCfg, false);
    if (!rc)
      rc = configure_port(&next.outputCfg, &req.outputCfg, true);
    if (!rc)
      s->config = next;
    break;
  }
  case EFFECT_CMD_SET_DEVICE: {
    uint32_t mask;
    memcpy(&mask, data, sizeof(mask));
    // Reset processing history when moving between local and captured PCM.
    if (mask != AUDIO_DEVICE_OUT_SPEAKER && mask != AUDIO_DEVICE_OUT_SPEAKER_SAFE &&
        mask != AUDIO_DEVICE_OUT_REMOTE_SUBMIX && mask != AUDIO_DEVICE_OUT_AUX_DIGITAL &&
        mask != (AUDIO_DEVICE_OUT_SPEAKER | AUDIO_DEVICE_OUT_REMOTE_SUBMIX))
      mask = 0;
    if (mask == s->mix_device)
      break;
    transport_stop(&s->link);
    clear_audio(s);
    if (s->state == DRAIN)
      s->state = IDLE;
    if (s->state == ACTIVE && mask)
      rc = transport_start(&s->link);
    s->mix_device = rc ? 0 : mask;
    break;
  }
  case EFFECT_CMD_ENABLE:
    if (s->state == ACTIVE) {
      rc = -ENOSYS;
      break;
    }
    transport_stop(&s->link);
    clear_audio(s);
    if (s->mix_device)
      rc = transport_start(&s->link);
    s->state = rc ? IDLE : ACTIVE;
    break;
  case EFFECT_CMD_DISABLE:
    if (s->state != ACTIVE) {
      rc = -ENOSYS;
      break;
    }
    if (s->mix_device && (s->pos || s->block)) {
      if (s->pos) {
        float *slot = s->history[s->block % HISTORY_BLOCKS];
        memset(slot + 2 * s->pos, 0, (BLOCK - s->pos) * 2 * sizeof(float));
        transport_submit(&s->link, s->block, slot, s->aligned && !s->wet_now);
      }
      s->remaining = BLOCK * s->delay;
      s->state = DRAIN;
    } else {
      transport_stop(&s->link);
      s->state = IDLE;
    }
    break;
  }
  if (status_reply) {
    memcpy(reply, &rc, sizeof(rc));
    *capacity = sizeof(rc);
  } else if (capacity)
    *capacity = 0;
  return status_reply ? 0 : rc;
}
// Key 0 is an int32 readiness snapshot of this instance. Keep UI polling off
// the control mutex, since the real-time process callback only tries that lock.
static int get_parameter(Instance *s, uint32_t size, const void *data,
                         uint32_t *capacity, void *reply) {
  effect_param_t header;
  const uint32_t key_end = sizeof(header) + sizeof(uint32_t);
  const uint32_t reply_bytes = key_end + sizeof(int32_t);
  if (!data || !capacity || !reply || size < key_end || *capacity < reply_bytes)
    return -EINVAL;
  memcpy(&header, data, sizeof(header));
  // AudioEffect sends just the key; the HIDL wrapper also reserves value space.
  if (header.psize != sizeof(uint32_t) || header.vsize < sizeof(int32_t) ||
      header.vsize > EFFECT_PARAM_SIZE_MAX - key_end ||
      (size != key_end && size != key_end + header.vsize))
    return -EINVAL;
  uint32_t key;
  memcpy(&key, (const char *)data + sizeof(header), sizeof(key));
  const uint32_t count_bytes = 2 * sizeof(uint32_t);
  if (key == 1 &&
      (header.vsize < count_bytes || *capacity < key_end + count_bytes))
    return -EINVAL;
  header.status = key <= 1 ? 0 : -EINVAL;
  header.vsize = key == 1 ? count_bytes : key == 0 ? sizeof(int32_t) : 0;
  memcpy(reply, &header, sizeof(header));
  memcpy((char *)reply + sizeof(header), &key, sizeof(key));
  if (key == 0) {
    int32_t value =
        atomic_load(&s->state) == ACTIVE && atomic_load(&s->link.ready);
    memcpy((char *)reply + key_end, &value, sizeof(value));
  }
  if (key == 1) {
    uint64_t n = atomic_load_explicit(&s->wet_blocks, memory_order_relaxed);
    uint32_t words[] = {(uint32_t)n, (uint32_t)(n >> 32)};
    memcpy((char *)reply + key_end, words, sizeof(words));
  }
  *capacity = key_end + header.vsize;
  return 0;
}
static int command(effect_handle_t h, uint32_t cmd, uint32_t size, void *data,
                   uint32_t *capacity, void *reply) {
  if (!h)
    return -EINVAL;
  Instance *s = (Instance *)h;
  if (cmd == EFFECT_CMD_GET_PARAM)
    return get_parameter(s, size, data, capacity, reply);
  pthread_mutex_lock(&s->lock);
  int rc = control(s, cmd, size, data, capacity, reply);
  pthread_mutex_unlock(&s->lock);
  return rc;
}
static int describe(effect_handle_t h, effect_descriptor_t *out) {
  if (!h || !out)
    return -EINVAL;
  *out = descriptor;
  return 0;
}
static struct effect_interface_s ops = {
    .process = process, .command = command, .get_descriptor = describe};
static int lookup(const effect_uuid_t *uuid, effect_descriptor_t *out) {
  if (!uuid || !out)
    return -EINVAL;
  if (memcmp(uuid, &descriptor.uuid, sizeof(*uuid)))
    return -ENOENT;
  *out = descriptor;
  return 0;
}
static int create(const effect_uuid_t *uuid, int32_t session, int32_t io,
                  effect_handle_t *handle) {
  (void)session;
  (void)io;
  if (!handle)
    return -EINVAL;
  *handle = NULL;
  effect_descriptor_t ignored;
  int rc = lookup(uuid, &ignored);
  if (rc)
    return rc;
  Instance *s = calloc(1, sizeof(*s));
  if (!s)
    return -ENOMEM;
  rc = pthread_mutex_init(&s->lock, NULL);
  if (rc) {
    free(s);
    return -rc;
  }
  defaults(s);
  atomic_init(&s->wet_blocks, 0);
  atomic_init(&s->state, IDLE);
  atomic_init(&s->link.ready, false);
  s->ops = &ops;
  *handle = &s->ops;
  return 0;
}
static int release(effect_handle_t h) {
  if (!h)
    return -EINVAL;
  // The factory has quiesced process/command before releasing this handle.
  Instance *s = (Instance *)h;
  transport_stop(&s->link);
  pthread_mutex_destroy(&s->lock);
  free(s);
  return 0;
}
__attribute__((visibility(
    "default"))) audio_effect_library_t AUDIO_EFFECT_LIBRARY_INFO_SYM = {
    .tag = AUDIO_EFFECT_LIBRARY_TAG,
    .version = EFFECT_LIBRARY_API_VERSION_3_0,
    .name = "sheng Histen speaker",
    .implementor = "sheng",
    .create_effect = create,
    .release_effect = release,
    .get_descriptor = lookup,
};
