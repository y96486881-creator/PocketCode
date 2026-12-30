package dev.spike.codex;
import java.util.*;
import java.nio.file.*;
import java.lang.management.ManagementFactory;
public class Bench074 {
 static volatile Object keep;
 static List<String> sample=new ArrayList<>();
 // Some mobile JDK images omit jdk.management. Timings remain available.
 static java.util.function.LongSupplier allocationCounter(){
  try {
   Object bean=ManagementFactory.getThreadMXBean();
   if(bean instanceof com.sun.management.ThreadMXBean){
    com.sun.management.ThreadMXBean mem=(com.sun.management.ThreadMXBean)bean;
    if(mem.isThreadAllocatedMemorySupported() && mem.isThreadAllocatedMemoryEnabled())
     return () -> mem.getThreadAllocatedBytes(Thread.currentThread().getId());
   }
  } catch(LinkageError | SecurityException unavailable) { /* optional VM extension */ }
  return null;
 }
 static final java.util.function.LongSupplier mem=allocationCounter();
 static long alloc(){return mem==null ? -1 : mem.getAsLong();}
 static void bind(int end,int n){
  List<Object> out=new ArrayList<>();
  for(int i=Math.max(0,end-n);i<end;i++){
   String text=sample.get(i);if(i%2==0){out.add(text);continue;}
   List<MarkdownLite.Block> blocks=MarkdownLite.forFrame(text,false);out.add(blocks);
   for(MarkdownLite.Block b:blocks)if(b.type!=MarkdownLite.CODE)out.add(MarkdownLite.parseInline(b.text));
  }keep=out;
 }
 static void measure(int page,boolean full){
  long[] nanos=new long[121],bytes=nanos.clone();
  for(int i=-30;i<nanos.length;i++){
   long b=alloc(),t=System.nanoTime();
   for(int end=500;end>0;end-=page){bind(end,page);if(!full)break;}
   if(i>=0){nanos[i]=System.nanoTime()-t;bytes[i]=b<0 ? -1 : alloc()-b;}
  }
  Arrays.sort(nanos);Arrays.sort(bytes);
  System.out.printf(Locale.ROOT,"%s,%d,%d,%d,%s%n",full?"all":"first",page,nanos[60],nanos[114],bytes[60]<0?"NA":Long.toString(bytes[60]));
 }
 public static void main(String[] args)throws Exception{
  Path d=Files.createTempDirectory("contract");PhoneSmoke.FakeRunner f=new PhoneSmoke.FakeRunner();
  for(String name:new String[]{"pass","blocked"}){
   if(name.equals("blocked"))f.reply("node -v",126,"PC_SHIM_BLOCKED");
   AgentContract.refresh(d.toFile(),f.check(d));Files.copy(d.resolve("AGENTS.md"),Paths.get(args[0],name+".md"),StandardCopyOption.REPLACE_EXISTING);
  }
  for(int i=0;i<500;i++)sample.add(i%2==0?"请修改示例 "+i:"## 第 "+i+" 轮\n已生成 **示例** [预览](out/"+i+".svg)\n\n```js\nconst x="+i+";\n~~~".replace('~',(char)96));
  for(int i=0;i<80;i++)bind(500,500);
  System.out.println("range,page,p50_ns,p95_ns,allocated_bytes_median");
  for(int n:new int[]{30,50,100,500})measure(n,false);
  for(int n:new int[]{30,50})measure(n,true);
 }
}
