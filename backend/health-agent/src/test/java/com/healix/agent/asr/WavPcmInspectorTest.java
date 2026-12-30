package com.healix.agent.asr;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.healix.common.exception.BusinessException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class WavPcmInspectorTest {

    @Test
    void readsSixteenKhzMonoDuration() {
        byte[] wav = pcmWav(16000, 1, 16000);
        WavPcmInspector.WavInfo info = WavPcmInspector.inspect(wav);
        assertEquals(16000, info.sampleRate());
        assertEquals(1, info.channels());
        assertEquals(16, info.bitsPerSample());
        assertEquals(1000, info.durationMs());
    }

    @Test
    void rejectsWebmHeader() {
        byte[] webm = new byte[64];
        webm[0] = 0x1A;
        BusinessException ex = assertThrows(BusinessException.class, () -> WavPcmInspector.inspect(webm));
        assertTrue(ex.getMessage().contains("WAV"));
    }

    @Test
    void rejectsTooShortPayload() {
        BusinessException ex = assertThrows(BusinessException.class, () -> WavPcmInspector.inspect(new byte[10]));
        assertTrue(ex.getMessage().contains("WAV"));
    }

    static byte[] pcmWav(int sampleRate, int channels, int frames) {
        int dataBytes = frames * channels * 2;
        ByteBuffer buf = ByteBuffer.allocate(44 + dataBytes).order(ByteOrder.LITTLE_ENDIAN);
        buf.put("RIFF".getBytes(StandardCharsets.US_ASCII));
        buf.putInt(36 + dataBytes);
        buf.put("WAVE".getBytes(StandardCharsets.US_ASCII));
        buf.put("fmt ".getBytes(StandardCharsets.US_ASCII));
        buf.putInt(16);
        buf.putShort((short) 1);
        buf.putShort((short) channels);
        buf.putInt(sampleRate);
        buf.putInt(sampleRate * channels * 2);
        buf.putShort((short) (channels * 2));
        buf.putShort((short) 16);
        buf.put("data".getBytes(StandardCharsets.US_ASCII));
        buf.putInt(dataBytes);
        buf.put(new byte[dataBytes]);
        return buf.array();
    }
}
