package dev.spike.codex;
import java.util.*;
import org.json.*;
import java.io.File;

public final class SmokeQuestion {
    static final Set<String> names=new LinkedHashSet<>();
    static void ok(boolean value,String label){if(!value||!names.add(label))throw new AssertionError(label);}
    public static void main(String[] args) throws Exception {
        String four="1. 默认并发上限选哪档？\n• 2 路（推荐）\n• 3 路\n"
                +"2. 超限时怎么处理？\n• 保留草稿\n• 自动排队\n"
                +"3. 交接单希望怎么展示？\n• 摘要\n• 全文\n"
                +"4. 你倾向哪种主题？\n• 跟随系统\n• 深色";
        UserQuestion q=UserQuestion.parse(four);
        ok(q!=null&&q.prompts.size()==4,"连续 4 题 • 列表");
        ok(q.prompts.stream().allMatch(p->p.options.size()==2&&p.other),"distinct groups with custom input");
        q.prompts.get(0).choose("2 路（推荐）");
        q.prompts.get(1).choose("保留草稿");
        q.prompts.get(2).extra="分栏";
        try {q.message();throw new AssertionError();}catch(IllegalArgumentException rejected){ok(true,"all questions required");}
        q.prompts.get(3).choose("跟随系统");
        String reply=q.message();
        ok(reply.split("\n").length==4&&reply.startsWith("1. ")&&reply.contains("2. ")&&reply.contains("3. ")
                &&reply.contains("分栏")&&reply.contains("4. ")&&reply.endsWith("跟随系统"),"ordered consolidated answer");
        for(String symbol:new String[]{"•","-","*","+","1.","1)","1、","A.","A)","1）"}){
            String second=symbol.replace('1','2').replace('A','B');
            ok(UserQuestion.quick("请选择：\r\n"+symbol+" 甲\r\n"+second+" 乙").equals(List.of("甲","乙")),"marker "+symbol);
        }
        int k=0;
        for(String example:new String[]{"本次完成：\n• 甲\n• 乙","步骤如下：\n- 甲\n- 乙",
                "为什么失败？\n• 网络\n• 权限","选项：\n• 日间\n• 夜间","选择哪个？\n1. 甲\n3. 乙",
                "请选择：\n- 相同\n- 相同","选哪个？\n- 甲\n- 乙\n说明如下",four+"\n5. 选哪个？\n• 甲",
                "请选择：\n- [ ] 甲\n- [ ] 乙","请选择：\n1. 甲\n2. 乙\n3. 甲"})
            ok(UserQuestion.parse(example)==null,"negative "+(++k));
        ok(UserQuestion.parse("偏好设置：\n• 主题\n• 字体")==null,"preference documentation");
        ok(UserQuestion.parse("如何处理历史记录：\n1. 打开项目\n2. 导出记录")==null,"how-to heading");
        ok(UserQuestion.parse("你希望选哪种？\n• 甲\n2. 要哪个？\n• 乙\n• 丙")==null,"reject partial first question");
        UserQuestion md=UserQuestion.parse("### **1. 你偏好哪个？**\n  - 甲\n  - 乙\n\n**2. 请选择：**\nA) 一\nB) 二");
        ok(md!=null && md.prompts.size()==2 && md.prompts.get(1).options.containsKey("二"),"bold grouped CommonMark");
        SessionState s=new SessionState();
        s.clear("t");s.active=true;
        ok(s.acceptQuestion(0,Smoke130.question())&&s.pendingQuestion()==null,"early RPC waits for turn");
        ok(!s.ask(0,"item/commandExecution/requestApproval",Smoke130.question()),"early RPC cannot become an approval");
        ok(s.acceptQuestion(1,J.put(Smoke130.question(),"turnId","other")),"buffer other turn until bound");
        s.start("r");
        List<Object> reject=new ArrayList<>();
        s.settleQuestions(reject::add);
        ok(reject.equals(List.of(1)) && s.questions.size()==1,"reject unrelated turn");
        QuestionFlow flow=new QuestionFlow();
        ok(flow.update(s,false,true) && flow.current==s.pendingQuestion(),"native request visible alongside approval");
        q=flow.current;
        q.prompts.get(0).choose("浅");q.prompts.get(1).extra="说明";
        List<String> wire=new ArrayList<>();
        RpcPeer rpc=new RpcPeer(wire::add,(id,m,p)->{},"q");
        ok(flow.submit(q,s,false,false,(a,skip)->a.sent=rpc.reply(a.id,a.result(skip)),text->false),"submit original RPC");
        JSONObject msg=new JSONObject(wire.get(0));
        ok(msg.getInt("id")==0&&msg.getJSONObject("result").getJSONObject("answers").length()==2,"one result and matching id");
        s.clear("t");
        SessionState.Row row=new SessionState.Row("回复",four);s.rows.put("reply",row);
        row.streaming=true;flow.update(s,true,false);
        ok(flow.current==null,"streaming hidden");
        row.streaming=false;flow.update(s,true,false);
        ok(flow.current!=null && flow.current.prompts.size()==4,"final message appears");
        flow.current.prompts.get(0).choose("3 路");flow.update(new SessionState(),true,false);flow.update(s,true,false);
        ok(flow.current.prompts.get(0).selected.contains("3 路"),"restore choices after switching session");
        Profile cfg=new Profile("https://"+WorkspaceFiles.HOST+"/v1","model","default",true,false,false);
        ok(cfg.toml().contains("default_mode_request_user_input = true")
                && cfg.attachment(new File("."),"").optString("developerInstructions").contains("request_user_input")
                && !cfg.checkToml().contains("default_mode_request_user_input"),"request tool with interactive mode only");
        System.out.println(J.obj("names",new JSONArray(names),"checks",names.size(),"providerTraffic",false));
    }
}
