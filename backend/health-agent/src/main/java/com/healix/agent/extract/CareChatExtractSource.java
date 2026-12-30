package com.healix.agent.extract;

import java.time.LocalDateTime;

/**
 * 一条待提取的患者沟通消息。
 *
 * @param image 内容来自图片或报告附件，text 为识别得到的文字
 * @param file 附件是 PDF 报告
 */
public record CareChatExtractSource(
        String messageId, String text, LocalDateTime sentAt, boolean image, LocalDateTime extractedAt, boolean file) {

    public CareChatExtractSource(
            String messageId, String text, LocalDateTime sentAt, boolean image, LocalDateTime extractedAt) {
        this(messageId, text, sentAt, image, extractedAt, false);
    }
}
