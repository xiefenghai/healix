package com.healix.agent.harness;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** H12：ACTION_CLAIM 命中替换；状态描述不误伤。 */
class StaffReplyStatusRuleTest {

    @Test
    void firstPersonActionClaimIsRewritten() {
        StaffReplyStatusRule.Result r =
                StaffReplyStatusRule.apply("好的，我已经帮你更新了患者档案，并提交了随访记录。");
        assertTrue(r.rewritten());
        assertEquals(StaffReplyStatusRule.RULE_ACTION_CLAIM, r.rule());
        assertEquals(AgentErrors.ACTION_CLAIM_REWRITE, r.text());
    }

    @Test
    void alreadyHelpedYouCreateIsRewritten() {
        StaffReplyStatusRule.Result r = StaffReplyStatusRule.apply("已经帮你完成了方案修改。");
        assertTrue(r.rewritten());
    }

    @Test
    void statusDescriptionIsNotRewritten() {
        StaffReplyStatusRule.Result r = StaffReplyStatusRule.apply("当前方案已发布于 11 月，状态为生效中。");
        assertFalse(r.rewritten());
        assertTrue(r.text().contains("已发布于"));
    }

    @Test
    void plainAdviceKept() {
        StaffReplyStatusRule.Result r = StaffReplyStatusRule.apply("可以点上方「制定管理方案」芯片继续。");
        assertFalse(r.rewritten());
    }

    @Test
    void errorStringIsNotSuccessClaimByItself() {
        // ERROR 路径不会带第一人称完成声明；规则本身也不应把 ERROR 当成功
        StaffReplyStatusRule.Result r = StaffReplyStatusRule.apply("ERROR: 制定管理方案暂时没有完成，请稍后重试。");
        assertFalse(r.rewritten());
    }
}
