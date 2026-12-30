package com.healix.agent.asr;

import com.healix.agent.llm.DeepSeekAsrClient;
import com.healix.agent.llm.DeepSeekAsrClient.AsrTranscript;
import com.healix.common.exception.BusinessException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * 驾驶舱语音输入：校验 WAV 后调用 DeepSeek ASR，音频不落库。
 */
@Service
public class AsrService {

    private final DeepSeekAsrClient asrClient;
    private final boolean enabled;
    private final int maxDurationSeconds;
    private final int maxBytes;

    public AsrService(
            DeepSeekAsrClient asrClient,
            @Value("${healix.agent.asr.enabled:true}") boolean enabled,
            @Value("${healix.agent.asr.max-duration-seconds:60}") int maxDurationSeconds,
            @Value("${healix.agent.asr.max-bytes:5242880}") int maxBytes) {
        this.asrClient = asrClient;
        this.enabled = enabled;
        this.maxDurationSeconds = Math.max(1, maxDurationSeconds);
        this.maxBytes = Math.max(1024, maxBytes);
    }

    public AsrTranscript transcribe(byte[] wavBytes) {
        if (!enabled) {
            throw new BusinessException("语音识别未开通");
        }
        if (!asrClient.isReady()) {
            throw new BusinessException("语音识别未开通，请配置 DEEPSEEK_API_KEY");
        }
        if (wavBytes == null || wavBytes.length == 0) {
            throw new BusinessException("请先录一段语音");
        }
        if (wavBytes.length > maxBytes) {
            throw new BusinessException("录音文件过大，请缩短后再试");
        }
        WavPcmInspector.WavInfo info = WavPcmInspector.inspect(wavBytes);
        if (info.durationMs() > maxDurationSeconds * 1000L) {
            throw new BusinessException("录音超过 " + maxDurationSeconds + " 秒，请缩短后再试");
        }
        return asrClient.transcribe(wavBytes);
    }
}
