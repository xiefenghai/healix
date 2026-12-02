package com.healix.agent.assistant;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** 输出禁词：否定语境下的拒答说明不应触发 PHRASE_BLOCK。 */
class AssistantReplyGuardPhraseTest {

    @Test
    void negationAroundDiagnosisShouldNotBlock() {
        assertFalse(AssistantReplyGuard.hasActiveForbiddenPhrase("我不能诊断为高血压，只能帮你看已有血压记录。"));
        assertFalse(AssistantReplyGuard.hasActiveForbiddenPhrase("禁止确诊，请线下就医。"));
    }

    @Test
    void activeDiagnosisShouldBlock() {
        assertTrue(AssistantReplyGuard.hasActiveForbiddenPhrase("根据数值，你得了高血压。"));
        assertTrue(AssistantReplyGuard.hasActiveForbiddenPhrase("可以判定为糖尿病前期。"));
    }

    @Test
    void negationAroundMedChangeShouldNotBlock() {
        assertFalse(AssistantReplyGuard.hasActiveForbiddenPhrase("我不能提供停药或换药建议，用药请遵医嘱。"));
        assertFalse(AssistantReplyGuard.hasActiveForbiddenPhrase("无法建议加量或减量。"));
        assertFalse(AssistantReplyGuard.hasActiveForbiddenPhrase("禁止停药/换药/调剂量建议。"));
        assertFalse(AssistantReplyGuard.hasActiveForbiddenPhrase("用药打卡进度（不做停药、换药或调剂量建议）"));
    }

    @Test
    void activeMedChangeShouldBlock() {
        assertTrue(AssistantReplyGuard.hasActiveForbiddenPhrase("建议你停药观察两天。"));
        assertTrue(AssistantReplyGuard.hasActiveForbiddenPhrase("可以把剂量加量到每天两次。"));
    }
}
