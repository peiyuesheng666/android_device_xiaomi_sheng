#include "transport.h"
#include <errno.h>
#include <hardware/audio_effect.h>
#include <math.h>
#include <pthread.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

static const effect_descriptor_t descriptor = {
    .type = {0x401142ee,0x2738,0x5125,0xa076,{0x02,0xe1,0x34,0x80,0x33,0x1a}},
    .uuid = {0x7aa3b182,0x1e54,0x5c1c,0xb614,{0xc4,0x2d,0xb4,0x6e,0x3a,0xa8}},
    .apiVersion = EFFECT_CONTROL_API_VERSION,
    .flags = EFFECT_FLAG_TYPE_INSERT | EFFECT_FLAG_DEVICE_IND |
             EFFECT_FLAG_NOT_ELIGIBLE_SUSPEND,
    .name = "sheng Histen HVS headphone music",
    .implementor = "sheng / Huawei Histen",
};

// Separate UUID preserves the output-mix insert ABI for existing clients.
static const effect_uuid_t device_uuid = {
    0xac973391,0xfe3b,0x4fda,0xa36d,{0x88,0xe7,0x69,0x49,0xd2,0xab}};
static atomic_uint next_grant = 1;

enum { MIN_DELAY = 4, HISTORY_BLOCKS = CAPACITY };
_Static_assert(__atomic_always_lock_free(sizeof(uint64_t), 0),
               "lock-free diagnostic counter required");
typedef struct {
  struct effect_interface_s *ops;
  pthread_mutex_t lock;
  effect_config_t config;
  _Atomic enum { IDLE, ACTIVE, DRAIN } state;
  bool eligible, post;
  atomic_uint grant, input_rms_bits, matched_blocks, callbacks;
  uint32_t device;
  Transport link;
  uint64_t block;
  size_t pos, remaining;
  bool wet_before, wet_now;
  size_t delay;
  bool audible_wet, partial_failed;
  _Atomic uint64_t wet_blocks;
  float history[HISTORY_BLOCKS][WORDS], ready[WORDS];
} Instance;

