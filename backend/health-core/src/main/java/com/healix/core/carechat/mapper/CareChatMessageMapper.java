package com.healix.core.carechat.mapper;

import com.healix.core.carechat.domain.CareChatMessage;
import java.time.LocalDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface CareChatMessageMapper {

    CareChatMessage findById(@Param("id") String id);

    CareChatMessage findByClientMsgId(
            @Param("threadId") String threadId, @Param("clientMsgId") String clientMsgId);

    List<CareChatMessage> listHistory(
            @Param("threadId") String threadId,
            @Param("beforeAt") LocalDateTime beforeAt,
            @Param("beforeId") String beforeId,
            @Param("limit") int limit);

    List<CareChatMessage> listAfter(
            @Param("threadId") String threadId,
            @Param("afterAt") LocalDateTime afterAt,
            @Param("afterId") String afterId,
            @Param("limit") int limit);

    /** 批量取各会话最后一条消息的发送方信息（仅含 threadId / senderType / senderStaffId）。 */
    List<CareChatMessage> listLastSenders(@Param("threadIds") List<String> threadIds);

    int insert(CareChatMessage row);

    CareChatMessage findByMediaFileId(@Param("mediaFileId") String mediaFileId);

    /** 加行锁读取，串行化同一条消息的入档。 */
    CareChatMessage lockById(@Param("id") String id);

    int markExtracted(
            @Param("id") String id,
            @Param("threadId") String threadId,
            @Param("extractedAt") LocalDateTime extractedAt,
            @Param("staffId") String staffId);
}
