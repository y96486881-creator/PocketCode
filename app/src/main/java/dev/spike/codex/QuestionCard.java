package dev.spike.codex;

import android.text.*;
import android.view.*;
import android.view.inputmethod.EditorInfo;
import android.widget.*;

import java.util.*;

/** Kept separate from the approval action and the persisted composer. */
final class QuestionCard {
    private final MainActivity ui;
    private final QuestionFlow flow=new QuestionFlow();
    private BottomSheet dialog;

    QuestionCard(MainActivity ui) {this.ui=ui;}

    void dismiss() {
        if (dialog!=null) dialog.dismiss();
        dialog=null;
    }

    void update(LinearLayout entry, SessionState s, boolean idle, boolean blocked) {
        if (!flow.update(s,idle,blocked)) return;
        dismiss();
        UserQuestion next=flow.current;
        entry.removeAllViews();
        entry.setVisibility(next==null?View.GONE:View.VISIBLE);
        if (next==null) return;
        UserQuestion q=next;
        entry.addView(ui.chip("查看问题 · "+q.prompts.size()+" 题",14,ui.tokens.ACCENT,
                ui.tokens.ACCENTBG,()->open(q)));
        if (!blocked) entry.post(()->open(q));
    }

    private void open(UserQuestion request) {
        if (request!=flow.current || request.sent || !ui.live() || dialog!=null && dialog.isShowing()) return;
        LinearLayout card = ui.col();
        ui.pad(card, ui.tokens.gutter, ui.tokens.gap);
        ScrollView scroll = new ScrollView(ui);
        LinearLayout body = ui.col();
        scroll.addView(body);
        card.addView(scroll, new LinearLayout.LayoutParams(-1,-2));
        int number=0;
        for (UserQuestion.Prompt q : request.prompts) {
            number++;
            ui.spacer(body, ui.tokens.gap);
            body.addView(
                    ui.label(
                            (request.prompts.size()>1?number+". ":"") + (q.header.isEmpty() ? "" : q.header + " · ") + q.text,
                            15,
                            ui.tokens.TEXT,
                            true));
            Map<String, TextView> choices = new LinkedHashMap<>();
            Runnable paint =
                    () -> {
                        for (Map.Entry<String, TextView> entry : choices.entrySet()) {
                            String label = entry.getKey();
                            TextView v = entry.getValue();
                            boolean on = q.selected.contains(label);
                            String detail = q.options.get(label);
                            v.setText(
                                    (on ? "✓  " : q.multiple ? "□  " : "○  ")
                                            + label
                                            + (detail.isEmpty() ? "" : "\n" + detail));
                            v.setSelected(on);
                            v.setTextColor(on ? ui.tokens.accentInk : ui.tokens.TEXT);
                            v.setBackground(
                                    ui.shape(
                                            on ? ui.tokens.ACCENTBG : ui.tokens.CARD,
                                            ui.tokens.radiusSmall,
                                            on ? ui.tokens.ACCENT : ui.tokens.LINE));
                        }
                    };
            if (q.options.size() > 1) {
                CheckBox multi = new CheckBox(ui);
                multi.setText("多选");
                multi.setTextColor(ui.tokens.mutedInk);
                multi.setChecked(q.multiple);
                multi.setOnCheckedChangeListener(
                        (v, on) -> {
                            q.multi(on);
                            paint.run();
                        });
                body.addView(multi);
            }
            for (String label : q.options.keySet()) {
                TextView v =
                        ui.chip(
                                label,
                                14,
                                ui.tokens.TEXT,
                                ui.tokens.FIELD,
                                () -> {
                                    q.choose(label);
                                    paint.run();
                                });
                v.setSingleLine(false);
                v.setMaxLines(12);
                v.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
                v.setMinHeight(ui.dp(50));
                choices.put(label, v);
                body.addView(v, new LinearLayout.LayoutParams(-1, -2));
                ui.spacer(body, ui.tokens.tiny);
            }
            paint.run();
            EditText custom = new EditText(ui);
            ui.styleField(custom);
            custom.setTextColor(ui.tokens.TEXT);
            custom.setHintTextColor(ui.tokens.mutedInk);
            custom.setHint(
                    q.secret
                            ? "回答会发给模型，勿填密码或密钥"
                            : q.options.isEmpty() ? "输入回答" : q.other ? "自定义输入或补充说明" : "补充说明");
            custom.setSaveEnabled(false);
            custom.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
            custom.setImeOptions(EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
            if (q.secret)
                custom.setInputType(
                        InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
            custom.setFilters(new InputFilter[] {new InputFilter.LengthFilter(2048)});
            custom.setText(q.extra);
            custom.addTextChangedListener(
                    new TextWatcher() {
                        public void beforeTextChanged(CharSequence t, int a, int b, int c) {}

                        public void afterTextChanged(Editable t) {}

                        public void onTextChanged(CharSequence t, int a, int b, int c) {
                            if (!request.sent) q.extra = t.toString();
                        }
                    });
            body.addView(custom);
        }
        int pending=ui.engine.s.questions.size();
        dialog=ui.dialog(R.drawable.ic_guide)
                .setTitle(request.id==null?"请选择":pending>1?"模型提问 · 多组待答":"模型提问")
                .setView(card).setNeutralButton("收起",null)
                .setNegativeButton("跳过",null).setPositiveButton("确定发送",null).show();
        dialog.getButton(-1).setOnClickListener(v->submit(request,false));
        dialog.getButton(-2).setOnClickListener(v->submit(request,true));
    }

    private void submit(UserQuestion q, boolean skip) {
        if (!ui.live() || flow.current!=q || q.sent) return;
        SessionRunner engine=ui.engine;
        try {
            if (flow.submit(q,engine.s,!engine.busyNow(),skip,engine::answer,message->{
                if (!engine.safeProjectText(message))
                    throw new IllegalArgumentException("回答可能含密钥，请移除后再提交");
                engine.sendChoice(message);
                if (!engine.engineBusy) ui.toast("尚未发送，请检查连接和配置");
                return engine.engineBusy;
            })) {
                dismiss();
                engine.change();
            }
        } catch (IllegalArgumentException invalid) { ui.toast(invalid.getMessage()); }
    }
}
