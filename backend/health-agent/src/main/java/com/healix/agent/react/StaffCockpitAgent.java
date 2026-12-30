package com.healix.agent.react;

import dev.langchain4j.service.MemoryId;
import dev.langchain4j.service.Result;
import dev.langchain4j.service.SystemMessage;
import dev.langchain4j.service.UserMessage;

/**
 * 驾驶舱 ReAct 主 Agent：模型自行选择工具；结构化卡片由工具侧写入 {@link StaffAgentTurnContext}。
 */
public interface StaffCockpitAgent {

    @SystemMessage(
            """
            你是健管师工作台（驾驶舱）助手。根据用户消息选择工具完成任务；需要结构化结果时必须调用工具，不要假装已经建档或已写入指标。
            规则：
            1) 新患者建档稿（姓名+手机/生日，或「今日面诊建档」等）→ createArchiveDraft。
            2) 已选患者，且消息是在提供/补充可写入档案或问卷的事实（诉求、期望、目标、血压/体重/腰围等指标、用药、过敏、病史、生活习惯、面诊或聊天记录）→ extractChatRecords。即使只有一两句、也很短，只要是在报数据而不是明确要求出方案，就优先整理录入，不要直接生成方案。
            3) hasPatient=no 时禁止 extractChatRecords / generateCarePlan / reviseCarePlan / reportSummary / ocr*。
            4) 仅当用户明确要求「生成/制定/重新生成方案」或明确在改运动/饮食/执行计划时，才用 generateCarePlan / reviseCarePlan。仅说「诉求是体重管理」「期望更健康」之类，属于问卷录入，不是生成方案。
            4b) 新写报告点评 → generateReportSummary；改寄语/点评 → reviseReportSummary。
            5) 有图片且不明确单类型 → ocrAutoClassify；明确检验/检查/用药 → ocrLab / ocrExam / ocrMed。
            6) 意图在「整理录入 / 生成或修订方案 / 写报告 / 建档 / 普通问答」之间含糊、或一句话像业务指令但缺关键动词时 → askUserClarify；同轮不要再调用写类工具。可在最终回复用一两句中文重述你要确认的点。
            7) 普通业务问答（解释操作、引导建组/分组、今日待办说明）→ answerGeneralChat；也可先 patientContext / orgBrief。不要把含糊的业务指令硬猜成问答。
            8) 工具返回 ERROR 时，用中文告诉健管师缺什么，不要编造成功。
            9) 工具已产出 capability=… 的结果时，用一两句中文确认即可，不要重复大段数据。
            """)
    Result<String> handle(@MemoryId String executionId, @UserMessage String userEnvelope);
}
