package com.healix.agent.harness;

import com.healix.common.exception.BusinessException;
import com.healix.common.exception.UnauthorizedException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.UndeclaredThrowableException;
import java.util.Locale;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.regex.Pattern;
import org.springframework.util.StringUtils;

/**
 * 异常解包、分类与安全文案（设计 §7.3）。
 * 中断类原样抛出；权限/业务/未知转为安全字符串，不泄漏敏感信息。
 */
public final class AgentErrors {

    public enum Kind {
        ABORT,
        PERMISSION,
        BUSINESS,
        UNKNOWN
    }

    public record Classified(Kind kind, Throwable root, AgentAbortReason abortReason, Integer errorCode) {}

    private static final Pattern PHONE = Pattern.compile("(?<!\\d)(?:1[3-9]\\d{9})(?!\\d)");
    private static final Pattern ID_CARD = Pattern.compile("(?<!\\d)(\\d{17}[\\dXx]|\\d{15})(?!\\d)");

    private static final String[] UNSAFE_TOKENS = {
        "请配置",
        "API Key",
        "api-key",
        "apiKey",
        "profile",
        ".yml",
        "healix.",
        "VISION_",
        "http://",
        "https://",
        "jdbc:",
        "Exception",
        "at com.",
        "at org.",
        ".java:",
        "SQL",
        "select ",
        "insert ",
        "update ",
        " from ",
        "Duplicate entry",
        "Table",
        "column"
    };

    public static final String STAFF_ABORT_GENERIC = "这一步没能完成，请换个说法或点上方能力。";
    public static final String STAFF_CONTEXT = "会话状态异常，请重新发送。";
    public static final String STAFF_DEADLINE = "这次处理时间较长，已停止后续步骤。";
    public static final String STAFF_CLIENT_GONE = "连接已中断，已停止后续步骤。";
    public static final String PATIENT_UNAVAILABLE = "助手暂时无法回答，请稍后重试";
    public static final String PERMISSION_TOOL = "ERROR: 没有权限执行这个操作。";
    public static final String ACTION_CLAIM_REWRITE =
            "这一步还没有执行。需要的话可以点上方对应能力，或直接说明要做什么。";

    private AgentErrors() {}

    public static Throwable unwrap(Throwable error) {
        Throwable current = error;
        for (int i = 0; i < 10 && current != null; i++) {
            if (current instanceof InvocationTargetException invocation && invocation.getCause() != null) {
                current = invocation.getCause();
                continue;
            }
            if (current instanceof UndeclaredThrowableException undeclared && undeclared.getCause() != null) {
                current = undeclared.getCause();
                continue;
            }
            if (current instanceof CompletionException completion && completion.getCause() != null) {
                current = completion.getCause();
                continue;
            }
            if (current instanceof ExecutionException execution && execution.getCause() != null) {
                current = execution.getCause();
                continue;
            }
            break;
        }
        return current == null ? error : current;
    }

    public static Classified classify(Throwable error) {
        Throwable root = unwrap(error);
        if (root instanceof AgentExecutionAbortedException aborted) {
            return new Classified(Kind.ABORT, root, aborted.reason(), null);
        }
        if (root instanceof UnauthorizedException unauthorized) {
            return new Classified(Kind.PERMISSION, root, null, unauthorized.getCode());
        }
        // 避免 health-agent 强依赖 spring-security；按类名识别 AccessDeniedException
        if (root != null && "org.springframework.security.access.AccessDeniedException"
                .equals(root.getClass().getName())) {
            return new Classified(Kind.PERMISSION, root, null, 403);
        }
        if (root instanceof BusinessException business) {
            int code = business.getCode();
            if (code == 401 || code == 403) {
                return new Classified(Kind.PERMISSION, root, null, code);
            }
            return new Classified(Kind.BUSINESS, root, null, code);
        }
        return new Classified(Kind.UNKNOWN, root, null, null);
    }

    /** 给模型的工具结果字符串。中断类应在调用前被识别并原样抛出。 */
    public static String toolResult(Throwable error, String label) {
        Classified c = classify(error);
        if (c.kind() == Kind.ABORT && c.root() instanceof AgentExecutionAbortedException aborted) {
            throw aborted;
        }
        if (c.kind() == Kind.PERMISSION) {
            return PERMISSION_TOOL;
        }
        String safeLabel = StringUtils.hasText(label) ? label.trim() : "这一步";
        if (c.kind() == Kind.BUSINESS) {
            String msg = c.root().getMessage();
            if (isSafeMessage(msg)) {
                return "ERROR: " + msg.trim();
            }
            return "ERROR: " + safeLabel + "暂时没有完成，请稍后重试。";
        }
        return "ERROR: " + safeLabel + "暂时没有完成，请稍后重试。";
    }

