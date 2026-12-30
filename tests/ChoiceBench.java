package dev.spike.codex;
import java.util.*;
import org.json.*;
public class ChoiceBench {
    static final String FOUR="以下四个问题请一起确认：\n1. 默认并发上限选哪档？\n• 2 路（推荐）\n• 3 路\n2. 超限时怎么处理？\n• 保留草稿\n• 自动排队\n3. 交接单希望怎么展示？\n• 摘要\n• 全文\n4. 你倾向哪种主题？\n• 跟随系统\n• 深色";
    public static void main(String[] argv){
        int tp=0,fp=0;
        String[] yes={FOUR,"你要哪种？\n- 甲\n- 乙","请选择：\n+ 甲\n+ 乙","请选择：\n* 甲\n* 乙","请选择：\n1. 甲\n2. 乙","要哪个？\nA. 甲\nB. 乙","请选择：\n1)甲\n2)乙","请选择：\n1、甲\n2、乙","A) 甲\nB) 乙\n回复编号即可","**你选哪个？**\n• 甲\n• 乙","选哪个？\n1. 红\n2. 蓝\n选哪种？\n- 圆\n- 方"};
        String[] no={"更新内容：\n• 甲\n• 乙","为什么失败？\n• 网络超时\n• 配置错误","使用说明：\n1. 甲\n2. 乙","选项：\n• 日志\n• 结果","选哪个？\n1. 红\n3. 蓝","步骤如下：\n- 甲\n- 乙\n回复编号即可","请选择：\n• 甲\n• 甲","请选择：\n• 甲\n• 乙\n附录","~~~\n请选择：\n- 甲\n- 乙","检查清单：\n* [ ] 甲\n* [ ] 乙","哪个环节出错了？\n- 日志缺失\n- 数据库异常","测试已通过：\n1. 甲\n2. 乙"};
        for(int i=0;i<yes.length;i++){UserQuestion q=UserQuestion.parse(yes[i]);if(q!=null&&q.prompts.size()==(i==0?4:i==yes.length-1?2:1))tp++;}
        for(String t:no)if(UserQuestion.parse(t)!=null)fp++;
        System.out.println(J.obj("positive",yes.length,"matched",tp,"negative",no.length,"falsePositive",fp));
    }
}
