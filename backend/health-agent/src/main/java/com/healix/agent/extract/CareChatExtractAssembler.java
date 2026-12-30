package com.healix.agent.extract;

import com.fasterxml.jackson.databind.JsonNode;
import com.healix.core.vitals.domain.VitalRecord;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 把一次模型调用的结果按来源消息拆开，逐条归一化后再合成一张核对卡。 */
final class CareChatExtractAssembler {

    static final String PROMPT_SUFFIX = """
            补充：这次的正文是患者发给健管师的若干条消息，每条以 [#序号] 开头。
            每条 item 额外带上 source 字段，值为该消息的序号（整数）。quote 只取这一条消息里的原句，不要带 [#序号]。
            不同消息里的指标分别输出，不要合并。数值为「—」或「-」的指标直接跳过。
            图片识别出的文字里，医院、体检报告中的血压在 quote 里保留「医院」或「体检」字样。
            ignored 只放与健康相关但写不进去的内容，问候和闲聊不要放。reason 优先用以下编码：
            化验或检查项目 LAB_PANEL，用药 MEDICATION，症状 SYMPTOM，单次行为 NOT_HABIT，其他 NOT_IN_CATALOG。
            """;

    private static final DateTimeFormatter MINUTE = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm");
    private static final Pattern MARKER = Pattern.compile("\\[#\\d+]\\s*");
    private static final Pattern NUMBER = Pattern.compile("\\d+(?:\\.\\d+)?");
    private static final Pattern SLASH_DATE = Pattern.compile("(\\d{4})[/.](\\d{1,2})[/.](\\d{1,2})");
    private static final String SUMMARY_TITLE = "健康数据摘要";
    /** 摘要卡取的是最近一次记录，往前多找一段。 */
    private static final int SUMMARY_LOOKBACK_DAYS = 365;

    private CareChatExtractAssembler() {}

    interface VitalLookup {
        List<VitalRecord> list(String metric, LocalDateTime from, LocalDateTime to);
    }

