/* Android ARM64 executable, installed as libtermuxshim.so. No libc, dynamic
 * loader or relocations: even the shim's startup cannot load host LD_PRELOAD.
 * Only the known aliases below can cross this boundary. */
#if !defined(__aarch64__)
#error ARM64 only
#endif
#ifdef PC_FIXTURE_ROOT
#define ROOT PC_FIXTURE_ROOT
#else
#define ROOT "/data/data/com.termux/files"
#endif
#define USR ROOT "/usr"
#define BIN USR "/bin"
#define SYSTEM_PATH "/system/bin:/system/xbin"
#define PATH_ENV "PATH=" BIN ":" SYSTEM_PATH
#define AS_PTR(p) ((long)(p))

typedef unsigned long size;
static long call3(long number, long a, long b, long c) {
    register long x8 __asm__("x8") = number;
    register long x0 __asm__("x0") = a;
    register long x1 __asm__("x1") = b;
    register long x2 __asm__("x2") = c;
    __asm__ volatile("svc 0" : "+r"(x0) : "r"(x8), "r"(x1), "r"(x2) : "cc", "memory");
    return x0;
}
static long executable(const char *path) { return call3(48, -100, AS_PTR(path), 1); } /* faccessat */
static long launch(const char *path, char **args, char **env) {
    return call3(221, AS_PTR(path), AS_PTR(args), AS_PTR(env)); /* execve */
}
static size length(const char *s) { size n=0; while(s[n]) ++n; return n; }
static int same(const char *s, const char *t) {
    while (*s && *s == *t) { ++s; ++t; }
    return *s == *t;
}
static int prefix(const char *s, const char *key) {
    while (*key) if (*s++ != *key++) return 0;
    return 1;
}
static int registered(const char *s) {
    const char *names="pytest\0clang\0gcc\0g++\0cargo\0rustc\0go\0gradle\0kotlinc\0";
    for (; *names; names += length(names)+1) if (same(names,s)) return 1;
    return 0;
}
static int error(const char *what, const char *path, int result) {
    call3(64,2,AS_PTR(what),length(what));
    call3(64,2,AS_PTR(path),length(path));
    call3(64,2,AS_PTR("\n"),1);
    return result;
}
static char target[sizeof(BIN)+32], cwd[4096], command[65536];
static size used;
static void append(const char *s) {
    while (*s && used < sizeof(command)) command[used++]=*s++;
}
static void quote(const char *s) {
    append("'");
    while (*s && used < sizeof(command)) {
        if (*s=='\'') append("'\\''"); else command[used++]=*s;
        ++s;
    }
    append("'");
}
/* Called only for an explicitly enabled interactive fallback. Never forward
 * a command through a truncating buffer, an inherited PATH or a permissive umask. */
