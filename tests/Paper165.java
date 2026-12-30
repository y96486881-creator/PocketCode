package dev.spike.codex;

import java.util.*;
import org.json.JSONArray;

/** Palette, numeric ink and status migration. These checks are outside the 1,832 release cases. */
public final class Paper165 {
    private static final Set<String> passed = new LinkedHashSet<>();

    private static void check(boolean ok, String label) {
        if (!ok || !passed.add(label)) throw new AssertionError(label);
    }

    public static void main(String[] args) {
        ThemeTokens day=ThemeTokens.LIGHT, night=ThemeTokens.DARK;
        check(day.BG==0xfff7f5f0 && day.CARD==0xffffffff && day.FIELD==0xffefece5, "paper surfaces");
        check(day.TEXT==0xff1f1c18 && day.MUTED==0xff766e64
                && day.ACCENT==0xff28508c && day.RED==0xffa73532, "paper swatches");
        check(night.BG==0xff1b1917 && night.CARD==0xff24211e && night.FIELD==0xff2d2925, "charcoal surfaces");
        check(night.TEXT==0xfff2ede6 && night.MUTED==0xff9e958a && night.ACCENT==0xff82b1f2, "charcoal swatches");
        for (ThemeTokens t : new ThemeTokens[]{day,night}) {
            check(t.radiusSmall==10 && t.radiusCard==16 && t.radiusLarge==22 && t.radiusSheet==26, "corners "+t.dark);
            double alpha=(t.LINE>>>24)/255.0;
            check(alpha>=.08 && alpha<=.14, "hairline "+t.dark);
            double min=21;
            for (int fg : new int[]{t.TEXT,t.MUTED,t.ACCENT,t.RED,t.AMBER,t.BLUE})
                for (int bg : new int[]{t.BG,t.FIELD,t.CARD,t.ACCENTBG,t.BLUEBG})
                    min=Math.min(min,ThemeTokens.contrast(t.ink(fg),bg));
            check(min>=5.0 && min==t.minContrast(),"all rendered pairs "+t.dark);
        }
        check("已完成".equals(SessionState.stepStatus("completed")), "event completed");
        check("3 个变更 · 已完成\ncompleted".equals(PhoneEvents.localizeStatus("3 个变更 · completed\ncompleted")), "path preserved");
        check("工具 completed".equals(PhoneEvents.localizeStatus("工具 completed")), "free text unchanged");
        check("mcpToolCall · status 已完成".equals(PhoneEvents.localizeStatus("mcpToolCall · status completed")), "saved tool");
        check("子任务 · 已完成".equals(PhoneEvents.localizeStatus("子任务 · completed")), "saved task");
        System.out.println(J.obj("checks",passed.size(),"names",new JSONArray(passed),"providerTraffic",false));
    }
}