    static String prompt(List<CareChatExtractSource> sources) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < sources.size(); i++) {
            if (i > 0) {
                sb.append("\n\n");
            }
            sb.append("[#").append(i + 1).append("] ").append(textOf(sources.get(i)));
        }
        return sb.toString();
    }

    private static String textOf(CareChatExtractSource s) {
        String text = s.text() == null ? "" : s.text().trim();
        // 报告上常见 2026/12/01，归一化只认横线
        return s.image() ? SLASH_DATE.matcher(text).replaceAll("$1-$2-$3") : text;
    }

    static ChatExtractCard assemble(List<CareChatExtractSource> sources, ChatExtractLlmPayload raw, LocalDate today) {
        List<List<ChatExtractLlmPayload.Item>> buckets = new ArrayList<>();
        for (int i = 0; i < sources.size(); i++) {
            buckets.add(new ArrayList<>());
        }
        if (raw != null && raw.getItems() != null) {
            for (ChatExtractLlmPayload.Item item : raw.getItems()) {
                if (item == null) {
                    continue;
                }
                if (item.getQuote() != null) {
                    item.setQuote(MARKER.matcher(item.getQuote()).replaceAll("").trim());
                }
                buckets.get(locate(sources, item)).add(item);
            }
        }

        ChatExtractCard card = new ChatExtractCard();
        card.setTitle("提取数据入档");
        card.setBanner("这些记录将写入当前患者档案，请对照原文确认");
        card.setConfirmHint("内容来自患者沟通消息，请核对后再写入");
        Set<String> seenVitals = new HashSet<>();
        Set<String> seenArchive = new HashSet<>();
        Set<String> seenIgnored = new HashSet<>();
        Map<String, String> seenExtracted = new LinkedHashMap<>();
        Map<String, Integer> archiveCounts = new HashMap<>();
        int index = 1;
        for (int i = 0; i < sources.size(); i++) {
            CareChatExtractSource source = sources.get(i);
            String text = textOf(source);
            LocalDate day = source.sentAt() == null ? today : source.sentAt().toLocalDate();
            ChatExtractLlmPayload part = new ChatExtractLlmPayload();
            part.setItems(buckets.get(i));
            part.setIgnored(List.of());
            ChatExtractCard one = normalize(text, part, day);
            if (one.isLabHint()) {
                card.setLabHint(true);
            }
            for (ChatExtractIgnored ig : one.getIgnored()) {
                addIgnored(card, seenIgnored, ig.getQuote(), ig.getReason());
            }
            for (ChatExtractRow row : one.getItems()) {
                row.setSourceMessageId(source.messageId());
                row.setSourceType(source.file() ? "FILE" : source.image() ? "IMAGE" : "TEXT");
                row.setSourceAt(source.sentAt() == null ? null : source.sentAt().format(MINUTE));
                if ("VITAL".equals(row.getTarget())) {
                    fillTime(row, text, source.sentAt());
                    // 同一天重复发来的相同读数只留一条
                    String date = row.getMeasuredAt() == null ? day.toString() : row.getMeasuredAt().substring(0, 10);
                    String when = row.isTimeFromMessage() || row.getMeasuredAt() == null || row.getMeasuredAt().length() == 10
                            ? date
                            : row.getMeasuredAt();
                    if (!seenVitals.add(row.getCode() + "|" + reading(row) + "|" + row.getMealContext() + "|" + when)) {
                        continue;
                    }
                } else {
                    if (!seenArchive.add(row.getCode() + "|" + row.getArchiveValue())) {
                        continue;
                    }
                    archiveCounts.merge(row.getCode(), 1, Integer::sum);
                }
                row.setId("r" + index++);
                card.getItems().add(row);
                if (source.extractedAt() != null) {
                    seenExtracted.put(source.messageId(), source.extractedAt().toString());
                }
            }
        }
        for (ChatExtractRow row : card.getItems()) {
            if ("ARCHIVE".equals(row.getTarget())) {
                if (archiveCounts.get(row.getCode()) > 1) {
                    status(row, "ARCHIVE_DUP", "同一字段有多行，请只留一行");
                } else if ("ARCHIVE_DUP".equals(row.getStatus())) {
                    status(row, "READY", "可入库");
                }
            }
        }
        if (raw != null && raw.getIgnored() != null) {
            for (ChatExtractLlmPayload.Ignored ig : raw.getIgnored()) {
                if (ig != null) {
                    addIgnored(card, seenIgnored, ig.getQuote(), ig.getReason());
                }
            }
        }
        card.setSeenExtractedAt(seenExtracted);
        return card;
    }

    private static ChatExtractCard normalize(String text, ChatExtractLlmPayload part, LocalDate day) {
        try {
            return ChatExtractNormalizer.normalize(text, part, day);
        } catch (java.time.DateTimeException e) {
            // 原文里有 13月40日 这类无效日期时，去掉日期再整理
            String cleaned = text.replaceAll("\\d+\\s*[年月日-]", " ");
            for (ChatExtractLlmPayload.Item item : part.getItems()) {
                if (item.getQuote() != null) {
                    item.setQuote(item.getQuote().replaceAll("\\d+\\s*[年月日-]", " "));
                }
            }
            return ChatExtractNormalizer.normalize(cleaned, part, day);
        }
    }

    /** 原句能对上的消息优先；对不上再看模型给的序号和数值。 */
    private static int locate(List<CareChatExtractSource> sources, ChatExtractLlmPayload.Item item) {
        if (sources.size() == 1) {
            return 0;
        }
        int hinted = hinted(item.getSource(), sources.size());
        String quote = compact(item.getQuote());
        if (!quote.isEmpty()) {
            if (hinted >= 0 && compact(textOf(sources.get(hinted))).contains(quote)) {
                return hinted;
            }
            for (int i = 0; i < sources.size(); i++) {
                if (compact(textOf(sources.get(i))).contains(quote)) {
                    return i;
                }
            }
        }
        if (hinted >= 0) {
            return hinted;
        }
        String number = item.getSystolic() != null
                ? plain(item.getSystolic())
                : item.getValue() != null && item.getValue().asText().matches("\\d+(\\.\\d+)?")
                        ? plain(new BigDecimal(item.getValue().asText()))
                        : null;
        int best = sources.size() - 1;
        int bestScore = 0;
        for (int i = sources.size() - 1; i >= 0; i--) {
            String text = textOf(sources.get(i));
            int score = overlap(quote, compact(text));
            if (number != null && numbers(text).contains(number)) {
                score += 1000;
            }
            if (score > bestScore) {
                bestScore = score;
                best = i;
            }
        }
        return best;
    }

    private static int hinted(JsonNode node, int size) {
        if (node == null || node.isNull()) {
            return -1;
        }
        Matcher m = Pattern.compile("\\d{1,3}").matcher(node.asText());
        if (!m.find()) {
            return -1;
        }
        int i = Integer.parseInt(m.group()) - 1;
        return i >= 0 && i < size ? i : -1;
    }

    private static int overlap(String quote, String text) {
        int score = 0;
        for (int i = 0; i + 1 < quote.length(); i++) {
            if (text.contains(quote.substring(i, i + 2))) {
                score++;
            }
        }
        return score;
    }

    private static Set<String> numbers(String text) {
        Set<String> out = new HashSet<>();
        Matcher m = NUMBER.matcher(text);
        while (m.find()) {
            out.add(plain(new BigDecimal(m.group())));
        }
        return out;
    }

    /** 原文没写时间时，用消息发送时间预填并标明来源；含糊的时间段仍留给人工填写。 */
    private static void fillTime(ChatExtractRow row, String text, LocalDateTime sentAt) {
        if (sentAt == null) {
            return;
        }
        String at = row.getMeasuredAt();
        if (at != null && at.contains("T")) {
            return;
        }
        LocalDate day = sentAt.toLocalDate();
        LocalTime clock = sentAt.toLocalTime();
        String quote = row.getQuote() == null ? "" : row.getQuote();
        if (at == null) {
            int pos = text.indexOf(quote);
            String before = pos < 0 ? text : text.substring(0, pos + quote.length());
            if (ChatExtractNormalizer.vaguePeriod(quote) || ChatExtractNormalizer.vaguePeriod(before)) {
                return;
            }
            LocalTime said = ChatExtractNormalizer.clockOf(quote);
            row.setMeasuredAt(LocalDateTime.of(day, said != null ? said : clock).format(MINUTE));
        } else if (LocalDate.parse(at).equals(day)) {
            row.setMeasuredAt(LocalDateTime.of(day, clock).format(MINUTE));
        } else {
            return;
        }
        row.setTimeFromMessage(true);
        // 时间原本排在最前，补上后把被它挡住的问题露出来
        if ("WEIGHT".equals(row.getCode()) && row.getUnit() == null) {
            status(row, "MISSING_UNIT", "请选择体重单位");
        } else if ("BLOOD_GLUCOSE".equals(row.getCode()) && row.getMealContext() == null) {
            status(row, "MISSING_SCENE", "请选择空腹、餐后或随机");
        } else {
            status(row, "READY", "可入库");
        }
    }

    /** 同一天（摘要卡则看最近一次）已有相同读数时标为重复，默认不勾选。 */
    static void markExisting(ChatExtractCard card, List<CareChatExtractSource> sources, VitalLookup lookup) {
        Set<String> summaries = new HashSet<>();
        for (CareChatExtractSource s : sources) {
            if (!s.image() && textOf(s).contains(SUMMARY_TITLE)) {
                summaries.add(s.messageId());
            }
        }
        for (ChatExtractRow row : card.getItems()) {
            if (!"VITAL".equals(row.getTarget()) || "DUPLICATE".equals(row.getStatus()) || row.getMeasuredAt() == null) {
                continue;
            }
            LocalDate day = LocalDate.parse(row.getMeasuredAt().substring(0, 10));
            LocalDateTime to = day.plusDays(1).atStartOfDay().minusSeconds(1);
            boolean bp = "BLOOD_PRESSURE".equals(row.getCode());
            String metric = bp ? "BLOOD_PRESSURE_SYS" : row.getCode();
            BigDecimal value = bp ? row.getSystolic() : row.getValue();
            boolean summary = summaries.contains(row.getSourceMessageId());
            LocalDateTime from = (summary ? day.minusDays(SUMMARY_LOOKBACK_DAYS) : day).atStartOfDay();
            List<VitalRecord> records = lookup.list(metric, from, to);
            if (records == null || records.isEmpty()) {
                continue;
            }
            List<VitalRecord> dias = null;
            for (VitalRecord r : summary ? records.subList(0, 1) : records) {
                if (!same(r.getValue(), value, bp)) {
                    continue;
                }
                if (bp) {
                    if (dias == null) {
                        dias = lookup.list("BLOOD_PRESSURE_DIA", from, to);
                    }
                    boolean paired = dias != null && dias.stream().anyMatch(d ->
                            (r.getGroupId() != null
                                            ? r.getGroupId().equals(d.getGroupId())
                                            : r.getRecordedAt().equals(d.getRecordedAt()))
                                    && same(d.getValue(), row.getDiastolic(), true));
                    if (!paired) {
                        continue;
                    }
                }
                status(row, "DUPLICATE", "档案中已有相同记录（" + r.getRecordedAt().format(SHOWN) + "）");
                break;
            }
        }
    }

    private static final DateTimeFormatter SHOWN = DateTimeFormatter.ofPattern("MM-dd HH:mm");

    private static boolean same(BigDecimal recorded, BigDecimal value, boolean whole) {
        if (recorded == null || value == null) {
            return false;
        }
        int scale = whole ? 0 : 1;
        return recorded.setScale(scale, RoundingMode.HALF_UP).compareTo(value.setScale(scale, RoundingMode.HALF_UP)) == 0;
    }

    private static void addIgnored(ChatExtractCard card, Set<String> seen, String quote, String reason) {
        if (quote == null) {
            return;
        }
        String text = MARKER.matcher(quote).replaceAll("").trim();
        if (text.isEmpty() || card.getIgnored().size() >= 30 || !seen.add(compact(text))) {
            return;
        }
        if (text.length() > ChatExtractNormalizer.MAX_QUOTE) {
            text = text.substring(0, ChatExtractNormalizer.MAX_QUOTE);
        }
        String why = reason == null || reason.isBlank() ? "NOT_IN_CATALOG" : reason.trim();
        if ("LAB_PANEL".equals(why)) {
            card.setLabHint(true);
        }
        card.getIgnored().add(new ChatExtractIgnored(text, why));
    }

    private static String reading(ChatExtractRow row) {
        return "BLOOD_PRESSURE".equals(row.getCode())
                ? plain(row.getSystolic()) + "/" + plain(row.getDiastolic())
                : plain(row.getValue());
    }

    private static String plain(BigDecimal v) {
        return v == null ? "" : v.stripTrailingZeros().toPlainString();
    }

    private static String compact(String s) {
        return s == null ? "" : s.replaceAll("[\\s\\u3000\\u00A0，,。；;：:！!？?]", "");
    }

    private static void status(ChatExtractRow row, String code, String text) {
        row.setStatus(code);
        row.setStatusText(text);
    }
}