static void clear_audio(Instance *s) {
  atomic_store(&s->input_rms_bits, 0);
  atomic_store(&s->matched_blocks, 0);
  atomic_store(&s->callbacks, 0);
  s->pos = s->block = s->remaining = 0;
  s->wet_before = s->wet_now = false;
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
  // the existing 20 ms margin. Retain the high-water mark until reset.
  size_t blocks = (frames + BLOCK - 1) / BLOCK;
  if (s->state == ACTIVE && blocks >= MIN_DELAY) {
    size_t target = blocks + MIN_DELAY;
    if (target > HISTORY_BLOCKS)
      target = HISTORY_BLOCKS;
    if (target > s->delay)
      s->delay = target;
  }
  uint64_t completed = 0;
  while (frames) {
    if (!s->eligible || s->state == IDLE) {
      for (size_t i = 0; i < frames * 2; ++i)
        out[i] = add ? out[i] + in[i] : in[i];
      return completed;
    }
    float *slot = s->history[s->block % HISTORY_BLOCKS];
    if (!s->pos) {
      s->audible_wet = s->partial_failed = false;
      // Fallback after losing wet uses dry history at the same delay.
      uint64_t source = s->block - s->delay;
      memcpy(s->ready, s->history[source % HISTORY_BLOCKS], sizeof(s->ready));
      s->wet_before = s->wet_now;
      s->wet_now = s->block >= s->delay &&
                   transport_receive(&s->link, s->block - s->delay, s->ready);
      if (s->post && s->wet_now) atomic_fetch_add(&s->matched_blocks, 1);
    }
    size_t n = BLOCK - s->pos;
    if (n > frames)
      n = frames;
    if (s->state == DRAIN && n > s->remaining)
      n = s->remaining;
    if (s->state == ACTIVE)
      memcpy(slot + 2 * s->pos, in, n * 2 * sizeof(float));
    for (size_t i = 0; i < n * 2; ++i) {
      float sample = in[i];
      if (s->wet_now && s->wet_before) {
        sample = s->ready[2 * s->pos + i];
      } else if (s->wet_before != s->wet_now) {
        // On loss, fade from the time-aligned delayed dry slot. On
        // recovery, fade from current dry into the matching wet reply.
        float mix = (float)(s->pos + i / 2 + 1) / BLOCK;
        if (!s->wet_now)
          mix = 1.0f - mix;
        sample += (s->ready[2 * s->pos + i] - sample) * mix;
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
        transport_submit(&s->link, s->block, slot);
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
    else {
      if (s->post) {
        // Measure before render: the post-spatializer ports can alias.
        double energy = 0;
        for (size_t i = 0; i < frames * 2; ++i) {
          double sample = a.data.f32[i];
          energy += sample * sample;
        }
        float rms = (float)sqrt(energy / (frames * 2));
        uint32_t bits;
        memcpy(&bits, &rms, sizeof(bits));
        atomic_store_explicit(&s->input_rms_bits, bits, memory_order_relaxed);
        atomic_fetch_add_explicit(&s->callbacks, 1, memory_order_relaxed);
      }
      completed = render(s, a.data.f32, b.data.f32, frames);
    }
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

static int change_route(Instance *s, bool eligible, bool new_endpoint) {
  if (s->eligible == eligible && !(eligible && new_endpoint)) return 0;
  atomic_store(&s->grant, 0);
  transport_stop(&s->link);
  clear_audio(s);
  if (s->state == DRAIN) s->state = IDLE;
  int rc = eligible && s->state == ACTIVE ? transport_start(&s->link) : 0;
  s->eligible = eligible && !rc;
  if (s->post && s->eligible) {
    unsigned token;
    do { token = atomic_fetch_add(&next_grant, 1); } while (!token);
    atomic_store(&s->grant, token);
  }
  return rc;
}

static int control(Instance *s, uint32_t cmd, uint32_t size, void *data,
                   uint32_t *capacity, void *reply) {
  // Route classifier extension for generic AUDIO_DEVICE_OUT_BLUETOOTH_A2DP.
  // The caller must positively identify an A2DP headset from the active BT endpoint.
  if (cmd == EFFECT_CMD_SET_PARAM) {
    uint32_t words[5];
    if (!data || size != sizeof(words) || !capacity || !reply || *capacity < sizeof(int32_t))
      return -EINVAL;
    memcpy(words, data, sizeof(words));
    int32_t rc = -EINVAL;
    if (words[1] == 4 && words[2] == 4 && words[3] == 0x53485048u && words[4] <= 1)
      rc = s->device == AUDIO_DEVICE_OUT_BLUETOOTH_A2DP
          ? change_route(s, words[4] == 1, false) : -ENODEV;
    memcpy(reply, &rc, sizeof(rc));
    *capacity = sizeof(rc);
    return 0;
  }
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
    if (s->state == ACTIVE && s->eligible) {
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
    atomic_store(&s->grant, 0);
    s->device = 0;
    s->eligible = false;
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
    // SET_DEVICE does not identify a physical endpoint. Even the same mask
    // can announce another headset. Never carry its audio or DSP state over.
    s->device = mask;
    bool headphones = mask == AUDIO_DEVICE_OUT_BLUETOOTH_A2DP_HEADPHONES ||
                      mask == AUDIO_DEVICE_OUT_WIRED_HEADPHONE ||
                      mask == AUDIO_DEVICE_OUT_WIRED_HEADSET || mask == AUDIO_DEVICE_OUT_USB_HEADSET;
    rc = change_route(s, !s->post && headphones, true);
    break;
  }
  case EFFECT_CMD_ENABLE:
    if (s->state == ACTIVE) {
      rc = -ENOSYS;
      break;
    }
    transport_stop(&s->link);
    clear_audio(s);
    if (s->eligible)
      rc = transport_start(&s->link);
    s->state = rc ? IDLE : ACTIVE;
    break;
  case EFFECT_CMD_DISABLE:
    if (s->state != ACTIVE) {
      rc = -ENOSYS;
      break;
    }
    if (s->eligible && (s->pos || s->block)) {
      if (s->pos) {
        float *slot = s->history[s->block % HISTORY_BLOCKS];
        memset(slot + 2 * s->pos, 0, (BLOCK - s->pos) * 2 * sizeof(float));
        transport_submit(&s->link, s->block, slot);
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
static int device_snapshot(Instance *s, uint32_t words[7]) {
  words[0] = atomic_load(&s->grant);
  words[1] = atomic_load(&s->state) == ACTIVE && atomic_load(&s->link.ready);
  uint64_t wet = atomic_load(&s->wet_blocks);
  words[2] = (uint32_t)wet;
  words[3] = (uint32_t)(wet >> 32);
  words[4] = atomic_load(&s->input_rms_bits);
  words[5] = atomic_load(&s->matched_blocks);
  words[6] = atomic_load(&s->callbacks);
  if (words[0] != atomic_load(&s->grant)) return -EAGAIN;
  return 0;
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
  // DeviceEffectProxy can have no patch, or a replacement child with the
  // same Java id. Return the actual child grant and native observations together.
  if (key == 2 && s->post) {
    uint32_t words[7];
    if (header.vsize < sizeof(words) || *capacity < key_end + sizeof(words)) return -EINVAL;
    int rc = device_snapshot(s, words);
    if (rc) return rc;
    header.status = 0;
    header.vsize = sizeof(words);
    memcpy(reply, &header, sizeof(header));
    memcpy((char *)reply + sizeof(header), &key, sizeof(key));
    memcpy((char *)reply + key_end, words, sizeof(words));
    *capacity = key_end + sizeof(words);
    return 0;
  }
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
  if (cmd == EFFECT_CMD_DUMP && s->post) {
    int fd;
    if (!data || size != sizeof(fd)) return -EINVAL;
    memcpy(&fd, data, sizeof(fd));
    uint32_t words[7];
    int rc = device_snapshot(s, words);
    if (rc) return rc;
    float rms;
    memcpy(&rms, words + 4, sizeof(rms));
    if (capacity) *capacity = 0;
    return dprintf(fd, "HVS device grant=%u ready=%u wet=%llu inputRms=%.8g "
                   "matchedBlocks=%u callbacks=%u\n", words[0], words[1],
                   ((unsigned long long)words[3] << 32) | words[2], rms, words[5], words[6]) < 0
        ? -errno : 0;
  }
  if (cmd == EFFECT_CMD_GET_PARAM)
    return get_parameter(s, size, data, capacity, reply);
  pthread_mutex_lock(&s->lock);
  int rc = control(s, cmd, size, data, capacity, reply);
  pthread_mutex_unlock(&s->lock);
  return rc;
}
static int lookup(const effect_uuid_t *uuid, effect_descriptor_t *out) {
  if (!uuid || !out) return -EINVAL;
  if (!memcmp(uuid, &device_uuid, sizeof(*uuid))) {
    *out = descriptor;
    out->uuid = device_uuid;
    out->flags = (out->flags & ~EFFECT_FLAG_TYPE_MASK) | EFFECT_FLAG_TYPE_POST_PROC;
    strcpy(out->name, "sheng Histen HVS headphone device");
    return 0;
  }
  if (memcmp(uuid, &descriptor.uuid, sizeof(*uuid))) return -ENOENT;
  *out = descriptor;
  return 0;
}
static int describe(effect_handle_t h, effect_descriptor_t *out) {
  if (!h) return -EINVAL;
  return lookup(((Instance *)h)->post ? &device_uuid : &descriptor.uuid, out);
}
static struct effect_interface_s ops = {
    .process = process, .command = command, .get_descriptor = describe};
static int create(const effect_uuid_t *uuid, int32_t session, int32_t io,
                  effect_handle_t *handle) {
  (void)io;
  if (!handle)
    return -EINVAL;
  *handle = NULL;
  effect_descriptor_t ignored;
  int rc = lookup(uuid, &ignored);
  if (rc)
    return rc;
  bool post = !memcmp(uuid, &device_uuid, sizeof(*uuid));
  if (post && session != AUDIO_SESSION_DEVICE) return -EINVAL;
  Instance *s = calloc(1, sizeof(*s));
  if (!s)
    return -ENOMEM;
  rc = pthread_mutex_init(&s->lock, NULL);
  if (rc) {
    free(s);
    return -rc;
  }
  s->post = post;
  atomic_init(&s->grant, 0);
  atomic_init(&s->input_rms_bits, 0);
  atomic_init(&s->matched_blocks, 0);
  atomic_init(&s->callbacks, 0);
  defaults(s);
  atomic_init(&s->wet_blocks, 0);
  atomic_init(&s->state, IDLE);
  atomic_init(&s->link.ready, false);
  s->ops = &ops;
  *handle = &s->ops;
  return 0;
}
static int create_device(const effect_uuid_t *uuid, int32_t session, int32_t io,
                         int32_t device_id, effect_handle_t *handle) {
  // Software device children have no HAL device port. AudioFlinger matches
  // the patch address, then supplies the actual mask via SET_DEVICE.
  (void)device_id;
  if (!handle) return -EINVAL;
  *handle = NULL;
  if (session != AUDIO_SESSION_DEVICE || !uuid || memcmp(uuid, &device_uuid, sizeof(*uuid)))
    return -EINVAL;
  return create(uuid, session, io, handle);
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
    .version = EFFECT_LIBRARY_API_VERSION_3_1,
    .create_effect_3_1 = create_device,
    .name = "sheng Histen headphones",
    .implementor = "sheng",
    .create_effect = create,
    .release_effect = release,
    .get_descriptor = lookup,
};
