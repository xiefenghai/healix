package com.healix.agent.assistant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.healix.agent.assistant.react.PatientAssistantAgent;
import com.healix.agent.assistant.react.PatientAssistantSystemPrompt;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.model.chat.ChatLanguageModel;
import dev.langchain4j.model.output.Response;
import dev.langchain4j.service.AiServices;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/**
 * Phase 2-C.1 Prompt 真源 + Phase 2-D.1～2-D.3 金标。
 *
 * <p>静态金标只证明规则写入真源，不证明真实模型的指代消解或遵从率。
 */
class PatientAssistantSystemPromptSourceTest {

    @Test
    void annotationSystemMessage_equalsCanonicalText() throws Exception {
        Method handle = PatientAssistantAgent.class.getMethod("handle", String.class, String.class);
        dev.langchain4j.service.SystemMessage ann =
                handle.getAnnotation(dev.langchain4j.service.SystemMessage.class);
        assertNotNull(ann);
        assertEquals(1, ann.value().length);
        assertEquals(PatientAssistantSystemPrompt.TEXT, ann.value()[0]);
    }

    @Test
    void composerHashInput_equalsCanonicalText_andMatchesAnnotation() {
        AssistantPromptComposer composer = new AssistantPromptComposer();
        assertEquals(PatientAssistantSystemPrompt.TEXT, composer.systemPromptText());
        assertEquals(PatientAssistantSystemPrompt.VERSION, composer.getPromptVersion());
        assertEquals(PatientAssistantSystemPrompt.HASH_SCHEME, composer.getPromptHashScheme());
        assertEquals(composer.sha256(PatientAssistantSystemPrompt.TEXT), composer.systemPromptSha256());
    }

    @Test
    void samePrompt_sameSha256_andChangeAltersHash() {
        AssistantPromptComposer composer = new AssistantPromptComposer();
        String a = composer.sha256(PatientAssistantSystemPrompt.TEXT);
        String b = composer.sha256(PatientAssistantSystemPrompt.TEXT);
        assertEquals(a, b);
        assertEquals(64, a.length());
        String changed = composer.sha256(PatientAssistantSystemPrompt.TEXT + "\n");
        assertNotEquals(a, changed);
    }

    @Test
    void hashSchemes_areDistinguishable() {
        assertEquals("SYSTEM_PROMPT_V1", PatientAssistantSystemPrompt.HASH_SCHEME);
        assertEquals("LEGACY_COMPOSED_PROMPT", PatientAssistantSystemPrompt.HASH_SCHEME_LEGACY);
        assertNotEquals(
                PatientAssistantSystemPrompt.HASH_SCHEME,
                PatientAssistantSystemPrompt.HASH_SCHEME_LEGACY);
    }

    @Test
    void systemPrompt_excludesFactsheetAndContainsRequiredSafetyRules() {
        String text = PatientAssistantSystemPrompt.TEXT;
        assertFalse(text.contains("本轮事实表"));
        assertFalse(text.contains("```json"));
        assertTrue(text.contains("不是医生"));
        assertTrue(text.contains("禁止疾病诊断"));
        assertTrue(text.contains("因果关系"));
        assertTrue(text.contains("禁止擅自修改健管师制定的管理方案"));
        assertTrue(text.contains("禁止编造用户健康数据"));
        assertTrue(text.contains("一般健康知识不等于针对个人的医疗处方"));
        assertTrue(text.contains("不能把用户问句里的数字或历史对话数字当作数据库查询结果")
                || text.contains("用户问句里的数字"));
        assertTrue(text.contains("如实说明"));
        assertTrue(text.contains("不做疾病判断 / 不做改药建议"));
        assertTrue(text.contains("这是一般性信息，不是针对你的个人处方"));
    }

    @Test
    void version_is_2_5_2_andSyncedWithContextContinuityRules() {
        assertEquals("2.6.0", PatientAssistantSystemPrompt.VERSION);
        assertTrue(PatientAssistantSystemPrompt.TEXT.contains("13) 回答组织与事实引用"));
        assertTrue(PatientAssistantSystemPrompt.TEXT.contains("13.1)"));
        assertTrue(PatientAssistantSystemPrompt.TEXT.contains("13.10)"));
        assertTrue(PatientAssistantSystemPrompt.TEXT.contains("13.11)"));
        assertTrue(PatientAssistantSystemPrompt.TEXT.contains("13.17)"));
        assertTrue(PatientAssistantSystemPrompt.TEXT.contains("13.18)"));
        for (int i = 1; i <= 12; i++) {
            assertTrue(
                    PatientAssistantSystemPrompt.TEXT.contains(i + ")"),
                    "missing retained rule " + i);
        }
    }