static long no_new_privs(void) {
    register long x8 __asm__("x8") = 167; /* prctl */
    register long x0 __asm__("x0") = 39; /* PR_GET_NO_NEW_PRIVS */
    register long x1 __asm__("x1") = 0, x2 __asm__("x2") = 0;
    register long x3 __asm__("x3") = 0, x4 __asm__("x4") = 0;
    __asm__ volatile("svc 0" : "+r"(x0) : "r"(x8),"r"(x1),"r"(x2),"r"(x3),"r"(x4) : "cc","memory");
    return x0;
}
static int fallback(char **argv,char **env) {
    long nnp=no_new_privs();
    if(nnp==1) return error("PC_SHIM_SANDBOX_NO_NEW_PRIVS ",target,126);
    if(nnp!=0) return error("PC_SHIM_BLOCKED privilege check unavailable ",target,126);
#ifdef PC_FIXTURE_ROOT
    const char *candidates=ROOT "/fake-su\0";
#else
    const char *candidates="/system/bin/su\0/system/xbin/su\0/sbin/su\0/su/bin/su\0/data/adb/ksu/bin/su\0/data/adb/ap/bin/su\0/debug_ramdisk/su\0";
#endif
    const char *su=candidates;
    while (*su && executable(su)!=0) su+=length(su)+1;
    if (!*su || call3(17,AS_PTR(cwd),sizeof(cwd),0)<=0 || *cwd!='/')
        return error("PC_SHIM_BLOCKED fallback unavailable ",target,126);
    append("unset LD_PRELOAD LD_LIBRARY_PATH; umask 077; cd "); quote(cwd);
    append(" && exec /system/bin/env -i");
    for (int i=0;env[i];++i) { append(" "); quote(env[i]); }
    append(" "); quote(target);
    for (int i=1;argv[i];++i) { append(" "); quote(argv[i]); }
    if (used>=sizeof(command)) return error("PC_SHIM_ERROR command too long ",target,125);
    command[used]=0;
    char *args[]={(char *)su,"-c",command,0};
    char *volatile minimal[4];
    minimal[0]="PATH=" SYSTEM_PATH; minimal[1]="ANDROID_ROOT=/system";
    minimal[2]="ANDROID_DATA=/data"; minimal[3]=0;
    launch(su,args,(char **)minimal);
    return error("PC_SHIM_BLOCKED fallback failed ",target,126);
}
__attribute__((used,visibility("hidden"))) int shim_main(long *stack) {
    long argc=*stack;
    char **argv=(char **)(stack+1), **original=argv+argc+1;
    const char *tool=argc>0?argv[0]:"";
    for (const char *p=tool;*p;p++) if (*p=='/') tool=p+1;
    if (!registered(tool)) return error("PC_SHIM_ERROR invalid tool","",125);
    size n=0;
    for (const char *p=BIN "/";*p;p++) target[n++]=*p;
    while (*tool) target[n++]=*tool++;
    target[n]=0;
    int no_su=0, allow_su=0, explicit_lib=0, restricted=0;
    for (;*original;original++) {
        if (prefix(*original,"POCKETCODE_SHIM_NO_SU=")) no_su=1;
        if (same(*original,"PC_RESTRICTED_SU=1")) restricted=1;
        if (same(*original,"POCKETCODE_SHIM_ALLOW_SU=1")) allow_su=1;
        if (same(*original,"POCKETCODE_SHIM_TERMUX_LIB=1")) explicit_lib=1;
    }
    /* Construct a new envp. No host LD_*, TERMUX_EXEC__*, POCKETCODE_SELF_EXE,
     * CODEX_*, Git hooks, search paths, credentials or interpreter startup flags. */
    char *env[24]; int i=0;
    env[i++]="PREFIX=" USR; env[i++]=PATH_ENV;
    env[i++]="HOME=" ROOT "/home"; env[i++]="TMPDIR=" USR "/tmp";
    env[i++]="ANDROID_ROOT=/system"; env[i++]="ANDROID_DATA=/data";
    env[i++]="SHELL=/system/bin/sh"; env[i++]="LANG=C.UTF-8";
    env[i++]="TERM=dumb"; env[i++]="NO_COLOR=1";
    if (explicit_lib) env[i++]="LD_LIBRARY_PATH=" USR "/lib";
    if (no_su) {
        env[i++]="POCKETCODE_SHIM_NO_SU=1";
        env[i++]="PIP_DISABLE_PIP_VERSION_CHECK=1"; env[i++]="PIP_CONFIG_FILE=/dev/null";
        env[i++]="PYTHONNOUSERSITE=1"; env[i++]="PYTEST_DISABLE_PLUGIN_AUTOLOAD=1";
        env[i++]="npm_config_offline=true"; env[i++]="npm_config_update_notifier=false";
        env[i++]="npm_config_ignore_scripts=true"; env[i++]="GOTOOLCHAIN=local";
    }
    env[i]=0;
    long rc=executable(BIN);
#ifdef PC_FIXTURE_DENIED
    rc=-13; /* Test build only. No real su candidate is compiled in. */
#ifndef PC_FIXTURE_ROOT
#error denial fixtures must replace the package root
#endif
#endif
    int inaccessible=rc!=0;
    if (!inaccessible) {
        argv[0]=target;
        rc=launch(target,argv,env);
    }
    if (rc==-13 || rc==-1 || (inaccessible && rc==-2)) { /* EACCES / EPERM / Android app-data-isolation ENOENT */
        if (restricted && no_new_privs()==1) return error("PC_SHIM_SANDBOX_NO_NEW_PRIVS ",target,126);
        if (!no_su && !restricted && allow_su) return fallback(argv,env);
        return error("PC_SHIM_ISOLATED_NO_ROOT permission denied ",target,126);
    }
    if (inaccessible) return error("PC_SHIM_BLOCKED Termux bin unavailable ",target,126);
    if (rc==-2 || rc==-20) return error("PC_SHIM_MISSING tool or interpreter ",target,127);
    return error("PC_SHIM_ERROR execve failed ",target,125);
}
__asm__(".text\n.global _start\n.type _start,%function\n_start:\n"
        "mov x0,sp\nbl shim_main\nmov x8,#94\nsvc #0\nbrk #0\n");
