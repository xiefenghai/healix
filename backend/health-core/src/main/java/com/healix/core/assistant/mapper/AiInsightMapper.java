package com.healix.core.assistant.mapper;

import com.healix.core.assistant.domain.AiInsight;
import java.time.LocalDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface AiInsightMapper {

    AiInsight findById(@Param("id") String id);

    AiInsight findByFingerprint(@Param("peopleId") String peopleId, @Param("fingerprint") String fingerprint);

    /** 首页 / 列表：指定状态且未过期，按优先级、时间排序。 */
    List<AiInsight> listFeed(
            @Param("peopleId") String peopleId,
            @Param("statuses") List<String> statuses,
            @Param("now") LocalDateTime now,
            @Param("limit") int limit);

    /** 规则重算时对账用：该就诊人指定状态的全部洞察（不看有效期）。 */
    List<AiInsight> listByStatuses(@Param("peopleId") String peopleId, @Param("statuses") List<String> statuses);

    int insert(AiInsight row);

    int updateContent(
            @Param("id") String id,
            @Param("priority") String priority,
            @Param("title") String title,
            @Param("templateText") String templateText,
            @Param("displayText") String displayText,
            @Param("evidenceJson") String evidenceJson,
            @Param("validUntil") LocalDateTime validUntil);

    int updateStatus(
            @Param("id") String id,
            @Param("status") String status,
            @Param("readAt") LocalDateTime readAt,
            @Param("dismissedAt") LocalDateTime dismissedAt);

    int markExposed(@Param("ids") List<String> ids, @Param("exposedAt") LocalDateTime exposedAt);

    /** 过期行让位：改写指纹，释放 (people_id, fingerprint) 唯一键给新周期。 */
    int rewriteFingerprint(@Param("id") String id, @Param("fingerprint") String fingerprint);

    int expireDue(@Param("peopleId") String peopleId, @Param("now") LocalDateTime now);
}
