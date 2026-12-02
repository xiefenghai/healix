package com.healix.agent.assistant;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class AnswerRequirementResolverTest {

    @Test
    void currentWeight() {
        assertEquals(AnswerRequirement.CURRENT_VALUE, AnswerRequirementResolver.resolve("我现在体重多少"));
        assertEquals(AnswerRequirement.CURRENT_VALUE, AnswerRequirementResolver.resolve("当前体重是多少？"));
    }

    @Test
    void goalProgress() {
        assertEquals(AnswerRequirement.GOAL_PROGRESS, AnswerRequirementResolver.resolve("减重目标完成多少了"));
        assertEquals(AnswerRequirement.GOAL_PROGRESS, AnswerRequirementResolver.resolve("我的减重进度完成多少了？"));
    }

    @Test
    void goalRemaining() {
        assertEquals(AnswerRequirement.GOAL_REMAINING, AnswerRequirementResolver.resolve("还差多少公斤"));
        assertEquals(AnswerRequirement.GOAL_REMAINING, AnswerRequirementResolver.resolve("还差几公斤就达标？"));
    }

    @Test
    void status() {
        assertEquals(AnswerRequirement.STATUS, AnswerRequirementResolver.resolve("已经达标了吗"));
        assertEquals(AnswerRequirement.STATUS, AnswerRequirementResolver.resolve("是否达标"));
    }

    @Test
    void trend() {
        assertEquals(AnswerRequirement.TREND, AnswerRequirementResolver.resolve("最近体重有什么变化"));
        assertEquals(AnswerRequirement.TREND, AnswerRequirementResolver.resolve("近7天体重变化怎么样"));
    }

    @Test
    void unknownFuzzy() {
        assertEquals(AnswerRequirement.UNKNOWN, AnswerRequirementResolver.resolve("最近怎么样"));
        assertEquals(AnswerRequirement.UNKNOWN, AnswerRequirementResolver.resolve("效果好吗"));
    }

    @Test
    void unknownCompoundAmbiguous() {
        assertEquals(
                AnswerRequirement.UNKNOWN,
                AnswerRequirementResolver.resolve("我现在体重多少，减重目标完成多少了"));
    }
}
