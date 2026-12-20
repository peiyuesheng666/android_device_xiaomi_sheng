#pragma once
#include <pthread.h>
#include <stdatomic.h>
#include <stdbool.h>
#include <stdint.h>

enum { BLOCK = 240, WORDS = BLOCK * 2, CAPACITY = 32 };
typedef struct {
  uint64_t seq;
  bool late;
  float pcm[WORDS];
} Packet;
typedef struct {
  atomic_uint head, tail;
  Packet slots[CAPACITY];
} Queue;
typedef struct {
  Queue requests, replies;
  atomic_bool stopping, ready, rearm;
  int wake;
  bool started;
  pthread_t thread;
} Transport;
int transport_start(Transport *t);
void transport_request_stop(Transport *t);
void transport_stop(Transport *t);
void transport_submit(Transport *t, uint64_t seq, const float *pcm, bool late);
bool transport_receive(Transport *t, uint64_t seq, float *pcm);