// SPDX-License-Identifier: Apache-2.0
#include <errno.h>
#include <fcntl.h>
#include <linux/input.h>
#include <poll.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/ioctl.h>
#include <time.h>
#include <unistd.h>
static int node(const char *s){
    if(!strcmp(s,"NVTCapacitivePenM80p"))return 1;
    if(!strcmp(s,"NVTCapacitivePenP81c"))return 2;
    if(!strcmp(s,"NVTCapacitiveTouchScreen"))return 3;
    return 0;
}
static int allowed(int n,int type,int c){
    if(n<1||n>3)return 0;
    if(type==EV_SYN)return c==SYN_REPORT||c==SYN_DROPPED;
    if(type==EV_KEY)return c==BTN_TOUCH||(n!=3&&(c==BTN_TOOL_PEN||c==BTN_TOOL_RUBBER));
    if(type!=EV_ABS)return 0;
    if(n==3)return c==ABS_MT_SLOT||c==ABS_MT_TRACKING_ID||c==ABS_MT_TOUCH_MAJOR||c==ABS_MT_TOUCH_MINOR||c==ABS_MT_TOOL_TYPE||c==ABS_MT_PRESSURE||c==ABS_MT_WIDTH_MAJOR;
    return c==ABS_PRESSURE||c==ABS_DISTANCE||c==ABS_TILT_X||c==ABS_TILT_Y||c==ABS_X||c==ABS_Y;
}
#ifndef TEST
static long long ms(void){struct timespec t;clock_gettime(CLOCK_MONOTONIC,&t);return (long long)t.tv_sec*1000+t.tv_nsec/1000000;}
int main(void){
    setvbuf(stdout,NULL,_IOLBF,0);
    if(getuid()!=0)return 1;
    // No device opened until the foreground APK explicitly starts the session.
    puts("HELLO 2");struct pollfd p[4]={{0,POLLIN,0},{-1,POLLIN,0},{-1,POLLIN,0},{-1,POLLIN,0}};
    char go;if(poll(p,1,30000)!=1||read(0,&go,1)!=1||go!='G')return 2;
    alarm(65);
    for(int i=0;i<128;i++){
        char path[96],name[96]={0};snprintf(path,sizeof(path),"/sys/class/input/event%d/device/name",i);
        FILE *f=fopen(path,"r");if(!f)continue;
        if(!fgets(name,sizeof(name),f)){fclose(f);continue;}fclose(f);name[strcspn(name,"\r\n")]=0;
        int n=node(name);if(!n||p[n].fd>=0)continue;
        snprintf(path,sizeof(path),"/dev/input/event%d",i);
        int fd=open(path,O_RDONLY|O_CLOEXEC|O_NOFOLLOW|O_NONBLOCK);int clockid=CLOCK_MONOTONIC;
        memset(name,0,sizeof(name));
        if(fd<0||ioctl(fd,EVIOCGNAME(sizeof(name)-1),name)<0||node(name)!=n||ioctl(fd,EVIOCSCLOCKID,&clockid)<0){printf("ERROR node=%d errno=%d\n",n,errno);if(fd>=0)close(fd);continue;}
        p[n].fd=fd;printf("NODE %d %s event%d\n",n,name,i);
        for(int c=0;c<=ABS_MAX;c++)if(allowed(n,EV_ABS,c)){
            struct input_absinfo a={0};if(!ioctl(fd,EVIOCGABS(c),&a))printf("AXIS %d %d %d %d %d\n",n,c,a.minimum,a.maximum,a.value);
        }
    }
    if((p[1].fd<0&&p[2].fd<0)||p[3].fd<0){puts("ERROR missing_nodes");return 3;}
    long long end=ms()+60000;printf("READY %lld\n",ms());int rows=0,drops=0;
    for(;;){
        long long rem=end-ms();if(rem<=0)break;
        int r=poll(p,4,(int)rem);if(!r)break;if(r<0){if(errno==EINTR)continue;puts("ERROR poll");return 4;}
        if(p[0].revents)break;
        for(int n=1;n<=3;n++){
            if(!p[n].revents)continue;
            struct input_event ev[128];ssize_t len=read(p[n].fd,ev,sizeof(ev));
            if(len<0&&errno==EAGAIN)continue;
            if(len<=0||len%sizeof(ev[0])){puts("ERROR read");return 5;}
            for(size_t j=0;j<(size_t)len/sizeof(ev[0]);j++){
                struct input_event *e=ev+j;if(!allowed(n,e->type,e->code))continue;
                if(e->type==EV_SYN&&e->code==SYN_DROPPED)drops++;
                if(++rows>230000){puts("ERROR limit");return 6;}
                printf("%lld,%d,%u,%u,%d\n",(long long)e->time.tv_sec*1000000+e->time.tv_usec,n,e->type,e->code,e->value);
            }
        }
    }
    printf("END %lld rows=%d drops=%d\n",ms(),rows,drops);return 0;
}
#else
#include <assert.h>
int main(void){assert(!node("keyboard")&&!node("NVTCapacitivePenM80pXYZ"));assert(node("NVTCapacitivePenP81c")==2);assert(allowed(1,EV_KEY,BTN_TOUCH)&&allowed(2,EV_ABS,ABS_PRESSURE));assert(allowed(3,EV_ABS,ABS_MT_TRACKING_ID)&&allowed(1,EV_SYN,SYN_DROPPED));for(int n=1;n<=3;n++){assert(!allowed(n,EV_KEY,KEY_A));assert(!allowed(n,EV_ABS,ABS_MT_POSITION_X));assert(!allowed(n,EV_ABS,ABS_MT_POSITION_Y));}assert(!allowed(3,EV_ABS,ABS_X));puts("node and event filters PASS");}
#endif
