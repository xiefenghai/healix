package com.healix.core.assistant.service;

import com.healix.common.exception.BusinessException;
import com.healix.core.patientcard.domain.AccountPatient;
import com.healix.core.patientcard.mapper.AccountPatientMapper;
import com.healix.core.patientcard.service.PeopleHomeContextService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * 助手接口的归属校验：账号必须仍持有该就诊人卡片。
 *
 * <p>JWT 在 select 时签发，卡片之后被解绑时旧 Token 仍可能带着 patientId，
 * 所以每次请求都再查 account_patient，解绑立即失效（与 CareChatFacade.contactCareTeam 同口径）。
 */
@Component
@RequiredArgsConstructor
public class AssistantAccessGuard {

    private final AccountPatientMapper accountPatientMapper;
    private final PeopleHomeContextService peopleHomeContextService;

    /** 账号—就诊人卡片归属；不通过抛 403。 */
    public AccountPatient assertOwned(String accountId, String peopleId) {
        if (!StringUtils.hasText(accountId)) {
            throw new BusinessException(403, "无权访问该就诊人");
        }
        if (!StringUtils.hasText(peopleId)) {
            throw new BusinessException(400, "请先添加或选择就诊人");
        }
        AccountPatient card = accountPatientMapper.findByAccountAndPeople(accountId, peopleId);
        if (card == null) {
            throw new BusinessException(403, "无权访问该就诊人");
        }
        return card;
    }

    /**
     * 解析读取领域数据用的家庭租户：ACTIVE 入组 → 档案存储租户。
     * 返回 null 表示没有租户，调用方把依赖租户的切片当 EMPTY，而不是抛错。
     */
    public String resolveTenantId(String peopleId) {
        return peopleHomeContextService.resolveHomeTenantId(peopleId);
    }

    /** 在管判定的唯一口径：有效机构入组。助手自己再查，不信前端传来的 inCare。 */
    public boolean isInCare(String peopleId) {
        return peopleHomeContextService.hasActiveMembership(peopleId);
    }
}
