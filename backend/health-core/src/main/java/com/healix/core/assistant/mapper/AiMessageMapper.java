package com.healix.core.assistant.mapper;

import com.healix.core.assistant.domain.AiMessage;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface AiMessageMapper {

    AiMessage findById(@Param("id") String id);

    AiMessage findByClientMsgId(@Param("sessionId") String sessionId, @Param("clientMsgId") String clientMsgId);

    /** 某条用户消息对应的助手消息。 */
    AiMessage findReplyTo(@Param("sessionId") String sessionId, @Param("userMessageId") String userMessageId);

    /** 倒序翻页（pk_id 单调，避免同秒消息乱序）；beforePkId 为空取最新一页。 */
    List<AiMessage> listHistory(
            @Param("sessionId") String sessionId, @Param("beforePkId") Long beforePkId, @Param("limit") int limit);

    /** 会话预览用：最近一条用户可见消息。 */
    AiMessage findLastVisible(@Param("sessionId") String sessionId);

    int insert(AiMessage row);

    /**
     * 重试：把助手消息从 expectedStatus 复位为 PENDING 并清空正文。
     * 带期望状态做乐观更新，返回 0 说明已被并发请求抢先处理。
     */
    int resetForRetry(@Param("id") String id, @Param("expectedStatus") String expectedStatus);

    int updateStatus(@Param("id") String id, @Param("status") String status);

    int updateAssistantResult(
            @Param("id") String id,
            @Param("status") String status,
            @Param("content") String content,
            @Param("intent") String intent,
            @Param("modelUsed") int modelUsed,
            @Param("tokenIn") Integer tokenIn,
            @Param("tokenOut") Integer tokenOut,
            @Param("errorCode") String errorCode);
}
