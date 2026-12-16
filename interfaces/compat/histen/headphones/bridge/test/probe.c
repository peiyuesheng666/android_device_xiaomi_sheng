/* Android legacy-effect client, exercised under the public Bionic linker. */
#include <assert.h>
#include <dlfcn.h>
#include <errno.h>
#include <hardware/audio_effect.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include <unistd.h>

static const effect_uuid_t uuid = {0x7aa3b182,0x1e54,0x5c1c,0xb614,{0xc4,0x2d,0xb4,0x6e,0x3a,0xa8}};
static int cmd(effect_handle_t h, unsigned op, unsigned n, void *p) {
    int32_t rc = -1234;
    uint32_t size = sizeof(rc);
    assert(!(*h)->command(h, op, n, p, &size, &rc) && size == sizeof(rc));
    return rc;
}
static void route(effect_handle_t h, uint32_t device) {
    assert(!(*h)->command(h, EFFECT_CMD_SET_DEVICE, sizeof(device), &device, NULL, NULL));
}
static int classify(effect_handle_t h, unsigned v) {
    uint32_t p[] = {0,4,4,0x53485048,v};
    return cmd(h, EFFECT_CMD_SET_PARAM, sizeof(p), p);
}
static unsigned query(effect_handle_t h, uint32_t key) {
    uint32_t req[] = {0,4,key ? 8 : 4,key}, reply[6], size = sizeof(reply);
    assert(!(*h)->command(h, EFFECT_CMD_GET_PARAM, sizeof(req), req, &size, reply));
    assert(!reply[0]); return reply[4];
}
static int64_t ns(void) {
    struct timespec t; clock_gettime(CLOCK_MONOTONIC, &t);
    return (int64_t)t.tv_sec * 1000000000LL + t.tv_nsec;
}
static void dry(effect_handle_t h) {
    float in[246], out[246];
    for (size_t i=0;i<246;i++) in[i]=(float)i/500.f;
    audio_buffer_t src={123,{.f32=in}}, dst={123,{.f32=out}};
    for (int i=0;i<12;i++) {
        assert(!(*h)->process(h,&src,&dst)); assert(!memcmp(in,out,sizeof(in)));
    }
    assert(!query(h,0) && !query(h,1));
}
int main(int argc, char **argv) {
    assert(argc==3 || argc==4);
    int frames=atoi(argv[2]); assert(frames>0 && frames<=1920);
    void *dso=dlopen(argc == 4 ? argv[3] : "/effect.so",RTLD_NOW); assert(dso);
    audio_effect_library_t *lib=dlsym(dso,"AELI"); assert(lib);
    effect_descriptor_t desc; assert(!lib->get_descriptor(&uuid,&desc));
    assert(desc.type.timeLow==0x401142ee && (desc.flags&EFFECT_FLAG_DEVICE_IND));
    int post = !strcmp(argv[1], "post");
    effect_handle_t h;
    if (post) {
        const effect_uuid_t device = {0xac973391,0xfe3b,0x4fda,0xa36d,{0x88,0xe7,0x69,0x49,0xd2,0xab}};
        assert(lib->version >= EFFECT_LIBRARY_API_VERSION_3_1 && lib->create_effect_3_1);
        assert(!lib->get_descriptor(&device,&desc));
        assert((desc.flags & EFFECT_FLAG_TYPE_MASK) == EFFECT_FLAG_TYPE_POST_PROC);
        assert(lib->create_effect_3_1(&device,0,85,0,&h)==-EINVAL);
        assert(!lib->create_effect_3_1(&device,AUDIO_SESSION_DEVICE,85,0,&h));
        assert(!(*h)->get_descriptor(h,&desc) && !memcmp(&desc.uuid,&device,sizeof(device)));
    } else assert(!lib->create_effect(&uuid,11,2,&h));
    assert(!cmd(h,EFFECT_CMD_INIT,0,NULL));
    effect_config_t cfg={0}; uint32_t cap=sizeof(cfg);
    assert(!(*h)->command(h,EFFECT_CMD_GET_CONFIG,0,NULL,&cap,&cfg));
    cfg.outputCfg.accessMode=EFFECT_BUFFER_ACCESS_WRITE;
    assert(!cmd(h,EFFECT_CMD_SET_CONFIG,sizeof(cfg),&cfg));
    cfg.inputCfg.samplingRate=44100;
    assert(cmd(h,EFFECT_CMD_SET_CONFIG,sizeof(cfg),&cfg)==-EINVAL);
    assert(!cmd(h,EFFECT_CMD_ENABLE,0,NULL));
    uint32_t denied[]={0,AUDIO_DEVICE_OUT_SPEAKER,AUDIO_DEVICE_OUT_BLUETOOTH_A2DP_SPEAKER,
       AUDIO_DEVICE_OUT_USB_DEVICE,AUDIO_DEVICE_OUT_REMOTE_SUBMIX,AUDIO_DEVICE_OUT_BLE_HEADSET,
       AUDIO_DEVICE_OUT_SPEAKER|AUDIO_DEVICE_OUT_BLUETOOTH_A2DP_HEADPHONES};
    for(size_t i=0;i<sizeof(denied)/sizeof(denied[0]);i++) {
        route(h,denied[i]); assert(classify(h,1)==-ENODEV); dry(h);
    }
    route(h,AUDIO_DEVICE_OUT_BLUETOOTH_A2DP); dry(h);
    if (post || !strcmp(argv[1],"generic")) assert(!classify(h,1));
    else if (!strcmp(argv[1],"wired")) route(h,AUDIO_DEVICE_OUT_WIRED_HEADPHONE);
    else if (!strcmp(argv[1],"usb")) route(h,AUDIO_DEVICE_OUT_USB_HEADSET);
    else route(h,AUDIO_DEVICE_OUT_BLUETOOTH_A2DP_HEADPHONES);
    if (!strcmp(argv[1],"absent")) {usleep(120000); dry(h);}
    else {
        int64_t deadline=ns()+5000000000LL;
        while(!query(h,0)) {assert(ns()<deadline); usleep(1000);}
        float pcm[3840], out[3840]; size_t words=(size_t)frames*2;
        audio_buffer_t a={(size_t)frames,{.f32=pcm}}, b={(size_t)frames,{.f32=out}};
        unsigned calls=0; int64_t max=0, interval=(int64_t)frames*1000000000LL/48000;
        // 1x models the real mixer. Slower pacing checks sample correctness
        // under emulation independently of target timing.
        const char *pace = getenv("HVS_TEST_PACE");
        if (pace) {
            assert(!strcmp(pace,"1") || !strcmp(pace,"4"));
            interval *= atoi(pace);
        }
        int64_t tick=ns();
        while(fread(pcm,sizeof(float),words,stdin)==words) {
            int64_t start=ns(); assert(!(*h)->process(h,&a,post ? &a : &b)); int64_t dt=ns()-start;
            if(dt>max)max=dt;
            assert(fwrite(post ? pcm : out,sizeof(float),words,stdout)==words); calls++;
            tick+=interval; int64_t left=tick-ns(); if(left>0)usleep((useconds_t)(left/1000));
        }
        fprintf(stderr,"calls=%u frames=%d max_callback_ns=%lld wet=%u\n",calls,frames,(long long)max,query(h,1));
        assert(query(h,1)>0);
        if (post) {
            uint32_t request[]={0,4,28,2}, reply[11], length=sizeof(reply);
            assert(!(*h)->command(h,EFFECT_CMD_GET_PARAM,sizeof(request),request,&length,reply));
            assert(length==sizeof(reply) && !reply[0] && reply[2]==28 && reply[3]==2);
            assert(reply[4] && reply[5]==1 && reply[6]==query(h,1) && !reply[7]);
            assert(reply[9]>0 && reply[10]==calls);
            route(h,AUDIO_DEVICE_OUT_BLUETOOTH_A2DP);
            assert(!(*h)->command(h,EFFECT_CMD_GET_PARAM,sizeof(request),request,&length,reply));
            assert(!reply[4] && !reply[6]);
        }
        // A new headset can have the same device mask. Its first block must
        // contain only its own dry input while the new worker warms up.
        route(h,AUDIO_DEVICE_OUT_BLUETOOTH_A2DP_HEADPHONES);
        assert(!query(h,1));
        a.frameCount=b.frameCount=123;
        assert(!(*h)->process(h,&a,&b) && !memcmp(pcm,out,123*2*sizeof(float)));
    }
    route(h,AUDIO_DEVICE_OUT_BLUETOOTH_A2DP); dry(h);
    route(h,AUDIO_DEVICE_OUT_SPEAKER); dry(h);
    assert(!cmd(h,EFFECT_CMD_DISABLE,0,NULL)); assert(!lib->release_effect(h));
    return 0;
}