    @Test
    void trendDirection_deltaSignRules_present() {
        String text = PatientAssistantSystemPrompt.TEXT;
        assertTrue(text.contains("13.18)"));
        assertTrue(text.contains("trend.WEIGHT.delta"));
        assertTrue(text.contains("大于 0"));
        assertTrue(text.contains("小于 0"));
        assertTrue(text.contains("等于 0") || text.contains("没有变化") || text.contains("基本持平"));
        assertTrue(text.contains("增加") && text.contains("减少"));
        assertTrue(text.contains("不得只报告绝对值") || text.contains("只说「变化1kg」"));
        assertTrue(text.contains("不得把用户问句里自报的数字当作事实依据")
                || text.contains("自行提供的数字当作事实依据"));
        assertTrue(text.contains("不得从趋势变化推断"));
        assertTrue(text.contains("疾病诊断") || text.contains("治疗效果"));
        assertFalse(text.contains("P13"));
        assertFalse(text.contains("Contribution"));
        assertFalse(text.contains("Planner"));
    }

    @Test
    void prompt_2_5_0_quality_goldSemantics() {
        String text = PatientAssistantSystemPrompt.TEXT;
        // 1–4 方向必须明确
        assertTrue(text.contains("正值=体重增加") || text.contains("正值表示体重增加"));
        assertTrue(text.contains("负值=体重减少") || text.contains("负值表示体重减少"));
        assertTrue(text.contains("基本持平") || (text.contains("等于 0") && text.contains("没有变化")));
        assertTrue(text.contains("不得只报告绝对值"));
        // 5–6 不得无 stale 时称较早/过期
        assertTrue(text.contains("不得把该变化说成「来自较早的记录」")
                || text.contains("来自较早的记录"));
        assertTrue(text.contains("无 stale 事实"));
        assertTrue(text.contains("12月3日") || text.contains("窗口内最近记录日期"));
        // 7 latest 与目标 current 区分；无 current 时可用非 stale latest 答最近记录
        assertTrue(text.contains("不是实时") || text.contains("最近记录"));
        assertTrue(text.contains("goal.*.current"));
        assertTrue(text.contains("趋势与「当前值」仍须分开回答") || text.contains("不得互相替代"));
        // 8 普通趋势不追加用药免责
        assertTrue(text.contains("不要机械追加") || text.contains("不要机械追加该句"));
        assertTrue(text.contains("个人用药单") || text.contains("不构成医疗建议"));
        assertTrue(text.contains("每个健康数据回答末尾套免责声明")
                || text.contains("不要为了「显得安全」"));
        // 9 真正用药仍保留安全边界
        assertTrue(text.contains("改药") || text.contains("改药建议"));
        assertTrue(text.contains("不得削弱"));
        // 10 省略追问继续澄清
        assertTrue(text.contains("那血压呢"));
        assertTrue(text.contains("趋势还是当前值") || text.contains("指标和问题类型"));
        assertTrue(text.contains("不得为了对话流畅或减少追问而猜测意图")
                || text.contains("猜测意图并编造查询结果")
                || text.contains("编造查询结果"));
    }

    @Test
    void rule9_lifestyleDisclaimer_notForOrdinaryTrendAnswers() {
        String text = PatientAssistantSystemPrompt.TEXT;
        assertTrue(text.contains("仅在提供一般性生活方式建议时标明"));
        assertTrue(text.contains("这是一般性信息，不是针对你的个人处方"));
        assertTrue(text.contains("普通体重/血压/血糖等数据查询或趋势回答"));
        assertFalse(text.contains("Contribution"));
        assertFalse(text.contains("AnswerRequirement"));
    }

    @Test
    void d1a_answerOrganizationRules_present() {
        String text = PatientAssistantSystemPrompt.TEXT;
        assertTrue(text.contains("先直接回答用户问题"));
        assertTrue(text.contains("1～3 句"));
        assertTrue(text.contains("不要强制四段式"));
    }

    @Test
    void d1a_latestVersusCurrent_andGroundingDiscipline() {
        String text = PatientAssistantSystemPrompt.TEXT;
        assertTrue(text.contains("最近体重"));
        assertTrue(text.contains("goal.*.current"));
        assertTrue(text.contains("trend.WEIGHT.latest"));
        assertTrue(text.contains("我的体重是多少") || text.contains("现在体重多少"));
        assertTrue(text.contains("无 stale") || text.contains("stale"));
        assertTrue(text.contains("INSIGHT"));
        assertTrue(text.contains("PROFILE"));
        assertTrue(text.contains("历史对话里的数字冒充本轮最新事实"));
    }

