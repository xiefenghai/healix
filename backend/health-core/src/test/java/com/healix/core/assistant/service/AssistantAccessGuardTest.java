package com.healix.core.assistant.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.healix.common.exception.BusinessException;
import com.healix.core.patientcard.domain.AccountPatient;
import com.healix.core.patientcard.mapper.AccountPatientMapper;
import com.healix.core.patientcard.service.PeopleHomeContextService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/**
 * Phase 2-B Batch 4：就诊人归属校验（账号—卡片），不同 peopleId 不得串用。
 */
@ExtendWith(MockitoExtension.class)
class AssistantAccessGuardTest {

    @Mock
    private AccountPatientMapper accountPatientMapper;
    @Mock
    private PeopleHomeContextService peopleHomeContextService;

    private AssistantAccessGuard guard;

    @BeforeEach
    void setUp() {
        guard = new AssistantAccessGuard(accountPatientMapper, peopleHomeContextService);
    }

    @Test
    void assertOwned_matchingCard_ok() {
        AccountPatient card = new AccountPatient();
        when(accountPatientMapper.findByAccountAndPeople("acc-A", "people-A")).thenReturn(card);
        assertSame(card, guard.assertOwned("acc-A", "people-A"));
        verify(accountPatientMapper).findByAccountAndPeople("acc-A", "people-A");
    }

    @Test
    void assertOwned_otherPeopleId_forbidden() {
        when(accountPatientMapper.findByAccountAndPeople("acc-A", "people-B")).thenReturn(null);
        BusinessException ex =
                assertThrows(BusinessException.class, () -> guard.assertOwned("acc-A", "people-B"));
        assertEquals(403, ex.getCode());
    }

    @Test
    void assertOwned_blankPeople_badRequest() {
        BusinessException ex = assertThrows(BusinessException.class, () -> guard.assertOwned("acc-A", " "));
        assertEquals(400, ex.getCode());
        verifyNoInteractions(accountPatientMapper);
    }

    @Test
    void summarizeOwnedPath_resolveTenant_usesPeopleHomeContext() {
        when(peopleHomeContextService.resolveHomeTenantId("people-A")).thenReturn("tenant-A");
        assertEquals("tenant-A", guard.resolveTenantId("people-A"));
        verify(peopleHomeContextService).resolveHomeTenantId("people-A");
    }
}
