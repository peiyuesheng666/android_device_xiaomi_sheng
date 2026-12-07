/* Stock objects are fixtures. Stock packet construction and product TKV encoding execute. */
#include <assert.h>
#include <errno.h>
#include <stdint.h>
#include <stdio.h>
#include <string.h>

struct stream {
    void *vtable;
    char pad1[0x40 - sizeof(void *)];
    void *session;
    char pad2[0xe8 - 0x48];
    uint32_t state;
    char pad3[0x108 - 0xec];
    uint32_t *attributes;
};
extern char stock_pcm_vtable[], stock_session_vtable[];
extern int stock_set(struct stream *, uint32_t, const unsigned char *);
extern void stock_start_reload(struct stream *);
extern int session_tkv(void *, struct stream *, const uint32_t *);
static unsigned char manager[0x4ca];
void *manager_ptr = manager;
static unsigned char *const pending = manager + 0x4c9;
static void *stock_session = stock_session_vtable;
static int mixer_status, writes;
static uint32_t requested_value;
static void *get_control(void *session, const char *name, int *fe, int direction) {
    assert(session && fe && strcmp(name, "setParamTag") == 0);
    assert(direction == 1 || direction == 2);
    return (void *)(uintptr_t)direction;
}
int mixer_write(void *control, const uint32_t *words, size_t size) {
    const uint32_t expected[] = {0xc0001018, 1, 0xfc000000, requested_value};
    assert(size == sizeof(expected) && memcmp(words, expected, size) == 0);
    writes++;
    printf("  mixer direction=%zu tag=%08x count=%u key=%08x value=%u rc=%d\n",
           (size_t)control, words[0], words[1], words[2], words[3], mixer_status);
    return mixer_status;
}
int capture_packet(void *session, struct stream *s, unsigned type, const uint32_t *effect) {
    /* At the stock virtual call x3 has already advanced past the size prefix. */
    const uint32_t expected[] = {28, 1, 0xc0001018, 16, 1, 0, 0xfc000000, requested_value};
    assert(session == s->session && type == 1);
    assert(memcmp(effect - 1, expected, sizeof(expected)) == 0);
    void *table[31] = {[30] = get_control};
    void **product_session = table;
    return session_tkv(&product_session, s, effect);
}
static int update(struct stream *s) {
    const unsigned char event = 1;
    return stock_set(s, 0xff000005, &event);
}
int main(void) {
    uint32_t deep = 2, generic = 8;
    struct stream a = {.vtable = stock_pcm_vtable, .session = &stock_session,
                       .state = 1, .attributes = &deep};
    struct stream b = a;
    *pending = requested_value = 1;
    puts("two active PCM handlers, shared request");
    assert(update(&a) == 0 && !*pending && writes == 1);
    requested_value = 0;
    assert(update(&b) == 0 && !*pending && writes == 2);

    puts("reload fails, then is consumed at an eligible start");
    *pending = requested_value = 1;
    mixer_status = -EIO;
    assert(update(&a) == -EIO && *pending == 1 && writes == 4);
    a.attributes = &generic;
    stock_start_reload(&a);
    assert(*pending == 1 && writes == 4);
    a.attributes = &deep;
    stock_start_reload(&a);
    assert(*pending == 1 && writes == 6);
    mixer_status = 0;
    stock_start_reload(&a);
    assert(!*pending && writes == 7);
    stock_start_reload(&a);
    assert(!*pending && writes == 7);
    puts("PASS");
}
