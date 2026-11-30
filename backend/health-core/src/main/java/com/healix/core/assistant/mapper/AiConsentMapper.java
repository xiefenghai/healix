package com.healix.core.assistant.mapper;

import com.healix.core.assistant.domain.AiConsent;
import java.time.LocalDateTime;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface AiConsentMapper {

    AiConsent find(@Param("accountId") String accountId, @Param("peopleId") String peopleId);

    int insert(AiConsent row);

    int updateVersion(
            @Param("id") String id,
            @Param("policyVersion") String policyVersion,
            @Param("consentedAt") LocalDateTime consentedAt);
}
