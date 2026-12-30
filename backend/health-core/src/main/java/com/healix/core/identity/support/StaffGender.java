package com.healix.core.identity.support;

import com.healix.common.exception.BusinessException;
import java.util.Locale;
import org.springframework.util.StringUtils;

/** 职员性别：仅接受 MALE / FEMALE，空值表示未填写。 */
public final class StaffGender {

    private StaffGender() {}

    public static String normalizeOptional(String gender) {
        if (!StringUtils.hasText(gender)) {
            return null;
        }
        String raw = gender.trim();
        String upper = raw.toUpperCase(Locale.ROOT);
        if ("MALE".equals(upper) || "男".equals(raw) || "M".equals(upper)) {
            return "MALE";
        }
        if ("FEMALE".equals(upper) || "女".equals(raw) || "F".equals(upper)) {
            return "FEMALE";
        }
        throw new BusinessException(400, "性别只能是男或女");
    }
}
