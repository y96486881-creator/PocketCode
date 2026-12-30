/* The installed linker reports physical APK library paths. JLI and HotSpot
 * need the logical JDK tree for their data. Loaded only by the SDK launcher. */
#include <dlfcn.h>
#include <link.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>
#define NEXT(fn) ((__typeof__(&fn))dlsym(RTLD_NEXT,#fn))
static const char *logical(const char *name) {
    const char *base = name ? strrchr(name,'/') : NULL;
    const char *vm = getenv("PC_VM");
    return base && !strcmp(base,"/libjvm.so") && vm && *vm=='/' ? vm : name;
}
ssize_t readlink(const char *path, char *buf, size_t size) {
    const char *exe = getenv("PC_JAVA_EXE");
    if (exe && *exe=='/' && !strcmp(path,"/proc/self/exe")) {
        size_t n = strlen(exe);
        if (n>size) n=size;
        memcpy(buf,exe,n);
        return (ssize_t)n;
    }
    return NEXT(readlink)(path,buf,size);
}
int dladdr(const void *addr, Dl_info *d) {
    int result=NEXT(dladdr)(addr,d);
    if (result) d->dli_fname=logical(d->dli_fname);
    return result;
}
typedef int (*Callback)(struct dl_phdr_info*,size_t,void*);
typedef struct { Callback fn; void *data; } Ctx;
static int adapt(struct dl_phdr_info *info,size_t n,void *arg) {
    Ctx *c=arg;
    const char *name=logical(info->dlpi_name);
    if (name==info->dlpi_name) return c->fn(info,n,c->data);
    struct dl_phdr_info copy={0};
    if(n>sizeof copy) n=sizeof copy;
    memcpy(&copy,info,n);
    copy.dlpi_name=name;
    return c->fn(&copy,n,c->data);
}
int dl_iterate_phdr(Callback f,void *data) {
    Ctx c={f,data};
    return NEXT(dl_iterate_phdr)(adapt,&c);
}
