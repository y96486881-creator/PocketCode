/* Freestanding argv adapter. Only execute an interpreter installed beside this file. */
static long syscall4(long n,long a,long b,long c,long d) {
    register long x8 __asm__("x8")=n;
    register long x0 __asm__("x0")=a;
    register long x1 __asm__("x1")=b;
    register long x2 __asm__("x2")=c;
    register long x3 __asm__("x3")=d;
    __asm__ volatile("svc 0":"+r"(x0):"r"(x8),"r"(x1),"r"(x2),"r"(x3):"cc","memory");
    return x0;
}
static int equal(const char *a,const char *b) {
    while (*a && *a==*b) {a++;b++;}
    return *a==*b;
}
static char *lookup(char **env,const char *key) {
    for (;*env;env++) {
        char *p=*env;
        const char *k=key;
        while (*k && *k==*p){p++;k++;}
        if (!*k && *p=='=')return p+1;
    }
    return 0;
}
__attribute__((used,visibility("hidden"))) int manager(long *stack) {
    long argc=*stack;
    if(argc<1||argc>16384)return 125;
    char **argv=(char **)(stack+1), **env=argv+argc+1;
    char *name=argv[0];
    for(char *p=name;*p;p++) if(*p=='/')name=p+1;
    int pip=equal(name,"pip")||equal(name,"pip3");
    int node=equal(name,"node");
    int micro=equal(name,"zip")||equal(name,"unzip")||equal(name,"diff")||equal(name,"patch")||equal(name,"tar");
    if (!micro && !node && !pip && !equal(name,"npm") && !equal(name,"npx"))return 125;
    char path[4096];
    long size=syscall4(78,-100,(long)"/proc/self/exe",(long)path,sizeof path);
    if(size<=0||size>=(long)sizeof(path)-32)return 126;
    while(size && path[size-1]!='/')size--;
    if(!size)return 126;
    char *clean[1024];char preload[4160];
    if(!pip && !micro){
        int j=0;
        for(int a=0;env[a];a++){
            char *e=env[a];const char *key="LD_PRELOAD=";
            while(*key && *key==*e){key++;e++;}
            if(!*key)continue;
            if(j>=1022)return 125;
            clean[j++]=env[a];
        }
        int n=0;for(const char *p="LD_PRELOAD=";*p;p++)preload[n++]=*p;
        for(int k=0;k<size;k++)preload[n++]=path[k];
        for(const char *p="libnodestack.so";*p;p++)preload[n++]=*p;
        preload[n]=0;clean[j++]=preload;clean[j]=0;env=clean;
    }
    const char *binary=(pip||micro)?"libpythonexec.so":"libnodeexec.so";
    while(*binary)path[size++]=*binary++;
    path[size]=0;
    char *args[argc+8];
    int i=0;
    args[i++]=path;
    if(micro){
        args[i++]="-P";args[i++]="-S";args[i++]="-c";
        args[i++]=
#include "micro.inc"
        ;
        args[i++]=name;
    } else if(pip){args[i++]="-P";args[i++]="-m";args[i++]="pip";}
    else if(!node) {
        char *cli=lookup(env,equal(name,"npm")?"PC_NPM_CLI":"PC_NPX_CLI");
        if(!cli||*cli!='/')return 125;
        args[i++]=cli;
    }
    for(long j=1;j<argc;j++)args[i++]=argv[j];
    args[i]=0;
    syscall4(221,(long)path,(long)args,(long)env,0);
    return 126;
}
__asm__(".text\n.global _start\n.type _start,%function\n_start:\n"
        "mov x0,sp\nbl manager\nmov x8,#94\nsvc #0\nbrk #0\n");
