package com.healix.agent.carechat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.healix.common.util.JsonUtils;
import com.healix.core.cockpit.dto.CockpitFocusDto;
import java.util.List;
import org.junit.jupiter.api.Test;

class ChatReplyContextTrimmerTest {

    private static final String SNAPSHOT = """
            {
              "diseaseLabels": ["高血压"],
              "allergyStatus": "有过敏",
              "allergens": ["虾蟹贝类"],
              "activeMedicationDetails": [{"name": "氨氯地平", "dose": "5mg", "frequency": "QD"}],
              "latestMetrics": [{"metricType": "BLOOD_PRESSURE_SYS", "metricLabel": "收缩压", "value": "150", "unit": "mmHg"}],
              "recentLabs": [
                {"sampledAt": "2026-12-01T08:00", "items": ["总胆固醇=6 mmol/L"]},
                {"sampledAt": "2026-10-01T08:00", "items": ["总胆固醇=7 mmol/L"]}
              ],
              "hypertensionClinical": {"latestSystolic": 140, "orthostatic": "UNSURE", "orthostaticLabel": "不清楚",
                "medAdherence": "IRREGULAR", "medAdherenceLabel": "经常漏服"},
              "hypoglycemiaRisk": false,
              "basicArchive": {
                "medicationFlags": ["ANTIHYPERTENSIVE"], "medicationFlagsLabels": ["降压药"],
                "women": {"reproductiveStatus": "PREGNANT", "reproductiveStatusLabel": "怀孕中"},
                "diet": {"taste": ["SALTY"], "tasteLabels": ["偏咸"], "dinnerTime": "H18_19"},
                "familyHistory": "父·糖尿病"
              },
              "safetyRedlines": [{"code": "JOINT_ISSUES", "source": "basic.medical.jointIssues", "answer": "膝",
                "mustApplyExercise": "以低冲击为主；contraindications 须含「跑跳」", "mustApplyDiet": ""}],
              "highlights": [
                {"field": "basic.women.reproductiveStatus", "label": "孕哺状态", "answerDisplay": "怀孕中",
                 "severity": "BLOCK", "planEffect": "不设热量缺口"},
                {"field": "basic.diet.taste", "label": "口味", "answerDisplay": "偏咸", "severity": "CAUTION"},
                {"field": "basic.pastHistory", "label": "既往史", "answerDisplay": "痛风", "severity": "CAUTION"}
              ],
              "goals": {"mode": "LOSS", "modeLabel": "减重", "items": [{"metricLabel": "体重", "target": 70}]},
              "intakeBrief": {"aiSummary": "王建国，男"},
              "barrierStrategies": [{"code": "SOCIAL"}],
              "energyTarget": {"energyKcal": 1600}
            }
            """;

    @Test
    void keepsSafetyFactsAndDropsPlanOnlyFields() {
        ObjectNode a = ChatReplyContextTrimmer.archive(JsonUtils.readTree(SNAPSHOT), List.of("孕哺期不做热量缺口"));
        assertEquals("虾蟹贝类", a.path("allergens").get(0).asText());
        assertEquals("氨氯地平（5mg，QD）", a.path("medications").get(0).asText());
        assertEquals("降压药", a.path("medicationTypes").get(0).asText());
        assertEquals("收缩压 150 mmHg", a.path("latestMetrics").get(0).asText());
        assertEquals("[\"总胆固醇=6 mmol/L（2026-12-01）\"]", a.path("recentLabs").toString());
        assertEquals("{\"medAdherence\":\"经常漏服\"}", a.path("hypertensionClinical").toString());
        assertEquals("怀孕中", a.path("women").path("reproductiveStatus").asText());
        assertEquals("关节问题（膝）：以低冲击为主；禁忌：「跑跳」", a.path("safetyRedlines").get(0).asText());
        assertEquals("孕哺状态 怀孕中 → 不设热量缺口", a.path("safetyRedlines").get(1).asText());
        assertEquals(1, a.path("safetyGuidelines").size());
        assertEquals("[\"既往史 痛风\"]", a.path("cautions").toString());
        assertEquals("体重 70", a.path("goals").path("targets").get(0).asText());
        assertEquals("{\"taste\":[\"偏咸\"]}", a.path("lifestyle").toString());
        for (String dropped : List.of("intakeBrief", "barrierStrategies", "energyTarget", "basicArchive",
                "allergyStatus", "hypoglycemiaRisk")) {
            assertFalse(a.has(dropped), dropped);
        }
    }

    @Test
    void focusDropsInternalNoiseAndFallsBackWithoutArchive() {
        CockpitFocusDto f = new CockpitFocusDto();
        f.setDisplayName("王建国");
        f.setArchiveCompletenessPercent(60);
        f.setWaterTargetMl(1800);
        f.setDiseaseLabels(List.of("高血压"));
        f.setAllergyText("花生");
        f.setOpenTasks(List.of(task("REPORT_REVIEW", "报告审阅"), task("METRIC_ALERT", "指标异常")));

        String bare = ChatReplyContextTrimmer.focus(f, null);
        assertEquals("现行方案饮水目标：1800 ml；病种：高血压；过敏史：花生；待跟进：指标异常", bare);

        ObjectNode a = ChatReplyContextTrimmer.archive(JsonUtils.readTree(SNAPSHOT), List.of());
        String trimmed = ChatReplyContextTrimmer.focus(f, a);
        assertFalse(trimmed.contains("病种"));
        assertTrue(trimmed.contains("指标异常"));
    }

    private static CockpitFocusDto.OpenTaskBrief task(String type, String label) {
        CockpitFocusDto.OpenTaskBrief t = new CockpitFocusDto.OpenTaskBrief();
        t.setTaskType(type);
        t.setTaskTypeLabel(label);
        return t;
    }
}
