package com.healix.agent.llm;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.healix.agent.llm.LlmClient.ChatTurn;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * A6 签收修正：LlmClient 普通业务日志不得泄漏 Prompt / 回复 / 堆栈原文。
 */
class LlmClientLogSafetyTest {

    private ListAppender<ILoggingEvent> appender;
    private Logger logger;

    @BeforeEach
    void attachAppender() {
        logger = (Logger) LoggerFactory.getLogger(LlmClient.class);
        appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void detachAppender() {
        logger.detachAppender(appender);
        appender.stop();
    }

    @Test
    void requestAndReturnMetaNeverContainPromptOrReplyBody() throws Exception {
        LlmClient client = newClient(false, false);
        Method req = LlmClient.class.getDeclaredMethod("logLlmRequestMeta", String.class, List.class);
        req.setAccessible(true);
        req.invoke(
                null,
                "deepseek-chat",
                List.of(SystemMessage.from("秘密系统提示含血压120"), UserMessage.from("患者张三血糖8.2")));

        Method ret = LlmClient.class.getDeclaredMethod("logLlmReturnMeta", String.class, LlmResponse.class);
        ret.setAccessible(true);
        ret.invoke(null, "deepseek-chat", new LlmResponse("根据记录，你的血压是120/80。", true, 10, 20));

        String joined = joinedMessages();
        assertTrue(joined.contains("request-meta"));
        assertTrue(joined.contains("response-meta"));
        assertFalse(joined.contains("秘密系统提示"));
        assertFalse(joined.contains("血糖8.2"));
        assertFalse(joined.contains("120/80"));
        assertFalse(joined.contains("根据记录"));
    }

    @Test
    void logRequestTrueStillSuppressesRawPayload() throws Exception {
        LlmClient client = newClient(true, false);
        Method m = LlmClient.class.getDeclaredMethod(
                "logRequestPayload", String.class, String.class, String.class, String.class, List.class);
        m.setAccessible(true);
        m.invoke(
                client,
                "care-plan",
                "chat",
                "SYSTEM_PROMPT_SECRET_HEALIX",
                "USER_PROMPT_WITH_身份证110101199001011234",
                List.of(new ChatTurn("历史用户血压140", "历史助手回复")));

        Method resp = LlmClient.class.getDeclaredMethod(
                "logResponsePayload", String.class, String.class, LlmResponse.class);
        resp.setAccessible(true);
        resp.invoke(client, "care-plan", "chat", new LlmResponse("完整模型业务回复原文", true, 1, 2));

        String joined = joinedMessages();
        assertTrue(joined.contains("raw_payload_suppressed"));
        assertFalse(joined.contains("SYSTEM_PROMPT_SECRET"));
        assertFalse(joined.contains("110101199001011234"));
        assertFalse(joined.contains("历史用户血压140"));
        assertFalse(joined.contains("完整模型业务回复原文"));
    }

    @Test
    void logPayloadTruePrintsRawRequestAndResponse() throws Exception {
        LlmClient client = newClient(false, true);
        Method m = LlmClient.class.getDeclaredMethod(
                "logRequestPayload", String.class, String.class, String.class, String.class, List.class);
        m.setAccessible(true);
        m.invoke(
                client,
                "HEALTH_UNDERSTANDING",
                "chat",
                "SYSTEM_PROMPT_SECRET_HEALIX",
                "我最近一次体重是多少",
                List.of(new ChatTurn("历史用户", "历史助手")));

        Method resp = LlmClient.class.getDeclaredMethod(
                "logResponsePayload", String.class, String.class, LlmResponse.class);
        resp.setAccessible(true);
        resp.invoke(client, "HEALTH_UNDERSTANDING", "chat", new LlmResponse("完整模型业务回复原文", true, 1, 2));

        String joined = joinedMessages();
        assertTrue(joined.contains("request-payload"));
        assertTrue(joined.contains("response-payload"));
        assertTrue(joined.contains("SYSTEM_PROMPT_SECRET_HEALIX"));
        assertTrue(joined.contains("我最近一次体重是多少"));
        assertTrue(joined.contains("完整模型业务回复原文"));
    }

    @Test
    void logFailureOrdinaryLogHasNoStackOrRawMessage() throws Exception {
        LlmClient client = newClient(false, false);
        Method m = LlmClient.class.getDeclaredMethod(
                "logFailure", String.class, String.class, long.class, Exception.class, String.class);
        m.setAccessible(true);
        Exception boom = new IllegalStateException(
                "识图失败 jdbc:mysql://secret 手机13800138000",
                new RuntimeException("at com.healix.Foo.java:12"));
        m.invoke(client, "ocr", "vision", System.currentTimeMillis() - 5, boom, "vision-model");

        String joined = joinedMessages();
        assertTrue(joined.contains("exceptionClass=IllegalStateException") || joined.contains("IllegalStateException"));
        assertFalse(joined.contains("jdbc:mysql://secret"));
        assertFalse(joined.contains("13800138000"));
        assertFalse(joined.contains("at com.healix.Foo.java:12"));
        // slf4j 带 Throwable 参数时 formatted message 不含堆栈帧；确认未把 e 作为最后一参
        assertFalse(joined.contains("识图失败 jdbc"));
    }

    @Test
    void logRequestDefaultsFalseInMainAndDevYaml() throws Exception {
        Path appYml = Path.of("../health-app/src/main/resources/application.yml");
        Path devYml = Path.of("../health-app/src/main/resources/application-dev.yml");
        assertTrue(Files.exists(appYml), "missing " + appYml.toAbsolutePath());
        assertTrue(Files.exists(devYml), "missing " + devYml.toAbsolutePath());
        String yml = Files.readString(appYml);
        assertTrue(yml.contains("log-request: ${AGENT_LLM_LOG_REQUEST:false}")
                || yml.contains("log-request: false"));
        assertTrue(yml.contains("log-payload: ${AGENT_LLM_LOG_PAYLOAD:false}")
                || yml.contains("log-payload: false"));
        String dev = Files.readString(devYml);
        assertTrue(dev.contains("log-request: ${AGENT_LLM_LOG_REQUEST:false}"));
        assertFalse(dev.contains("AGENT_LLM_LOG_REQUEST:true"));
        assertTrue(dev.contains("log-payload: ${AGENT_LLM_LOG_PAYLOAD:true}"));
        LlmClient client = newClient(false, false);
        assertFalse((Boolean) ReflectionTestUtils.getField(client, "logRequest"));
        assertFalse((Boolean) ReflectionTestUtils.getField(client, "logPayload"));
    }

    private static LlmClient newClient(boolean logRequest, boolean logPayload) {
        LlmClient client = new LlmClient(null, null, null);
        ReflectionTestUtils.setField(client, "logRequest", logRequest);
        ReflectionTestUtils.setField(client, "logPayload", logPayload);
        ReflectionTestUtils.setField(client, "provider", "test");
        ReflectionTestUtils.setField(client, "chatModelName", "test-model");
        ReflectionTestUtils.setField(client, "enabled", false);
        return client;
    }

    private String joinedMessages() {
        StringBuilder sb = new StringBuilder();
        for (ILoggingEvent event : appender.list) {
            sb.append(event.getFormattedMessage()).append('\n');
        }
        return sb.toString();
    }
}
