package com.healix.agent.carechat;

import com.healix.agent.extract.CareChatExtractSource;
import com.healix.agent.extract.ChatExtractCard;
import com.healix.agent.extract.ChatExtractService;
import com.healix.agent.llm.LlmClient;
import com.healix.agent.llm.LlmResponse;
import com.healix.agent.log.AgentInteractionLog;
import com.healix.agent.log.AgentInteractionLogMapper;
import com.healix.agent.memory.AgentConversationService;
import com.healix.agent.support.AiUsageGuard;
import com.healix.agent.support.SkillMarkdown;
import com.healix.common.domain.EntityMeta;
import com.healix.common.exception.BusinessException;
import com.healix.common.util.JsonUtils;
import com.healix.core.agent.enums.AgentTypeEnum;
import com.healix.core.archive.service.ArchiveAccessService;
import com.healix.core.carechat.dto.CareChatMessageDto;
import com.healix.core.carechat.service.CareChatFacade;
import com.healix.core.govern.enums.FeatureFlagKeyEnum;
import com.healix.core.govern.enums.QuotaKeyEnum;
import com.healix.core.media.MediaFileService;
import com.healix.core.media.MediaKind;
import com.healix.core.storage.ImageFileService;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * 患者沟通的提取入档预览：读取消息，图片和 PDF 报告先识别成文字，再交给 {@link ChatExtractService} 生成核对草稿。
 * 确认写入走驾驶舱同一个 /chat-extract/confirm。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CareChatExtractService {

    static final String SCENE = "CARE_CHAT_EXTRACT";
    static final String SKILL_PATH = "skills/care-chat/image-extract.md";
    static final String NO_DATA = "NONE";

    private static final int DEFAULT_RECENT = 6;
    private static final int MAX_MESSAGES = 20;
    private static final int MAX_IMAGES = 3;
    private static final int MAX_CHARS = 4000;
    private static final int MAX_IMAGE_CHARS = 1500;
    private static final int PAGE = 100;
    private static final int MAX_PAGES = 5;

    private static final String FALLBACK_PROMPT = """
            你是健康数据识图助手。把图片里的血压、血糖、心率、体重、腰围逐行写成「指标名 数值 单位」，
            血压写成「血压 130/85 mmHg」。图上有日期时间就写在第一行。其他检查检验项目和药名各写一行。
            只写图上看得见的内容，不要推测。没有健康数据时只输出 NONE。
            """;

    private final CareChatFacade careChatFacade;
    private final ArchiveAccessService archiveAccessService;
    private final ChatExtractService chatExtractService;
    private final AgentConversationService conversationService;
    private final ImageFileService imageFileService;
    private final LlmClient llmClient;
    private final AiUsageGuard aiUsageGuard;
    private final AgentInteractionLogMapper interactionLogMapper;
    private final MediaFileService mediaFileService;

    /**
     * @param enabled AI 能力是否可用
     * @param notices 需要告诉健管师的说明，如识图未开启、跳过了已入档消息
     * @param messageCount 实际参与提取的消息数
     */
    public record ExtractPreview(boolean enabled, ChatExtractCard card, List<String> notices, int messageCount) {}

    public ExtractPreview extract(
            String tenantId,
            String orgId,
            String peopleId,
            String staffId,
            List<String> messageIds,
            Integer recentCount) {
        long started = System.currentTimeMillis();
        Set<String> wanted = new LinkedHashSet<>();
        if (messageIds != null) {
            messageIds.stream().filter(StringUtils::hasText).map(String::trim).forEach(wanted::add);
        }
        if (wanted.size() > MAX_MESSAGES) {
            throw new BusinessException(400, "一次最多提取 " + MAX_MESSAGES + " 条消息");
        }
        List<String> notices = new ArrayList<>();
        List<CareChatMessageDto> messages = wanted.isEmpty()
                ? recent(tenantId, orgId, peopleId, recentCount, notices)
                : specified(tenantId, orgId, peopleId, wanted);

        ChatExtractCard empty = new ChatExtractCard();
        empty.setPeopleId(peopleId);
        if (messages.isEmpty()) {
            return new ExtractPreview(true, empty, notices, 0);
        }
        if (!llmClient.isEnabled()) {
            return new ExtractPreview(false, empty, List.of("AI 提取暂未开启"), 0);
        }

        List<CareChatMessageDto> usable = new ArrayList<>();
        int images = 0;
        boolean visionOff = false;
        boolean imageOverflow = false;
        // 从新到旧挑选，超出上限时保留较新的
        int chars = 0;
        boolean textOverflow = false;
        for (int i = messages.size() - 1; i >= 0; i--) {
            CareChatMessageDto m = messages.get(i);
            if (isAttachment(m)) {
                // PDF 可能自带文字层，不依赖识图
                if (isImage(m) && !llmClient.isVisionEnabled()) {
                    visionOff = true;
                    continue;
                }
                if (images >= MAX_IMAGES) {
                    imageOverflow = true;
                    continue;
                }
                images++;
            } else {
                if (chars + m.getContent().length() > MAX_CHARS) {
                    textOverflow = true;
                    continue;
                }
                chars += m.getContent().length();
            }
            usable.add(0, m);
        }
        if (visionOff) {
            notices.add("暂未开启识图功能，图片消息无法提取");
        }
        if (imageOverflow) {
            notices.add("一次最多识别 " + MAX_IMAGES + " 个图片或报告，已取最近的 " + MAX_IMAGES + " 个");
        }
        if (textOverflow) {
            notices.add("消息内容较多，较早的部分消息未参与提取");
        }
        if (usable.isEmpty()) {
            return new ExtractPreview(!visionOff, empty, notices, 0);
        }

        try {
            aiUsageGuard.check(tenantId, FeatureFlagKeyEnum.AI_STAFF_COPILOT, QuotaKeyEnum.AI_CALL_MONTHLY);
        } catch (BusinessException e) {
            log.info("[CareChatExtract] blocked by usage guard tenant={} reason={}", tenantId, e.getMessage());
            return new ExtractPreview(false, empty, List.of(e.getMessage()), 0);
        }

        Usage usage = new Usage();
        String threadId = usable.get(0).getThreadId();
        List<String> usedIds = usable.stream().map(CareChatMessageDto::getId).toList();
        String snapshot = "mode=" + (wanted.isEmpty() ? "recent" : "specified")
                + ";images=" + images + ";messageIds=" + String.join(",", usedIds);
        try {
            List<CareChatExtractSource> sources = new ArrayList<>();
            int budget = MAX_CHARS - chars;
            int imagesLeft = images;
            for (CareChatMessageDto m : usable) {
                String text = m.getContent();
                if (isAttachment(m)) {
                    int share = Math.min(MAX_IMAGE_CHARS, Math.max(300, budget / imagesLeft--));
                    text = readAttachment(tenantId, orgId, peopleId, m, usage, notices);
                    if (text == null) {
                        continue;
                    }
                    if (text.length() > share) {
                        text = text.substring(0, share);
                    }
                    budget -= text.length();
                }
                sources.add(new CareChatExtractSource(
                        m.getId(), text, m.getGmtCreated(), isAttachment(m), m.getExtractedAt(), isFile(m)));
            }

            ChatExtractCard card = empty;
            String raw = null;
            if (!sources.isEmpty()) {
                long t = System.currentTimeMillis();
                ChatExtractService.CareChatExtraction out;
                try {
                    out = chatExtractService.extractFromMessages(tenantId, peopleId, sources);
                } finally {
                    usage.elapsed += elapsedSince(t);
                }
                card = out.card();
                usage.add(out.llm());
                raw = out.llm() == null ? null : out.llm().content();
                if (!card.getItems().isEmpty()) {
                    conversationService.appendCareChatExtract(tenantId, orgId, staffId, peopleId, card);
                }
            }
            writeLog(tenantId, peopleId, staffId, threadId, usable.size(), snapshot, raw,
                    JsonUtils.toJson(card), usage, started);
            return new ExtractPreview(true, card, notices, usable.size());
        } catch (RuntimeException e) {
            writeLog(tenantId, peopleId, staffId, threadId, usable.size(), snapshot, null,
                    "FAILED: " + e.getClass().getSimpleName(), usage, started);
            throw e;
        }
    }

    /** 最近若干条患者消息，跳过已入档的，避免重复录入。返回升序。 */
    private List<CareChatMessageDto> recent(
            String tenantId, String orgId, String peopleId, Integer recentCount, List<String> notices) {
        int limit = recentCount == null || recentCount <= 0 ? DEFAULT_RECENT : Math.min(recentCount, MAX_MESSAGES);
        List<CareChatMessageDto> history;
        try {
            history = careChatFacade.listHistoryForStaff(tenantId, orgId, peopleId, null, PAGE);
        } catch (BusinessException e) {
            if (e.getCode() != 404) {
                throw e;
            }
            // 患者不存在同样是 404，这里再校验一次；通过则说明只是还没有会话
            archiveAccessService.assertStaffCanAccessPeople(tenantId, orgId, peopleId);
            return List.of();
        }
        List<CareChatMessageDto> picked = new ArrayList<>();
        int seen = 0;
        int skipped = 0;
        for (CareChatMessageDto m : history) {
            if (!extractable(m)) {
                continue;
            }
            if (seen++ >= limit) {
                break;
            }
            if (m.isExtracted()) {
                skipped++;
            } else {
                picked.add(m);
            }
        }
        if (skipped > 0) {
            notices.add(picked.isEmpty()
                    ? "最近 " + skipped + " 条患者消息都已入档，如需再次提取可在对应消息上点「重新提取」"
                    : "已跳过 " + skipped + " 条已入档的消息");
        }
        Collections.reverse(picked);
        return picked;
    }

    private List<CareChatMessageDto> specified(
            String tenantId, String orgId, String peopleId, Set<String> wanted) {
        List<CareChatMessageDto> found = new ArrayList<>();
        String before = null;
        for (int page = 0; page < MAX_PAGES && found.size() < wanted.size(); page++) {
            List<CareChatMessageDto> history =
                    careChatFacade.listHistoryForStaff(tenantId, orgId, peopleId, before, PAGE);
            for (CareChatMessageDto m : history) {
                if (wanted.contains(m.getId())) {
                    found.add(m);
                }
            }
            if (history.size() < PAGE) {
                break;
            }
            before = history.get(history.size() - 1).getId();
        }
        if (found.size() < wanted.size()) {
            throw new BusinessException(404, "消息不存在或不在当前会话中");
        }
        if (found.stream().anyMatch(m -> !"PATIENT".equals(m.getSenderType()))) {
            throw new BusinessException(400, "只能从患者发送的消息中提取");
        }
        List<CareChatMessageDto> picked = new ArrayList<>(found.stream().filter(CareChatExtractService::extractable).toList());
        Collections.reverse(picked);
        return picked;
    }

    private static boolean extractable(CareChatMessageDto m) {
        if (!"PATIENT".equals(m.getSenderType()) || m.isRecalled() || !StringUtils.hasText(m.getContent())) {
            return false;
        }
        return !isFile(m) || (m.getMedia() != null && MediaKind.PDF.name().equals(m.getMedia().getKind()));
    }

    private static boolean isImage(CareChatMessageDto m) {
        return CareChatFacade.CONTENT_IMAGE.equalsIgnoreCase(m.getContentType());
    }

    private static boolean isFile(CareChatMessageDto m) {
        return CareChatFacade.CONTENT_FILE.equalsIgnoreCase(m.getContentType());
    }

    private static boolean isAttachment(CareChatMessageDto m) {
        return isImage(m) || isFile(m);
    }

    private static String prompt() {
        return SkillMarkdown.loadClasspath(SKILL_PATH, FALLBACK_PROMPT);
    }

    /** 单个附件失败只记一条说明，不影响同批其他消息。 */
    private String readAttachment(
            String tenantId, String orgId, String peopleId, CareChatMessageDto m, Usage usage, List<String> notices) {
        boolean pdf = isFile(m);
        String unreadable = pdf ? "有 PDF 文件无法读取，已跳过" : "有图片无法读取，已跳过";
        byte[] body;
        String mime;
        try {
            // 只读属于该患者的已存文件，不访问任意地址
            if (StringUtils.hasText(m.getMediaFileId())) {
                MediaFileService.Content c =
                        mediaFileService.read(mediaFileService.requireOwned(tenantId, orgId, peopleId, m.getMediaFileId()));
                body = c.body();
                mime = c.mimeType();
            } else {
                ImageFileService.StoredFile file = imageFileService.open(tenantId, peopleId, m.getContent().trim());
                if (file == null) {
                    notice(notices, unreadable);
                    return null;
                }
                body = file.body();
                mime = file.contentType();
            }
        } catch (BusinessException e) {
            notice(notices, unreadable);
            return null;
        }
        try {
            if (pdf) {
                CareChatAttachmentReader.Pdf doc = CareChatAttachmentReader.pdf(body, llmClient.isVisionEnabled());
                if (doc.truncated()) {
                    notice(notices, doc.readPages() < doc.totalPages()
                            ? "PDF 共 " + doc.totalPages() + " 页，本次只读取了前 " + doc.readPages() + " 页"
                            : "PDF 内容较长，本次只读取了前面一部分");
                }
                if (doc.text() != null) {
                    return recognize(usage, notices, "有 PDF 文件识别失败，可稍后重试", () -> llmClient.chatWithoutThinking(
                            SCENE, prompt(), "以下是从一份 PDF 报告中读出的文字，请按同样规则整理：\n\n" + doc.text()));
                }
                return vision(tenantId, usage, notices, () -> llmClient.chatWithImages(
                        SCENE, prompt(), "这些图片是同一份报告的连续几页，请合并读出其中的健康数据。", doc.pages()));
            }
            LlmClient.VisionImage img = CareChatAttachmentReader.image(body, mime);
            return vision(tenantId, usage, notices, () -> llmClient.chatWithImage(
                    SCENE, prompt(), "请读出这张图片里的健康数据。", img.base64(), img.mimeType()));
        } catch (CareChatAttachmentReader.UnreadableException e) {
            notice(notices, e.getMessage());
            return null;
        }
    }

    private String vision(String tenantId, Usage usage, List<String> notices, Supplier<LlmResponse> call) {
        try {
            aiUsageGuard.check(tenantId, FeatureFlagKeyEnum.AI_OCR, QuotaKeyEnum.OCR_MONTHLY);
        } catch (BusinessException e) {
            notice(notices, e.getMessage());
            return null;
        }
        return recognize(usage, notices, "有图片识别失败，可稍后重试", call);
    }

    private static String recognize(Usage usage, List<String> notices, String failed, Supplier<LlmResponse> call) {
        long t = System.currentTimeMillis();
        try {
            LlmResponse r = call.get();
            usage.add(r);
            if (r == null || !r.fromLlm() || !StringUtils.hasText(r.content())) {
                notice(notices, failed);
                return null;
            }
            String text = r.content().trim();
            return NO_DATA.equalsIgnoreCase(text) ? null : text;
        } catch (BusinessException e) {
            notice(notices, failed);
            return null;
        } finally {
            usage.elapsed += elapsedSince(t);
        }
    }

    private static void notice(List<String> notices, String text) {
        if (!notices.contains(text)) {
            notices.add(text);
        }
    }

    private void writeLog(
            String tenantId,
            String peopleId,
            String staffId,
            String threadId,
            int count,
            String snapshot,
            String raw,
            String result,
            Usage usage,
            long started) {
        try {
            AgentInteractionLog row = new AgentInteractionLog();
            row.setSessionId(threadId);
            row.setAgentType(AgentTypeEnum.CARE_COPILOT.name());
            row.setTenantId(tenantId);
            row.setPeopleId(peopleId);
            row.setStaffId(staffId);
            row.setIntent(SCENE);
            row.setUserMessage("从 " + count + " 条沟通消息提取入档数据");
            row.setPromptSnapshot(snapshot);
            row.setToolCallsJson("[\"CareChatFacade.listHistoryForStaff\",\"ChatExtractService.extractFromMessages\"]");
            row.setDraftReply(raw);
            row.setFinalReply(result);
            row.setPromptTokens(usage.prompt);
            row.setCompletionTokens(usage.completion);
            row.setElapsedMs(elapsedSince(started));
            row.setLlmElapsedMs(usage.elapsed);
            EntityMeta.onCreate(row);
            interactionLogMapper.insert(row);
        } catch (RuntimeException e) {
            log.warn("[CareChatExtract] write log failed people={} error={}", peopleId, e.getMessage());
        }
    }

    private static int elapsedSince(long started) {
        return (int) Math.min(Integer.MAX_VALUE, Math.max(0, System.currentTimeMillis() - started));
    }

    private static final class Usage {
        Integer prompt;
        Integer completion;
        int elapsed;

        void add(LlmResponse r) {
            if (r == null) {
                return;
            }
            if (r.promptTokens() != null) {
                prompt = (prompt == null ? 0 : prompt) + r.promptTokens();
            }
            if (r.completionTokens() != null) {
                completion = (completion == null ? 0 : completion) + r.completionTokens();
            }
        }
    }
}