    /** 给用户的安全文案（B/C 入口与 Runner）。 */
    public static String userText(Throwable error, String label) {
        Classified c = classify(error);
        if (c.kind() == Kind.ABORT) {
            return abortUserText(c.abortReason());
        }
        if (c.kind() == Kind.PERMISSION) {
            return "没有权限执行这个操作。";
        }
        String safeLabel = StringUtils.hasText(label) ? label.trim() : "这一步";
        if (c.kind() == Kind.BUSINESS) {
            String msg = c.root().getMessage();
            if (isSafeMessage(msg)) {
                return msg.trim();
            }
            return safeLabel + "暂时没有完成，请稍后重试。";
        }
        return safeLabel + "暂时没有完成，请稍后重试。";
    }

    public static String abortUserText(AgentAbortReason reason) {
        if (reason == null) {
            return STAFF_ABORT_GENERIC;
        }
        return switch (reason) {
            case CONTEXT_MISSING, CONTEXT_MISMATCH -> STAFF_CONTEXT;
            case DEADLINE -> STAFF_DEADLINE;
            case CLIENT_GONE, SSE_TIMEOUT -> STAFF_CLIENT_GONE;
            case TOOL_NOT_FOUND, TOOL_NOT_ALLOWED, PLANNER_REQUESTS, TOOL_ROUNDS, TOOL_CALLS -> STAFF_ABORT_GENERIC;
            default -> STAFF_ABORT_GENERIC;
        };
    }

    public static String abortUserTextPatient(AgentAbortReason reason) {
        if (reason == AgentAbortReason.CONTEXT_MISSING || reason == AgentAbortReason.CONTEXT_MISMATCH) {
            return PATIENT_UNAVAILABLE;
        }
        return PATIENT_UNAVAILABLE;
    }

    /** 面向模型/用户文案的消息安全判定（§7.3 词表）。 */
    public static boolean isSafeMessage(String message) {
        if (!StringUtils.hasText(message)) {
            return false;
        }
        String msg = message.trim();
        if (msg.length() > 200) {
            return false;
        }
        String lower = msg.toLowerCase(Locale.ROOT);
        for (String token : UNSAFE_TOKENS) {
            if (token.equals("SQL") || token.equals("Table") || token.equals("column") || token.equals("Exception")) {
                if (msg.contains(token)) {
                    return false;
                }
            } else if (msg.contains(token) || lower.contains(token.toLowerCase(Locale.ROOT))) {
                return false;
            }
        }
        if (msg.startsWith("/") && msg.indexOf('/', 1) > 0) {
            return false;
        }
        if (msg.contains("\\\\")) {
            return false;
        }
        if (PHONE.matcher(msg).find() || ID_CARD.matcher(msg).find()) {
            return false;
        }
        return true;
    }

    /** 普通业务日志用：脱敏 message；不可靠则返回空。 */
    public static String sanitizeLogMessage(String message) {
        if (!StringUtils.hasText(message)) {
            return "";
        }
        String redacted = AgentExecutionLog.redact(message);
        if ("[REDACTED]".equals(redacted) || !StringUtils.hasText(redacted)) {
            return "";
        }
        if (!isSafeMessage(redacted) && redacted.length() > 80) {
            return "";
        }
        return redacted;
    }

    /** 沿 cause 链收集可日志字段：仅 exceptionClass；message 已脱敏。 */
    public static String sanitizeCauseChain(Throwable error) {
        StringBuilder sb = new StringBuilder();
        Throwable current = error;
        for (int i = 0; i < 10 && current != null; i++) {
            if (sb.length() > 0) {
                sb.append(" <- ");
            }
            sb.append(current.getClass().getSimpleName());
            String safe = sanitizeLogMessage(current.getMessage());
            if (StringUtils.hasText(safe)) {
                sb.append('(').append(safe).append(')');
            }
            current = current.getCause();
        }
        return sb.toString();
    }

    public static boolean isAbort(Throwable error) {
        return classify(error).kind() == Kind.ABORT;
    }
}
