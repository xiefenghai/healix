package com.healix.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.healix.common.exception.BusinessException;
import com.healix.common.result.ApiResult;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;

/**
 * 同步 BusinessException → GlobalExceptionHandler HTTP / ApiResult.fail 契约。
 *
 * <p>层级：Handler 单元；配合 Facade 同步 rethrow 测试证明不会落到 HTTP 200 + FAILED Map。
 * 不声称完整 CAssistantController MockMvc 集成。
 */
class GlobalExceptionHandlerBusinessExceptionMappingTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    @Test
    void ordinaryBusinessError_mapsToBadRequest_andApiResultFail() {
        MockHttpServletResponse response = new MockHttpServletResponse();
        BusinessException ex = new BusinessException(422, "患者未入组");

        ApiResult<Void> body = handler.handleBusiness(ex, response);

        assertEquals(400, response.getStatus());
        assertEquals(422, body.code());
        assertEquals("患者未入组", body.message());
        assertNull(body.data());
    }

    @Test
    void conflictBusinessError_mapsToHttp409_andApiResultFail() {
        MockHttpServletResponse response = new MockHttpServletResponse();
        BusinessException ex = new BusinessException(409, "上一条消息正在处理中，请稍候");

        ApiResult<Void> body = handler.handleBusiness(ex, response);

        assertEquals(409, response.getStatus());
        assertEquals(409, body.code());
        assertEquals("上一条消息正在处理中，请稍候", body.message());
        assertNull(body.data());
    }

    @Test
    void rateLimitLike429_fallsThroughToBadRequest_perExistingMapping() {
        // 现有 Handler：仅 409/401/403/404 特殊映射；429 走 else → 400
        MockHttpServletResponse response = new MockHttpServletResponse();
        BusinessException ex = new BusinessException(429, "今日健康助手次数已用完，趋势与建议仍可查看");

        ApiResult<Void> body = handler.handleBusiness(ex, response);

        assertEquals(400, response.getStatus());
        assertEquals(429, body.code());
        assertEquals("今日健康助手次数已用完，趋势与建议仍可查看", body.message());
        assertNull(body.data());
    }
}
