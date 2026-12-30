/* AArch64: SDK programs are executable only in the install directory. */
static long syscall4(long n,long a,long b,long c,long d) {
    register long x8 __asm__("x8")=n;
    register long x0 __asm__("x0")=a;
    register long x1 __asm__("x1")=b;
    register long x2 __asm__("x2")=c;
    register long x3 __asm__("x3")=d;
    __asm__ volatile("svc 0":"+r"(x0):"r"(x8),"r"(x1),"r"(x2),"r"(x3):"cc","memory");
    return x0;
}
static int eq(const char *a,const char *b){while(*a && *a==*b){a++;b++;}return *a==*b;}
static int starts(const char *s,const char *k){while(*k) if(*s++!=*k++)return 0;return 1;}
static char buf[40000];static unsigned pos;
static char *join(const char *a,const char *b,const char *c,const char *d) {
    char *result=buf+pos;
    const char *v[]={a,b,c,d};
    for(int i=0;i<4;i++)for(const char *p=v[i];*p;p++){
        if(pos>=sizeof buf-1) return 0;
        buf[pos++]=*p;
    }
    buf[pos++]=0;return result;
}
static int missing(void){
    const char msg[]="PC_SDK_NOT_INSTALLED: open PocketCode SDK settings\n";
    syscall4(64,2,(long)msg,sizeof(msg)-1,0);return 127;
}
__attribute__((used,visibility("hidden"))) int run(long *stack){
    long argc=*stack;
    if(argc<1||argc>16384)return 125;
    char **argv=(char **)(stack+1),**env=argv+argc+1;
    const char *name=argv[0];
    for(char *p=argv[0];*p;p++)if(*p=='/')name=p+1;
    int dex=eq(name,"d8"),sign=eq(name,"apksigner");
    if(dex||sign)name="java";
    if(!eq(name,"java")&&!eq(name,"javac")&&!eq(name,"jar")&&!eq(name,"keytool"))return 125;
    char *home=0,*sdk=0,*tmp=0,*lib=0;char *clean[1024];int j=0;
    for(;*env;env++){
        char *e=*env;
        if(starts(e,"JAVA_HOME="))home=e+10;
        if(starts(e,"ANDROID_HOME="))sdk=e+13;
        if(starts(e,"TMPDIR="))tmp=e+7;
        if(starts(e,"LD_LIBRARY_PATH="))lib=e+16;
        if(starts(e,"PC_JAVA_EXE=")||starts(e,"PC_VM=")||starts(e,"JAVA_TOOL_OPTIONS=")||
           starts(e,"_JAVA_OPTIONS=")||starts(e,"JDK_JAVA_OPTIONS=")||starts(e,"CODEX_PHONE_KEY=")||
           starts(e,"LD_")||starts(e,"POCKETCODE_SELF_EXE=")||starts(e,"TERMUX_EXEC__"))continue;
        if(j>1010)return 125;
        clean[j++]=e;
    }
    if(!home||*home!='/'||!lib||!tmp||*tmp!='/'||((dex||sign)&&(!sdk||*sdk!='/')))return missing();
    char dir[4096];long len=syscall4(78,-100,(long)"/proc/self/exe",(long)dir,sizeof dir);
    if(len<=0||len>=(long)sizeof dir)return 126;
    while(len && dir[len-1]!='/')len--;
    if(!len)return 126;
    dir[len]=0;
    char *path=join(dir,"libpc",name,".so");
    char *exe=join(home,"/bin/",name,"");
    char *libs=join(home,"/lib/server:",home,"/lib:");
    if(!libs||!path||!exe)return 125;
    clean[j++]=join("LD_LIBRARY_PATH=",libs,lib,"");
    clean[j++]=join("LD_PRELOAD=",dir,"libjhome.so","");
    clean[j++]=join("PC_JAVA_EXE=",exe,"","");
    clean[j++]=join("PC_VM=",home,"/lib/server/libjvm.so","");
    clean[j]=0;
    char **args=__builtin_alloca((argc+12)*sizeof(char*));int i=0;
    args[i++]=exe;
    int java=eq(name,"java");
    args[i++]=java?"-Xint":"-J-Xint";
    args[i++]=java?"-XX:+UseSerialGC":"-J-XX:+UseSerialGC";
    args[i++]=java?"-XX:ActiveProcessorCount=2":"-J-XX:ActiveProcessorCount=2";
    args[i++]=java?"-Xmx512m":"-J-Xmx512m";
    args[i++]=join(java?"-Djava.io.tmpdir=":"-J-Djava.io.tmpdir=",tmp,"","");
    if(dex||sign){
        args[i++]=dex?"-cp":"-jar";
        args[i++]=join(sdk,"/build-tools/36.0.0/lib/",dex?"d8":"apksigner",".jar");
        if(dex)args[i++]="com.android.tools.r8.D8";
    }
    for(long k=1;k<argc;k++)args[i++]=argv[k];
    args[i]=0;
    if(pos>=sizeof buf-1)return 125;
    syscall4(221,(long)path,(long)args,(long)clean,0);
    return 126;
}
__asm__(".text\n.global _start\n.type _start,%function\n_start:\n"
        "mov x0,sp\nbl run\nmov x8,#94\nsvc #0\nbrk #0\n");
