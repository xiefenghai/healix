package com.healix.agent.asr;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.healix.agent.llm.DeepSeekAsrClient;
import com.healix.agent.llm.DeepSeekAsrClient.AsrTranscript;
import com.healix.common.exception.BusinessException;
import org.junit.jupiter.api.Test;

class AsrServiceTest {

    @Test
    void rejectsWhenDisabled() {
        DeepSeekAsrClient client = mock(DeepSeekAsrClient.class);
        AsrService service = new AsrService(client, false, 60, 5_242_880);
        BusinessException ex = assertThrows(
                BusinessException.class, () -> service.transcribe(WavPcmInspectorTest.pcmWav(16000, 1, 1600)));
        assertEquals("语音识别未开通", ex.getMessage());
        verify(client, never()).transcribe(any());
    }

    @Test
    void rejectsOverDuration() {
        DeepSeekAsrClient client = mock(DeepSeekAsrClient.class);
        when(client.isReady()).thenReturn(true);
        AsrService service = new AsrService(client, true, 1, 5_242_880);
        BusinessException ex = assertThrows(
                BusinessException.class, () -> service.transcribe(WavPcmInspectorTest.pcmWav(16000, 1, 32000)));
        assertTrue(ex.getMessage().contains("超过"));
        verify(client, never()).transcribe(any());
    }

    @Test
    void forwardsValidWav() {
        DeepSeekAsrClient client = mock(DeepSeekAsrClient.class);
        when(client.isReady()).thenReturn(true);
        when(client.transcribe(any())).thenReturn(new AsrTranscript("今早血压一百三八", 1200));
        AsrService service = new AsrService(client, true, 60, 5_242_880);
        AsrTranscript out = service.transcribe(WavPcmInspectorTest.pcmWav(16000, 1, 16000));
        assertEquals("今早血压一百三八", out.text());
        verify(client).transcribe(any());
    }
}
