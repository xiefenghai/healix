package com.healix.core.assistant.mapper;

import com.healix.core.assistant.domain.AiSession;
import java.time.LocalDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface AiSessionMapper {

    AiSession findById(@Param("id") String id);

    /** 当前账号在该就诊人下的会话，最近活跃在前。 */
    List<AiSession> listByOwner(
            @Param("accountId") String accountId, @Param("peopleId") String peopleId, @Param("limit") int limit);

    AiSession findLatestActive(@Param("accountId") String accountId, @Param("peopleId") String peopleId);

    int countActive(@Param("accountId") String accountId, @Param("peopleId") String peopleId);

    /** 最旧的 ACTIVE 会话（按最近活跃升序），用于超额自动归档。 */
    List<AiSession> listOldestActive(
            @Param("accountId") String accountId, @Param("peopleId") String peopleId, @Param("limit") int limit);

    int insert(AiSession row);

    /** 发消息后刷新：标题只在为空时写入。 */
    int touch(
            @Param("id") String id,
            @Param("title") String title,
            @Param("lastMessageAt") LocalDateTime lastMessageAt,
            @Param("contextVersion") Integer contextVersion);

    int updateStatus(@Param("id") String id, @Param("status") String status);
}
