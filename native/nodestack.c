/* In a Linux runner with a relocated main stack, bionic can return the
 * original kernel range. Only adjust an attribute just obtained for self
 * when the actual stack VMA is large enough for the declared size. Normal Android is
 * unchanged. Do not alter a worker's attributes, stack memory or limits. */
#define _GNU_SOURCE
#include <pthread.h>
#include <stdio.h>
#include <unistd.h>
#include <dlfcn.h>
#include <stdint.h>
#define NEXT(fn) ((__typeof__(&fn))dlsym(RTLD_NEXT,#fn))
static const pthread_attr_t *main_attrs;
int pthread_getattr_np(pthread_t t,pthread_attr_t *attr){
    int rc=NEXT(pthread_getattr_np)(t,attr);
    if(getpid()==gettid())main_attrs=(!rc && pthread_equal(t,pthread_self()))?attr:NULL;
    return rc;
}
int pthread_attr_getstack(const pthread_attr_t *a,void **addr,size_t *size){
    int rc=NEXT(pthread_attr_getstack)(a,addr,size);
    if(rc || getpid()!=gettid() || a!=main_attrs)return rc;
    main_attrs=NULL;
    char buf[256];uintptr_t sp=(uintptr_t)buf;
    if(sp>=(uintptr_t)*addr && sp-(uintptr_t)*addr<*size)return rc;
    FILE *maps=fopen("/proc/self/maps","r");if(!maps)return rc;
    while(fgets(buf,sizeof(buf),maps)){
        unsigned long x,y;char mode[5]={0};
        if(sscanf(buf,"%lx-%lx %4s",&x,&y,mode)==3 && mode[0]=='r' && mode[1]=='w' && sp>=x && sp<y && y-x>=*size && sp>=y-*size){
            *addr=(void*)(y-*size);break;
        }
    }
    fclose(maps);return rc;
}
