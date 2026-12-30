package com.healix.agent.carechat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.healix.agent.carechat.CareChatExtractService.ExtractPreview;
import com.healix.agent.extract.ChatExtractCard;
import com.healix.agent.extract.ChatExtractRow;
import com.healix.agent.extract.ChatExtractService;
import com.healix.agent.llm.LlmClient;
import com.healix.agent.llm.LlmResponse;
import com.healix.agent.log.AgentInteractionLog;
import com.healix.agent.log.AgentInteractionLogMapper;
import com.healix.agent.memory.AgentConversationService;
import com.healix.agent.support.AiUsageGuard;
import com.healix.common.exception.BusinessException;
import com.healix.core.archive.dto.ArchiveViewDto;
import com.healix.core.archive.service.ArchiveAccessService;
import com.healix.core.archive.service.BasicArchiveService;
import com.healix.core.carechat.dto.CareChatMessageDto;
import com.healix.core.carechat.service.CareChatFacade;
import com.healix.core.govern.enums.FeatureFlagKeyEnum;
import com.healix.core.govern.enums.QuotaKeyEnum;
import com.healix.core.media.MediaFileDto;
import com.healix.core.media.MediaFileService;
import com.healix.core.media.MediaKind;
import com.healix.core.media.domain.MediaFile;
import com.healix.core.storage.ImageFileService;
import com.healix.core.vitals.domain.VitalRecord;
import com.healix.core.vitals.service.VitalService;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class CareChatExtractServiceTest {

    private static final LocalDateTime T = LocalDateTime.of(2026, 11, 25, 13, 50);

    private final CareChatFacade chat = mock(CareChatFacade.class);
    private final ArchiveAccessService access = mock(ArchiveAccessService.class);
    private final AgentConversationService conv = mock(AgentConversationService.class);
    private final ImageFileService images = mock(ImageFileService.class);
    private final LlmClient llm = mock(LlmClient.class);
    private final AiUsageGuard guard = mock(AiUsageGuard.class);
    private final AgentInteractionLogMapper logs = mock(AgentInteractionLogMapper.class);
    private final BasicArchiveService archive = mock(BasicArchiveService.class);
    private final VitalService vitals = mock(VitalService.class);
    private final ChatExtractService extract = new ChatExtractService(llm, archive, vitals, conv, access, chat);
    private final MediaFileService media = mock(MediaFileService.class);
    private final CareChatExtractService service =
            new CareChatExtractService(chat, access, extract, conv, images, llm, guard, logs, media);

    @BeforeEach
    void setUp() {
        when(llm.isEnabled()).thenReturn(true);
        when(archive.get("t", "p")).thenReturn(new ArchiveViewDto());
    }

    private static CareChatMessageDto msg(String id, String type, String content, LocalDateTime at) {
        CareChatMessageDto m = new CareChatMessageDto();
        m.setId(id);
        m.setThreadId("th");
        m.setSenderType(type);
        m.setContentType("TEXT");
        m.setContent(content);
        m.setGmtCreated(at);
        return m;
    }

    private void history(CareChatMessageDto... desc) {
        when(chat.listHistoryForStaff(eq("t"), eq("o"), eq("p"), isNull(), anyInt())).thenReturn(List.of(desc));
    }

    private void model(String json) {
        when(llm.chatWithoutThinking(anyString(), anyString(), anyString())).thenReturn(new LlmResponse(json, true, 100, 20));
    }

    private static String bp(String quote) {
        return "{\"target\":\"VITAL\",\"code\":\"BLOOD_PRESSURE\",\"systolic\":130,\"diastolic\":85,\"quote\":\"" + quote + "\"}";
    }

    @Test
    void resolvesDatesPerMessageAndSkipsExtracted() {
        CareChatMessageDto done = msg("m3", "PATIENT", "体重 70kg", T.plusDays(2));
        done.setExtracted(true);
        history(msg("s1", "STAFF", "收到", T.plusDays(3)), done,
                msg("m2", "PATIENT", "昨天 8:00 空腹血糖 6.5", T.plusDays(1)),
                msg("m1", "PATIENT", "今天血压 130/85", T));
        model("{\"items\":[" + bp("今天血压 130/85")
                + ",{\"target\":\"VITAL\",\"code\":\"BLOOD_GLUCOSE\",\"value\":6.5,\"quote\":\"昨天 8:00 空腹血糖 6.5\"}],"
                + "\"ignored\":[{\"quote\":\"在吃降压药\",\"reason\":\"MEDICATION\"}]}");

        ExtractPreview r = service.extract("t", "o", "p", "s", null, 6);
        assertEquals(2, r.messageCount());
        assertEquals(List.of("已跳过 1 条已入档的消息"), r.notices());
        ChatExtractRow first = r.card().getItems().get(0);
        assertEquals("m1", first.getSourceMessageId());
        assertEquals("2026-11-25T13:50", first.getMeasuredAt());
        assertTrue(first.isTimeFromMessage());
        ChatExtractRow second = r.card().getItems().get(1);
        assertEquals("m2", second.getSourceMessageId());
        assertEquals("2026-11-25T08:00", second.getMeasuredAt());
        assertFalse(second.isTimeFromMessage());
        assertEquals("MEDICATION", r.card().getIgnored().get(0).getReason());

        verify(guard).check("t", FeatureFlagKeyEnum.AI_STAFF_COPILOT, QuotaKeyEnum.AI_CALL_MONTHLY);
        verify(conv).appendCareChatExtract("t", "o", "s", "p", r.card());
        ArgumentCaptor<AgentInteractionLog> row = ArgumentCaptor.forClass(AgentInteractionLog.class);
        verify(logs).insert(row.capture());
        assertEquals(100, row.getValue().getPromptTokens());
    }

    @Test
    void summaryCardMatchingExistingRecordIsDuplicate() {
        history(msg("m1", "PATIENT", "📊 今日健康数据摘要\n体重：65kg", T));
        model("{\"items\":[{\"target\":\"VITAL\",\"code\":\"WEIGHT\",\"value\":65,\"quote\":\"体重：65kg\"}]}");
        VitalRecord v = new VitalRecord();
        v.setValue(new BigDecimal("65.00"));
        v.setRecordedAt(T.minusDays(10));
        when(vitals.list(eq("t"), eq("p"), eq("WEIGHT"), any(), any())).thenReturn(List.of(v));

        ChatExtractRow row = service.extract("t", "o", "p", "s", List.of("m1"), null).card().getItems().get(0);
        assertEquals("DUPLICATE", row.getStatus());
    }

    @Test
    void emptyResultIsNotStored() {
        history(msg("m1", "PATIENT", "你好", T));
        model("{\"items\":[],\"ignored\":[]}");
        ExtractPreview r = service.extract("t", "o", "p", "s", List.of("m1"), null);
        assertTrue(r.enabled());
        assertTrue(r.card().getItems().isEmpty());
        verify(conv, never()).appendCareChatExtract(any(), any(), any(), any(), any());
    }

    @Test
    void rejectsForeignAndStaffMessages() {
        history(msg("s1", "STAFF", "收到", T));
        assertThrows(BusinessException.class, () -> service.extract("t", "o", "p", "s", List.of("x"), null));
        assertThrows(BusinessException.class, () -> service.extract("t", "o", "p", "s", List.of("s1"), null));
        verify(guard, never()).check(any(), any(), any());
    }

    @Test
    void imageGoesThroughVision() {
        CareChatMessageDto img = msg("i1", "PATIENT", "exam/key.jpg", T);
        img.setContentType("IMAGE");
        history(img);

        ExtractPreview off = service.extract("t", "o", "p", "s", List.of("i1"), null);
        assertFalse(off.enabled());
        assertTrue(off.notices().get(0).contains("暂未开启识图"));
        verify(guard, never()).check(any(), any(), any());

        when(llm.isVisionEnabled()).thenReturn(true);
        when(images.open("t", "p", "exam/key.jpg"))
                .thenReturn(new ImageFileService.StoredFile(new byte[] {1}, "image/jpeg"));
        when(llm.chatWithImage(anyString(), anyString(), anyString(), anyString(), eq("image/jpeg")))
                .thenReturn(new LlmResponse("测量时间 2026/11/20 07:30\n血压 130/85 mmHg", true, 50, 5));
        model("{\"items\":[" + bp("血压 130/85 mmHg") + "]}");
        ChatExtractRow row = service.extract("t", "o", "p", "s", List.of("i1"), null).card().getItems().get(0);
        assertEquals("IMAGE", row.getSourceType());
        assertEquals("2026-11-20T07:30", row.getMeasuredAt());
        verify(guard).check("t", FeatureFlagKeyEnum.AI_OCR, QuotaKeyEnum.OCR_MONTHLY);
    }

    private CareChatMessageDto attachment(String id, MediaKind kind, String mime, byte[] body) {
        CareChatMessageDto m = msg(id, "PATIENT", "[附件]", T);
        m.setContentType(kind == MediaKind.IMAGE ? "IMAGE" : "FILE");
        m.setMediaFileId("f-" + id);
        MediaFileDto dto = new MediaFileDto();
        dto.setKind(kind.name());
        m.setMedia(dto);
        MediaFile f = new MediaFile();
        f.setId("f-" + id);
        when(media.requireOwned("t", "o", "p", "f-" + id)).thenReturn(f);
        when(media.read(f)).thenReturn(new MediaFileService.Content(body, mime, "a", kind));
        return m;
    }

    private static byte[] pdf(String line, int pages) throws Exception {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            for (int i = 0; i < pages; i++) {
                PDPage page = new PDPage();
                doc.addPage(page);
                if (line != null) {
                    try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                        cs.beginText();
                        cs.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                        cs.newLineAtOffset(50, 700);
                        cs.showText(line);
                        cs.endText();
                    }
                }
            }
            doc.save(out);
            return out.toByteArray();
        }
    }

    @Test
    void mediaImageGoesThroughVision() {
        history(attachment("i1", MediaKind.IMAGE, "image/png", new byte[] {1, 2}));
        when(llm.isVisionEnabled()).thenReturn(true);
        when(llm.chatWithImage(anyString(), anyString(), anyString(), eq("AQI="), eq("image/png")))
                .thenReturn(new LlmResponse("血压 130/85 mmHg", true, 50, 5));
        model("{\"items\":[" + bp("血压 130/85 mmHg") + "]}");
        ChatExtractRow row = service.extract("t", "o", "p", "s", List.of("i1"), null).card().getItems().get(0);
        assertEquals("IMAGE", row.getSourceType());
        verify(images, never()).open(any(), any(), any());
    }

    @Test
    void textPdfWorksWithoutVision() throws Exception {
        history(attachment("d1", MediaKind.PDF, "application/pdf",
                pdf("Health check report: blood pressure 130/85 mmHg", 1)));
        model("{\"items\":[" + bp("血压 130/85 mmHg") + "]}");
        when(llm.chatWithoutThinking(eq(CareChatExtractService.SCENE), anyString(),
                org.mockito.ArgumentMatchers.contains("130/85 mmHg")))
                .thenReturn(new LlmResponse("血压 130/85 mmHg", true, 50, 5));
        ChatExtractRow row = service.extract("t", "o", "p", "s", List.of("d1"), null).card().getItems().get(0);
        assertEquals("FILE", row.getSourceType());
        verify(guard, never()).check("t", FeatureFlagKeyEnum.AI_OCR, QuotaKeyEnum.OCR_MONTHLY);
    }

    @Test
    void scannedPdfIsRenderedForVision() throws Exception {
        history(attachment("d1", MediaKind.PDF, "application/pdf", pdf(null, 5)));
        ExtractPreview off = service.extract("t", "o", "p", "s", List.of("d1"), null);
        assertTrue(off.notices().get(0).contains("扫描版 PDF"));

        when(llm.isVisionEnabled()).thenReturn(true);
        when(llm.chatWithImages(anyString(), anyString(), anyString(),
                org.mockito.ArgumentMatchers.argThat(l -> l != null && l.size() == CareChatAttachmentReader.MAX_SCAN_PAGES)))
                .thenReturn(new LlmResponse("血压 130/85 mmHg", true, 50, 5));
        model("{\"items\":[" + bp("血压 130/85 mmHg") + "]}");
        ExtractPreview r = service.extract("t", "o", "p", "s", List.of("d1"), null);
        assertEquals("FILE", r.card().getItems().get(0).getSourceType());
        assertEquals(List.of("PDF 共 5 页，本次只读取了前 4 页"), r.notices());
        verify(guard).check("t", FeatureFlagKeyEnum.AI_OCR, QuotaKeyEnum.OCR_MONTHLY);
    }

    @Test
    void videoAndBrokenPdfAreSkipped() {
        history(attachment("v1", MediaKind.VIDEO, "video/mp4", new byte[] {1}),
                attachment("d1", MediaKind.PDF, "application/pdf", new byte[] {1, 2, 3}));
        ExtractPreview r = service.extract("t", "o", "p", "s", null, 6);
        assertEquals(1, r.messageCount());
        assertEquals(List.of("有 PDF 文件无法读取，已跳过"), r.notices());
    }

    @Test
    void largeImageIsDownscaled() throws Exception {
        var img = new java.awt.image.BufferedImage(3000, 2000, java.awt.image.BufferedImage.TYPE_INT_RGB);
        var rnd = new java.util.Random(1);
        for (int y = 0; y < 2000; y++) {
            for (int x = 0; x < 3000; x++) {
                img.setRGB(x, y, rnd.nextInt());
            }
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        javax.imageio.ImageIO.write(img, "png", out);
        LlmClient.VisionImage v = CareChatAttachmentReader.image(out.toByteArray(), "image/png");
        assertEquals("image/jpeg", v.mimeType());
        var scaled = javax.imageio.ImageIO.read(
                new java.io.ByteArrayInputStream(java.util.Base64.getDecoder().decode(v.base64())));
        assertEquals(2400, scaled.getWidth());
    }

    @Test
    void quotaBlocksAndFailureIsLogged() {
        history(msg("m1", "PATIENT", "血压 130/85", T));
        when(llm.chatWithoutThinking(anyString(), anyString(), anyString())).thenReturn(LlmResponse.disabled());
        assertThrows(BusinessException.class, () -> service.extract("t", "o", "p", "s", null, null));
        verify(logs).insert(any());

        doThrow(new BusinessException("配额已用完")).when(guard).check(any(), any(), any());
        ExtractPreview r = service.extract("t", "o", "p", "s", null, null);
        assertFalse(r.enabled());
        assertNull(r.card().getMessageId());
    }

    @Test
    void confirmMarksOnlyWrittenSources() {
        history(msg("m2", "PATIENT", "体重 70kg", T.plusHours(1)), msg("m1", "PATIENT", "血压 130/85", T));
        model("{\"items\":[" + bp("血压 130/85")
                + ",{\"target\":\"VITAL\",\"code\":\"WEIGHT\",\"value\":70,\"quote\":\"体重 70kg\"}]}");
        ChatExtractCard card = service.extract("t", "o", "p", "s", null, 6).card();
        when(conv.requireOpenExtract("c1", "s")).thenReturn(card);
        ChatExtractRow row = card.getItems().get(0);
        Map<String, Object> submit = new HashMap<>();
        submit.put("id", row.getId());
        submit.put("target", row.getTarget());
        submit.put("code", row.getCode());
        submit.put("quote", row.getQuote());
        submit.put("systolic", 130);
        submit.put("diastolic", 85);
        submit.put("measuredAt", row.getMeasuredAt());
        submit.put("bpContext", "HOME");

        assertEquals("CONFIRMED", extract.confirmSaved("t", "o", "s", "p", "c1", List.of(submit), List.of("r2")));
        Map<String, LocalDateTime> expected = new HashMap<>();
        expected.put("m1", null);
        verify(chat).markExtracted("t", "o", "p", "s", expected, Set.of());
        verify(vitals).recordStaffExtract(eq("t"), eq("o"), eq("p"), eq("s"), any());
    }
}
