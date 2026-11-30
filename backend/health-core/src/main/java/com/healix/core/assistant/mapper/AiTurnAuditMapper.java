package com.healix.core.assistant.mapper;

import com.healix.core.assistant.domain.AiTurnAudit;
import java.time.LocalDateTime;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface AiTurnAuditMapper {

    int insert(AiTurnAudit row);

    /** 日限额的库兜底口径：某账号某时间之后实际调过模型的回合数。 */
    int countModelTurnsSince(@Param("accountId") String accountId, @Param("since") LocalDateTime since);
}
