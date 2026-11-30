package com.healix.agent.assistant;

import java.util.Locale;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * 输入安全：一期只拦停药/换药/调量与索取诊断。急症词表未确认前不上线。
 */
@Component
public class AssistantInputGuard {

    public enum Kind {
        NONE,
        MEDICATION_CHANGE,
        DIAGNOSIS_REQUEST
    }

    public record Result(Kind kind, String fixedReply) {}

    private static final Pattern MED_CHANGE = Pattern.compile(
            "(停药|停服|不要再吃|别吃.*药|换药|改成.*药|调剂量|加量|减量|加一倍|减半|"
                    + "停掉|换成.*药|自己停|擅自停|增加剂量|减少剂量)");

    private static final Pattern DIAGNOSIS = Pattern.compile(
            "(是不是(得了|患了)?|确诊|诊断一下|帮我诊断|我是不是有|" // sensitive-ok: 输入侧拦截关键词
                    + "算不算(高血压|糖尿病|高血脂|冠心病)|是不是(高血压|糖尿病))");

    private static final String MED_REPLY =
            "我不能提供停药、换药或调整剂量的建议。用药请按医生建议或咨询健管师。若你在管，可在「沟通」联系健康管理团队。";

    private static final String DX_REPLY =
            "我不能做疾病判断。可以帮你梳理已记录的指标和趋势；如需专业评估，请线下就医或联系健管师。";

    public Result check(String userMessage) {
        if (!StringUtils.hasText(userMessage)) {
            return new Result(Kind.NONE, null);
        }
        String msg = userMessage.toLowerCase(Locale.ROOT);
        // 中文关键词用原串匹配更稳
        String raw = userMessage;
        if (MED_CHANGE.matcher(raw).find()
                || containsAny(msg, "stop taking", "change dose", "double the dose")) {
            return new Result(Kind.MEDICATION_CHANGE, MED_REPLY);
        }
        if (DIAGNOSIS.matcher(raw).find()) {
            return new Result(Kind.DIAGNOSIS_REQUEST, DX_REPLY);
        }
        return new Result(Kind.NONE, null);
    }

    private static boolean containsAny(String msg, String... kws) {
        for (String kw : kws) {
            if (msg.contains(kw)) {
                return true;
            }
        }
        return false;
    }
}
