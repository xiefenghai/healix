package com.healix.agent.assistant.model;

import com.healix.core.assistant.dto.EvidenceFact;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lombok.Getter;
import lombok.Setter;

/** 单轮提问的结构化事实表（版本化对象，不是拼好的 prompt 字符串）。 */
@Getter
@Setter
public class AssistantFactSheet {
    private int contextVersion = 1;
    private String peopleId;
    private LocalDateTime asOf;
    /** FREE / CARE */
    private String serviceMode;
    private boolean truncated;
    private int staleAfterDays = 14;
    private List<Slice> slices = new ArrayList<>();

    @Getter
    @Setter
    public static class Slice {
        private String code;
        /** OK / EMPTY / STALE / SKIPPED / ERROR */
        private String status;
        private LocalDateTime asOf;
        private List<EvidenceFact> facts = new ArrayList<>();
    }

    private static final Pattern EMBEDDED_NUMBER = Pattern.compile(
            "(?<!\\d)(\\d{1,3}(?:,\\d{3})*(?:\\.\\d+)?|\\d+\\.\\d+|\\d+)(?!\\d)");

    /** 接地用：事实表里所有可引用的数字字符串（去重）。 */
    public Set<String> groundingNumbers() {
        Set<String> nums = new LinkedHashSet<>();
        for (Slice s : slices) {
            if (s.getFacts() == null) {
                continue;
            }
            for (EvidenceFact f : s.getFacts()) {
                if (f == null || f.value() == null) {
                    continue;
                }
                String v = f.value().trim();
                if (v.isEmpty()) {
                    continue;
                }
                // 纯数值 / 血压对
                if (v.contains("/") && v.matches("\\d{2,3}\\s*/\\s*\\d{2,3}")) {
                    for (String p : v.split("/")) {
                        addNum(nums, p.trim());
                    }
                } else if (v.matches("-?\\d+(?:\\.\\d+)?")) {
                    addNum(nums, v);
                }
                // insight / goal / plan 等散文 value：抽出其中全部数字（含 18.5、0.5、87）
                Matcher m = EMBEDDED_NUMBER.matcher(v);
                while (m.find()) {
                    addNum(nums, m.group(1).replace(",", ""));
                }
            }
        }
        return nums;
    }

    private static void addNum(Set<String> nums, String raw) {
        String t = raw.trim();
        if (t.isEmpty()) {
            return;
        }
        nums.add(t);
        // 去掉尾随 0：71.10 → 71.1 → 71
        if (t.contains(".")) {
            String stripped = t.replaceAll("0+$", "").replaceAll("\\.$", "");
            if (!stripped.isEmpty()) {
                nums.add(stripped);
            }
        }
    }
}
