package com.healix.core.assistant.support;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.security.MessageDigest;
import java.util.HexFormat;

/**
 * 数字与指纹工具。事实表、洞察模板、模板回复都用同一种数字写法，
 * 这样数字接地校验可以按数值而不是字符串比较。
 */
public final class AssistantNumbers {

    private AssistantNumbers() {}

    /** 去掉多余小数 0 的纯文本：120.00 → 120，72.40 → 72.4。负号保留；正数不加前缀。 */
    public static String plain(BigDecimal v) {
        if (v == null) {
            return "";
        }
        BigDecimal s = v.stripTrailingZeros();
        if (s.scale() < 0) {
            s = s.setScale(0, RoundingMode.UNNECESSARY);
        }
        return s.toPlainString();
    }

    /**
     * 带符号的纯文本：正数前缀 {@code +}，负数保留 {@code -}，零为 {@code 0}。
     * 用于趋势 delta，避免正变化在摘要中丢失方向线索。
     */
    public static String plainSigned(BigDecimal v) {
        if (v == null) {
            return "";
        }
        String p = plain(v);
        if (v.signum() > 0) {
            return "+" + p;
        }
        return p;
    }

    /** 绝对值的纯文本，用于「下降 1.3」这类方向已由文字表达的差值。 */
    public static String plainAbs(BigDecimal v) {
        return v == null ? "" : plain(v.abs());
    }

    public static String sha256Hex(String raw) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(raw.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
