package dev.spike.codex;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.function.Predicate;

/** The preview only summarizes. The file or the inline message always contains the whole text. */
final class Handoff {
    static final int LIMIT=32000, REFERENCES=24000;
    static void checkBody(String text) throws IOException {
        if(count(text)>LIMIT) throw new IOException("正文超过 32,000 字，请拆分消息");
    }
    static final class Budget {
        int turns,warned;
        String draft="";
        long tokens;
        String settledTurn="",settlement="",item="";
        void clear(){turns=warned=0;tokens=0;draft=settledTurn=settlement=item="";}
        boolean interruptible(int cap,boolean activeTools,boolean unanswered,boolean finalReply) {
            return due(cap) && !activeTools && !unanswered && !finalReply;
        }
        boolean due(int cap){return cap>0 && 100L*turns>=92L*cap;}
        boolean started(int cap){
            if(turns<Integer.MAX_VALUE)turns++;
            if(cap<=0 || warned==cap || turns*100L<80L*cap)return false;
            warned=cap;
            return true;
        }
        boolean prepare(int cap,SessionState state,String project,java.util.function.UnaryOperator<String> clean){
            if(!due(cap))return false;
            if(draft.isEmpty())draft=structured(state,project,clean);
            state.outbox.pause();
            return true;
        }
    }

    private static String fit(String text,int limit) {
        if(count(text)<=limit)return text;
        return text.substring(0,text.offsetByCodePoints(0,limit-1))+"…";
    }

    static String structured(SessionState state,String project,java.util.function.UnaryOperator<String> clean) {
        String first="",latest="",answer="",plan="";
        Set<String> files=new LinkedHashSet<>();
        for(SessionState.Row row:state.rows.values()) {
            if("你".equals(row.type) && !row.value.startsWith("本地校验未通过。")){
                latest=row.value;
                if(first.isEmpty())first=latest;
            } else if("回复".equals(row.type) && !row.processNote && !row.blankReply())answer=row.value;
            else if("计划".equals(row.type))plan=row.value;
        }
        for(TurnTrace t:state.traces.values())files.addAll(t.files);
        StringBuilder pending=new StringBuilder();
        for(String line:plan.split("\\n"))if(!line.trim().startsWith("✓") && !line.trim().isEmpty())
            pending.append(line).append('\n');
        String green=ShadowGit.green(state.greenRef)?state.greenRef:"尚无已确认的绿灯";
        String status=state.verification.isEmpty()?"本轮未执行验收":state.verification;
        return "## 当前目标\n"+fit(clean.apply(project+"\n"+first),7200)
                +"\n\n## 最近要求\n"+fit(clean.apply(latest),4200)
                +"\n\n## 已改文件\n"+fit(clean.apply(files.isEmpty()?"无已记录改动":String.join("\n",files)),4500)
                +"\n\n## 最近绿灯与验收状态\n"+green+"\n"+fit(clean.apply(status),1800)
                +"\n\n## 进展\n"+fit(clean.apply(answer),6200)
                +"\n\n## 剩余待办\n"+fit(clean.apply(pending.length()==0?
                        "请核对当前工作区和验收结果，继续未完成部分。":pending.toString()),6000);
    }

    static int count(String text){return text.codePointCount(0,text.length());}
    static String summary(String text) {
        StringBuilder b=new StringBuilder("交接单 · ").append(count(text)).append(" 字");
        int sections=0;
        for(String part:text.split("(?m)(?=^## )",8)) {
            if(part.trim().isEmpty())continue;
            if(++sections>6)break;
            String line=part.trim().replaceFirst("^## ","").replaceAll("\\s+"," ");
            b.append("\n• ").append(count(line)>96?line.substring(0,line.offsetByCodePoints(0,96))+"…":line);
        }
        return b.toString();
    }
    static String prepare(String text,ProjectRules rules,Predicate<String> safe) throws IOException {
        if(!safe.test(text) || text.trim().isEmpty())throw new IOException("交接单为空或含敏感内容，未写入");
        if(count(text)<=LIMIT)return text;
        String rel=".pocketcode/handoff-"+UUID.randomUUID().toString().replace("-","")+".md";
        if(!rules.writable(rel))throw new IOException("项目处于只读模式或交接目录受保护");
        File file=Workspaces.inside(rules.root,rel);
        if(file==null || !safe.test(file.getAbsolutePath()))throw new IOException("交接路径不安全");
        String message=summary(text)+"\n\n完整交接单（UTF-8）\n"+file.getAbsolutePath()
                +"\n请先分段读取该文件直至末尾，核对目标、最近要求、文件和验证计划后继续。摘要仅供定位。";
        if(!safe.test(message))throw new IOException("交接摘要含敏感内容");
        Path dir=file.getParentFile().toPath();
        if(Files.notExists(dir,LinkOption.NOFOLLOW_LINKS))Files.createDirectory(dir);
        if(!Files.isDirectory(dir,LinkOption.NOFOLLOW_LINKS) || !file.equals(Workspaces.inside(rules.root,rel)))
            throw new IOException("交接目录发生变化");
        byte[] bytes=text.getBytes(StandardCharsets.UTF_8);
        if(!text.equals(new String(bytes,StandardCharsets.UTF_8)))throw new IOException("交接单编码无效");
        // Publish only a verified file. A failed write must not leave a partial handoff.
        Path stage=Files.createTempFile(dir,".handoff-",".tmp");
        try {
            try(OutputStream stream=Files.newOutputStream(stage,StandardOpenOption.WRITE,LinkOption.NOFOLLOW_LINKS)) {
                stream.write(bytes);
            }
            if(!file.equals(Workspaces.inside(rules.root,rel)) || !Files.isRegularFile(stage,LinkOption.NOFOLLOW_LINKS)
                    || !Arrays.equals(bytes,Files.readAllBytes(stage)))
                throw new IOException("无法核对交接全文，未发送");
            Files.move(stage,file.toPath());
        } finally {
            if(file.equals(Workspaces.inside(rules.root,rel)))Files.deleteIfExists(stage);
        }
        return message;
    }

    static long clear(ProjectRules rules)throws IOException{
        File dir=Workspaces.inside(rules.root,".pocketcode");
        if(dir==null || !dir.exists())return 0;
        if(!dir.isDirectory())throw new IOException("交接目录异常");
        File[] entries=dir.listFiles();
        if(entries==null)throw new IOException("无法检查交接单");
        long total=0;
        for(File f:entries) {
            if(!f.getName().matches("handoff-[a-f0-9]{32}[.]md") ||
                    !Files.isRegularFile(f.toPath(),LinkOption.NOFOLLOW_LINKS))continue;
            String rel=".pocketcode/"+f.getName();
            if(!rules.writable(rel))throw new IOException("交接单受项目保护");
            File target=Workspaces.inside(rules.root,rel);
            total+=target.length();
            Files.delete(target.toPath());
        }
        if(rules.writable(".pocketcode") && dir.equals(Workspaces.inside(rules.root,".pocketcode"))){
            try{Files.delete(dir.toPath());}catch(DirectoryNotEmptyException keepOtherFiles){}
        }
        return total;
    }
    private Handoff(){}
}
