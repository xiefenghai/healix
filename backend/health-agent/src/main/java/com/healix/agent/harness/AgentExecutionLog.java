package com.healix.agent.harness;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;

/**
 * 结构化执行日志（设计 9.1 / 7.3.1）。普通业务日志不写完整堆栈与敏感原文。
 *
 * <p>可选 {@link AgentExecutionLogObserver} 为观测旁路；注册与否不影响日志格式与级别。
 * 回调异常一律吞掉，不得改变业务路径。
 */
public final class AgentExecutionLog {

    private static final Logger LOG = LoggerFactory.getLogger("com.healix.agent.harness");
    /** 受控异常通道：完整堆栈仅走此 logger。 */
    private static final Logger DIAG = LoggerFactory.getLogger("com.healix.agent.harness.diag");

    private static final Pattern PHONE = Pattern.compile("(?<!\\d)(?:1[3-9]\\d{9})(?!\\d)");
    private static final Pattern ID_CARD = Pattern.compile("(?<!\\d)(\\d{17}[\\dXx]|\\d{15})(?!\\d)");

    private static volatile AgentExecutionLogObserver observer;

    private AgentExecutionLog() {}

    /** 注册或清除观测旁路。传 null 清除。 */
    public static void setObserver(AgentExecutionLogObserver next) {
        observer = next;
    }

    /** 当前观察者；测试用。 */
    public static AgentExecutionLogObserver getObserver() {
        return observer;
    }

    public static void info(String event, Map<String, ?> fields) {
        LOG.info(format(event, fields));
        notifyObserver("INFO", event, fields);
    }

    public static void warn(String event, Map<String, ?> fields) {
        LOG.warn(format(event, fields));
        notifyObserver("WARN", event, fields);
    }

    public static void error(String event, Map<String, ?> fields) {
        LOG.error(format(event, fields));
        notifyObserver("ERROR", event, fields);
    }

    /** 受控通道：写完整堆栈；生产应单独配置，默认不进入业务检索。 */
    public static void diag(String event, Map<String, ?> fields, Throwable error) {
        if (error == null) {
            DIAG.error(format(event, fields));
        } else {
            DIAG.error(format(event, fields), error);
        }
    }

    public static String redact(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        String s = raw;
        if (s.length() > 200) {
            s = s.substring(0, 200) + "…";
        }
        s = PHONE.matcher(s).replaceAll("[REDACTED_PHONE]");
        s = ID_CARD.matcher(s).replaceAll("[REDACTED_ID]");
        // 粗粒度内部信息（对齐 §7.3 消息安全词表）
        for (String token : new String[] {
            "jdbc:",
            "API Key",
            "api-key",
            "apiKey",
            "healix.",
            ".yml",
            "at com.",
            "at org.",
            ".java:",
            "请配置",
            "VISION_",
            "Duplicate entry",
            "select ",
            "insert ",
            "update "
        }) {
            if (s.contains(token)) {
                return "[REDACTED]";
            }
        }
        if (s.contains("http://") || s.contains("https://") || s.contains("\\\\")) {
            return "[REDACTED]";
        }
        return s;
    }

    /** 普通业务日志记录异常：只写类型与脱敏 message，完整堆栈走 {@link #diag}。 */
    public static void warnException(String event, Map<String, ?> baseFields, Throwable error) {
        Map<String, Object> fields = new LinkedHashMap<>();
        if (baseFields != null) {
            fields.putAll(baseFields);
        }
        if (error != null) {
            Throwable root = AgentErrors.unwrap(error);
            fields.put("exceptionClass", root.getClass().getSimpleName());
            if (root instanceof AgentExecutionAbortedException aborted && aborted.reason() != null) {
                fields.put("abortReason", aborted.reason().name());
            }
            String safe = AgentErrors.sanitizeLogMessage(root.getMessage());
            if (safe != null && !safe.isBlank()) {
                fields.put("errorMessage", safe);
            }
            fields.put("causeChain", AgentErrors.sanitizeCauseChain(error));
        }
        warn(event, fields);
    }

    private static void notifyObserver(String level, String event, Map<String, ?> fields) {
        AgentExecutionLogObserver o = observer;
        if (o == null) {
            return;
        }
        try {
            o.onEvent(level, event, fields);
        } catch (Throwable ignored) {
            // 观测失败不得影响 Harness / 业务
        }
    }

    private static String format(String event, Map<String, ?> fields) {
        StringBuilder sb = new StringBuilder(128);
        sb.append("agent event=").append(event);
        String trace = MDC.get(AgentExecutionContext.MDC_TRACE_ID);
        if (trace != null && !trace.isBlank()) {
            // 公共字段里也会带；此处保证无 %X 配置时仍可见
            sb.append(" mdcTraceId=").append(trace);
        }
        if (fields != null) {
            for (Map.Entry<String, ?> e : fields.entrySet()) {
                if (e.getKey() == null || e.getValue() == null) {
                    continue;
                }
                sb.append(' ').append(e.getKey()).append('=').append(stringify(e.getValue()));
            }
        }
        return sb.toString();
    }

    private static String stringify(Object v) {
        if (v instanceof String s) {
            return s.contains(" ") ? '"' + s + '"' : s;
        }
        return String.valueOf(v);
    }

    public static Map<String, Object> base(AgentExecutionContext ctx) {
        Map<String, Object> m = new LinkedHashMap<>();
        if (ctx == null) {
            return m;
        }
        m.put("traceId", ctx.traceId());
        m.put("executionId", ctx.executionId());
        m.put("agentType", ctx.agentType());
        if (ctx.sessionId() != null) {
            m.put("sessionId", ctx.sessionId());
        }
        m.put("ts", System.currentTimeMillis());
        return m;
    }
}
