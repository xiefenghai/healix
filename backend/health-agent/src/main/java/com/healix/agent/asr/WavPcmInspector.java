package com.healix.agent.asr;

import com.healix.common.exception.BusinessException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Set;

/**
 * 校验 DeepSeek ASR 可接收的 16-bit PCM WAV，并读出时长。
 */
public final class WavPcmInspector {

    private static final Set<Integer> ALLOWED_RATES = Set.of(8000, 16000, 22050, 24000, 32000, 44100, 48000);

    private WavPcmInspector() {}

    public record WavInfo(int sampleRate, int channels, int bitsPerSample, int dataBytes, int durationMs) {}

    public static WavInfo inspect(byte[] bytes) {
        if (bytes == null || bytes.length < 44) {
            throw new BusinessException("请上传完整的 WAV 录音");
        }
        if (!asciiEquals(bytes, 0, "RIFF") || !asciiEquals(bytes, 8, "WAVE")) {
            throw new BusinessException("语音识别仅支持 WAV 录音");
        }

        Integer audioFormat = null;
        Integer channels = null;
        Integer sampleRate = null;
        Integer bitsPerSample = null;
        Integer dataBytes = null;

        int offset = 12;
        while (offset + 8 <= bytes.length) {
            String chunkId = ascii(bytes, offset, 4);
            int chunkSize = leInt(bytes, offset + 4);
            if (chunkSize < 0) {
                throw new BusinessException("WAV 录音格式无效");
            }
            int dataStart = offset + 8;
            if ("fmt ".equals(chunkId)) {
                if (chunkSize < 16 || dataStart + 16 > bytes.length) {
                    throw new BusinessException("WAV 录音格式无效");
                }
                audioFormat = leShort(bytes, dataStart);
                channels = leShort(bytes, dataStart + 2);
                sampleRate = leInt(bytes, dataStart + 4);
                bitsPerSample = leShort(bytes, dataStart + 14);
            } else if ("data".equals(chunkId)) {
                dataBytes = Math.min(chunkSize, Math.max(0, bytes.length - dataStart));
                break;
            }
            long next = (long) dataStart + chunkSize + (chunkSize & 1);
            if (next <= offset) {
                break;
            }
            offset = (int) next;
        }

        if (audioFormat == null || channels == null || sampleRate == null || bitsPerSample == null || dataBytes == null) {
            throw new BusinessException("WAV 录音缺少音频数据");
        }
        if (audioFormat != 1) {
            throw new BusinessException("语音识别仅支持 16-bit PCM WAV");
        }
        if (bitsPerSample != 16) {
            throw new BusinessException("语音识别仅支持 16-bit PCM WAV");
        }
        if (channels < 1 || channels > 2) {
            throw new BusinessException("语音识别仅支持单声道或双声道 WAV");
        }
        if (!ALLOWED_RATES.contains(sampleRate)) {
            throw new BusinessException("WAV 采样率不受支持");
        }
        if (dataBytes < channels * 2) {
            throw new BusinessException("录音太短，请重新说一遍");
        }

        int bytesPerSecond = sampleRate * channels * 2;
        int durationMs = (int) Math.max(1, Math.round(dataBytes * 1000.0 / bytesPerSecond));
        return new WavInfo(sampleRate, channels, bitsPerSample, dataBytes, durationMs);
    }

    private static boolean asciiEquals(byte[] bytes, int offset, String expected) {
        return expected.equals(ascii(bytes, offset, expected.length()));
    }

    private static String ascii(byte[] bytes, int offset, int length) {
        if (offset < 0 || offset + length > bytes.length) {
            return "";
        }
        return new String(bytes, offset, length, StandardCharsets.US_ASCII);
    }

    private static int leShort(byte[] bytes, int offset) {
        return ByteBuffer.wrap(bytes, offset, 2).order(ByteOrder.LITTLE_ENDIAN).getShort() & 0xffff;
    }

    private static int leInt(byte[] bytes, int offset) {
        return ByteBuffer.wrap(bytes, offset, 4).order(ByteOrder.LITTLE_ENDIAN).getInt();
    }
}
