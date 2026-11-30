package com.healix.core.assistant.mapper;

import com.healix.core.assistant.domain.AiDailyAdvice;
import java.time.LocalDate;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface AiDailyAdviceMapper {

    AiDailyAdvice findById(@Param("id") String id);

    /** 当天全部建议行（含已关闭 / 被取代），按 sort_no。 */
    List<AiDailyAdvice> listByDate(@Param("peopleId") String peopleId, @Param("bizDate") LocalDate bizDate);

    int insert(AiDailyAdvice row);

    int updateContent(
            @Param("id") String id,
            @Param("priority") String priority,
            @Param("category") String category,
            @Param("title") String title,
            @Param("body") String body,
            @Param("sourceLabel") String sourceLabel,
            @Param("insightId") String insightId,
            @Param("sortNo") int sortNo,
            @Param("status") String status);

    int updateStatus(@Param("id") String id, @Param("status") String status);

    /** 洞察被标记已读时，关联的未读建议一并置为已读。 */
    int readByInsight(@Param("peopleId") String peopleId, @Param("insightId") String insightId);

    /** 洞察被关闭时，把关联的建议一并关闭。 */
    int dismissByInsight(@Param("peopleId") String peopleId, @Param("insightId") String insightId);
}