    @Test
    void d1a_trendWindow_andMaintainNoInventedProgress() {
        String text = PatientAssistantSystemPrompt.TEXT;
        assertTrue(text.contains("近7天"));
        assertFalse(text.contains("近 7 日"));
        assertFalse(text.contains("近7日"));
        assertTrue(text.contains("14天") || text.contains("约14天"));
        assertTrue(text.contains("MAINTAIN"));
        assertTrue(text.contains("progressPct"));
        assertTrue(text.contains("remaining"));
        assertTrue(text.contains("reached"));
        assertTrue(text.contains("不得虚构"));
    }

    @Test
    void d1a_partialAndMissingDataDiscipline() {
        String text = PatientAssistantSystemPrompt.TEXT;
        assertTrue(text.contains("部分成功"));
        assertTrue(text.contains("完整数据") || text.contains("已拿到完整数据"));
        assertTrue(text.contains("不得推测失败工具") || text.contains("失败工具本应返回"));
        assertTrue(text.contains("不得用历史数据填补本轮缺失"));
    }

    @Test
    void d1a_freePlanUserFacingCopy() {
        String text = PatientAssistantSystemPrompt.TEXT;
        assertTrue(text.contains("当前没有机构健康管理计划，因此暂时无法查看计划任务。"));
        assertFalse(text.contains("Contribution"));
        assertFalse(text.contains("Planner"));
    }

    @Test
    void d1a_noUnfoundedCausality_andSafetyNotWeakened() {
        String text = PatientAssistantSystemPrompt.TEXT;
        assertTrue(text.contains("因果关系") || text.contains("因果"));
        assertTrue(text.contains("并列描述") || text.contains("无法判断原因"));
        assertTrue(text.contains("不得削弱"));
        assertTrue(text.contains("机械套话"));
        assertTrue(text.contains("改药建议") || text.contains("医疗处方"));
    }

    @Test
    void d2_sameTrendThemeParallel_withoutCausality() {
        String text = PatientAssistantSystemPrompt.TEXT;
        assertTrue(text.contains("同一主题"));
        assertTrue(text.contains("同一事实类型"));
        assertTrue(text.contains("同一统计窗口"));
        assertTrue(text.contains("并列解释") || text.contains("并列"));
        assertTrue(text.contains("同时观察到的变化"));
        assertTrue(text.contains("导致"));
        assertTrue(text.contains("因此引起") || text.contains("说明是因为"));
    }

    @Test
    void d2_mixedRequirementTypes_mustNotForceBothNumberSets() {
        String text = PatientAssistantSystemPrompt.TEXT;
        assertTrue(text.contains("体重变化数字") && text.contains("目标进度数字")
                || text.contains("不得承诺在同一回答里同时给出"));
        assertTrue(text.contains("引导用户先问其中一个具体问题"));
        assertTrue(text.contains("数据正常") && text.contains("没有变化"));
        assertTrue(text.contains("不同需求类型"));
    }

    @Test
    void d2_staleMustDiscloseTimeLimit() {
        String text = PatientAssistantSystemPrompt.TEXT;
        assertTrue(text.contains("stale") || text.contains("较早记录"));
        assertTrue(text.contains("目前能看到的是较早的记录，暂时不能据此判断你现在的情况。"));
        assertTrue(text.contains("不得把较早记录说成当前值") || text.contains("当前值、最新状态"));
        assertTrue(text.contains("不得编造日期") || text.contains("编造日期"));
        assertTrue(text.contains("仅当本轮事实明确标明") || text.contains("仅当本轮事实明确"));
        assertTrue(text.contains("不得仅因数据非实时采集就否定可核对的趋势结论")
                || text.contains("非实时采集"));
    }

    @Test
    void d2_partialMustNotImplyCompleteData() {
        String text = PatientAssistantSystemPrompt.TEXT;
        assertTrue(text.contains("已完成全部检查") || text.contains("完整数据"));
        assertTrue(text.contains("目前能确认的是"));
        assertTrue(text.contains("另一部分暂时没有足够数据"));
        assertTrue(text.contains("不要机械套用固定句式"));
    }

    @Test
    void d2_windowWordingUsesNear7DaysNotRi() {
        String text = PatientAssistantSystemPrompt.TEXT;
        assertTrue(text.contains("近7天"));
        assertFalse(text.contains("近7日"));
        assertFalse(text.contains("近 7 日"));
    }

    @Test
    void d2_missingIsNotNormalOrNoChange() {
        String text = PatientAssistantSystemPrompt.TEXT;
        assertTrue(text.contains("缺少数据不等于「正常」或「没有变化」")
                || (text.contains("不等于") && text.contains("正常") && text.contains("没有变化")));
        assertTrue(text.contains("不要自行仲裁") || text.contains("自行仲裁"));
    }

