package com.healix.core.assistant.service;

import com.healix.common.domain.EntityMeta;
import com.healix.common.exception.BusinessException;
import com.healix.core.assistant.domain.AiConsent;
import com.healix.core.assistant.dto.ConsentStatusDto;
import com.healix.core.assistant.mapper.AiConsentMapper;
import com.healix.core.assistant.support.AssistantConstants;
import java.time.LocalDateTime;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

/**
 * 「将用你的指标与方案作答」的同意态。按 账号 + 就诊人 记一次，说明版本变化后需要再确认。
 */
@Service
@RequiredArgsConstructor
public class AssistantConsentService {

    private final AiConsentMapper consentMapper;
    private final AssistantAccessGuard accessGuard;

    public ConsentStatusDto status(String accountId, String peopleId) {
        accessGuard.assertOwned(accountId, peopleId);
        return toStatus(consentMapper.find(accountId, peopleId));
    }

    /** 是否已对当前说明版本同意（发消息前的闸门，调用方已做过归属校验）。 */
    public boolean hasConsented(String accountId, String peopleId) {
        return toStatus(consentMapper.find(accountId, peopleId)).consented();
    }

    /**
     * 记录同意。幂等：重复提交只刷新版本与时间。
     *
     * @param policyVersion 前端展示给用户的说明版本，必须等于服务端当前版本，防止对旧文案点同意
     */
    @Transactional
    public ConsentStatusDto grant(String accountId, String peopleId, String policyVersion) {
        accessGuard.assertOwned(accountId, peopleId);
        if (StringUtils.hasText(policyVersion)
                && !AssistantConstants.POLICY_VERSION.equals(policyVersion.trim())) {
            throw new BusinessException(400, "使用说明已更新，请刷新后重新确认");
        }
        LocalDateTime now = LocalDateTime.now(AssistantConstants.ZONE);
        AiConsent row = consentMapper.find(accountId, peopleId);
        if (row == null) {
            row = new AiConsent();
            row.setAccountId(accountId);
            row.setPeopleId(peopleId);
            row.setPolicyVersion(AssistantConstants.POLICY_VERSION);
            row.setConsentedAt(now);
            EntityMeta.onCreate(row);
            try {
                consentMapper.insert(row);
            } catch (DuplicateKeyException e) {
                // 并发双击：另一条已写入，按幂等处理
                row = consentMapper.find(accountId, peopleId);
            }
        } else if (!AssistantConstants.POLICY_VERSION.equals(row.getPolicyVersion())) {
            consentMapper.updateVersion(row.getId(), AssistantConstants.POLICY_VERSION, now);
            row = consentMapper.find(accountId, peopleId);
        }
        return toStatus(row);
    }

    private static ConsentStatusDto toStatus(AiConsent row) {
        boolean ok = row != null && AssistantConstants.POLICY_VERSION.equals(row.getPolicyVersion());
        return new ConsentStatusDto(
                ok,
                row == null ? null : row.getPolicyVersion(),
                AssistantConstants.POLICY_VERSION,
                row == null ? null : row.getConsentedAt());
    }
}
