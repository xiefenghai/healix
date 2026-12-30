package com.healix.agent.llm;

import com.fasterxml.jackson.databind.JsonNode;
import com.healix.common.exception.BusinessException;
import com.healix.common.util.JsonUtils;
import java.time.Duration;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.client.ClientHttpRequestFactories;
import org.springframework.boot.web.client.ClientHttpRequestFactorySettings;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.MediaType;
import org.springframework.http.client.MultipartBodyBuilder;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

/**
 * DeepSeek 语音转文字：POST /v1/tools/asr。整段音频一次返回全文。
 */
@Slf4j
@Component
public class DeepSeekAsrClient {

    private final RestClient restClient;
    private final boolean ready;

    public DeepSeekAsrClient(
            @Value("${healix.agent.api-key:${DEEPSEEK_API_KEY:${spring.ai.openai.api-key:}}}") String apiKey,
            @Value("${healix.agent.base-url:${DEEPSEEK_BASE_URL:${spring.ai.openai.base-url:https://api.deepseek.com}}}")
                    String baseUrl,
            @Value("${healix.agent.timeout-seconds:60}") int timeoutSeconds) {
        this.ready = StringUtils.hasText(apiKey) && !apiKey.contains("placeholder");
        Duration timeout = Duration.ofSeconds(Math.max(15, timeoutSeconds));
        this.restClient = RestClient.builder()
                .baseUrl(normalizeAsrBaseUrl(baseUrl))
                .requestFactory(ClientHttpRequestFactories.get(
                        ClientHttpRequestFactorySettings.DEFAULTS.withConnectTimeout(timeout).withReadTimeout(timeout)))
                .defaultHeader("Authorization", "Bearer " + (apiKey == null ? "" : apiKey))
                .build();
    }

    public boolean isReady() {
        return ready;
    }

    public AsrTranscript transcribe(byte[] wavBytes) {
        if (!ready) {
            throw new BusinessException("语音识别未开通，请配置 DEEPSEEK_API_KEY");
        }
        MultipartBodyBuilder builder = new MultipartBodyBuilder();
        builder.part("file", new ByteArrayResource(wavBytes) {
                    @Override
                    public String getFilename() {
                        return "speech.wav";
                    }
                })
                .contentType(MediaType.parseMediaType("audio/wav"));

        long started = System.currentTimeMillis();
        try {
            String raw = restClient
                    .post()
                    .uri("/tools/asr")
                    .contentType(MediaType.MULTIPART_FORM_DATA)
                    .body(builder.build())
                    .retrieve()
                    .body(String.class);
            AsrTranscript transcript = parse(raw);
            log.info(
                    "[ASR] success elapsedMs={} durationMs={} textChars={}",
                    System.currentTimeMillis() - started,
                    transcript.durationMs(),
                    transcript.text() == null ? 0 : transcript.text().length());
            return transcript;
        } catch (RestClientResponseException ex) {
            log.warn("[ASR] httpStatus={} elapsedMs={}", ex.getStatusCode().value(), System.currentTimeMillis() - started);
            throw new BusinessException(userMessage(ex.getStatusCode().value()));
        } catch (BusinessException ex) {
            throw ex;
        } catch (Exception ex) {
            log.warn("[ASR] failed elapsedMs={} type={}", System.currentTimeMillis() - started, ex.getClass().getSimpleName());
            throw new BusinessException("语音识别失败，请稍后重试");
        }
    }

    private static AsrTranscript parse(String raw) {
        if (!StringUtils.hasText(raw)) {
            throw new BusinessException("语音识别结果为空");
        }
        JsonNode root = JsonUtils.readTree(raw);
        String text = root.path("text").asText("");
        int durationMs = root.path("duration_ms").asInt(0);
        return new AsrTranscript(text == null ? "" : text.trim(), durationMs);
    }

    private static String userMessage(int status) {
        return switch (status) {
            case 400 -> "录音格式无法识别，请重新说一遍";
            case 413 -> "录音文件过大，请缩短后再试";
            case 429 -> "语音识别繁忙，请稍后重试";
            case 503, 504 -> "语音识别暂时不可用，请稍后重试";
            default -> "语音识别失败，请稍后重试";
        };
    }

    static String normalizeAsrBaseUrl(String baseUrl) {
        String url = baseUrl == null ? "" : baseUrl.trim();
        while (url.endsWith("/")) {
            url = url.substring(0, url.length() - 1);
        }
        if (!url.endsWith("/v1")) {
            url = url + "/v1";
        }
        return url;
    }

    public record AsrTranscript(String text, int durationMs) {}
}