    @Test
    void d3_ellipsisFollowUp_requiresIndicatorAndQuestionType() {
        String text = PatientAssistantSystemPrompt.TEXT;
        assertTrue(text.contains("省略追问") || text.contains("那血压呢"));
        assertTrue(text.contains("不得自行假设省略问题已继承上一轮的完整查询意图")
                || text.contains("完整查询意图"));
        assertTrue(text.contains("补充完整的指标和问题类型") || text.contains("指标和问题类型"));
        assertTrue(text.contains("不得为了对话流畅而编造查询结果") || text.contains("编造查询结果"));
    }

    @Test
    void d3_unclearReference_mustClarify() {
        String text = PatientAssistantSystemPrompt.TEXT;
        assertTrue(text.contains("指代不明确时必须澄清"));
        assertTrue(text.contains("不得猜测"));
        assertTrue(text.contains("不得因为历史上出现过某指标") || text.contains("认定本轮已经查询"));
        assertTrue(text.contains("不得因为历史上出现过某方案") || text.contains("可用的方案事实"));
    }

    @Test
    void d3_recentHistory_mustNotReplaceCurrentTurnTools() {
        String text = PatientAssistantSystemPrompt.TEXT;
        assertTrue(text.contains("recentHistory"));
        assertTrue(text.contains("不能替代本轮健康事实证据") || text.contains("不能替代本轮"));
        assertTrue(text.contains("也不能改变本轮已规划的取数结果") || text.contains("改变本轮已规划"));
    }

    @Test
    void d3_historyNumbers_mustNotMasqueradeAsCurrent() {
        String text = PatientAssistantSystemPrompt.TEXT;
        assertTrue(text.contains("历史对话里的数字冒充本轮最新事实"));
        assertTrue(text.contains("刚才说的数值") || text.contains("你刚才说的数值是多少"));
        assertTrue(text.contains("不得把历史数字伪装成当前健康数据") || text.contains("伪装成当前"));
        assertTrue(text.contains("不提供历史数字的合法引用通道") || text.contains("合法引用通道"));
    }

    @Test
    void d3_clarificationRequired_prefersClarify() {
        String text = PatientAssistantSystemPrompt.TEXT;
        assertTrue(text.contains("clarificationRequired"));
        assertTrue(text.contains("优先向用户澄清"));
        assertTrue(text.contains("不输出未经核对的健康数字") || text.contains("未经核对的健康数字"));
        assertTrue(text.contains("不得忽略该标记") || text.contains("忽略该标记"));
    }

    @Test
    void d3_historyCannotProveCurrentState() {
        String text = PatientAssistantSystemPrompt.TEXT;
        assertTrue(text.contains("历史对话不能证明当前状态"));
        assertTrue(text.contains("上周是这样") || text.contains("现在还是这样") || text.contains("之前下降了"));
        assertTrue(text.contains("不得自行补算不存在的数据") || text.contains("补算不存在的数据"));
    }

    @Test
    void d3_topicSwitch_mustNotCarryPriorThemeNumbers() {
        String text = PatientAssistantSystemPrompt.TEXT;
        assertTrue(text.contains("话题切换"));
        assertTrue(text.contains("不得把上一主题的健康数字") || text.contains("上一主题的健康数字"));
        assertTrue(text.contains("只依据本轮消息与本轮可核对事实") || text.contains("本轮可核对事实"));
    }

    @Test
    void aiServices_injectsCanonicalSystemPrompt_capturedFromModel() {
        AtomicReference<List<ChatMessage>> captured = new AtomicReference<>();
        ChatLanguageModel capturing = new ChatLanguageModel() {
            @Override
            public Response<AiMessage> generate(List<ChatMessage> messages) {
                captured.set(new ArrayList<>(messages));
                return new Response<>(AiMessage.from("ok"));
            }
        };

        PatientAssistantAgent agent = AiServices.builder(PatientAssistantAgent.class)
                .chatLanguageModel(capturing)
                .build();
        agent.handle("exec-1", "user-envelope-only");

        List<ChatMessage> messages = captured.get();
        assertNotNull(messages);
        SystemMessage system = messages.stream()
                .filter(SystemMessage.class::isInstance)
                .map(SystemMessage.class::cast)
                .findFirst()
                .orElseThrow();
        assertEquals(PatientAssistantSystemPrompt.TEXT, system.text());

        AssistantPromptComposer composer = new AssistantPromptComposer();
        assertEquals(composer.systemPromptSha256(), composer.sha256(system.text()));
        assertFalse(system.text().contains("user-envelope-only"));
        assertEquals(PatientAssistantSystemPrompt.VERSION, composer.getPromptVersion());
    }

    @Test
    void legacyComposedPrompt_hashDiffersFromSystemPromptV1() {
        AssistantPromptComposer composer = new AssistantPromptComposer();
        String legacyStyle =
                "legacy-skill-body\n\n# 本轮事实表（JSON，只读）\n```json\n{\"x\":1}\n```\n";
        assertNotEquals(composer.systemPromptSha256(), composer.sha256(legacyStyle));
    }
}
