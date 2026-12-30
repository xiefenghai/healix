package com.healix.core.media;

import com.healix.common.exception.BusinessException;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * 对象键：{@code {keyPrefix}/org/{orgId}/patient/{peopleId}/{bizType}/{yyyyMM}/{uuid}.{ext}}。
 * 不归属具体患者的文件用 {@code shared} 代替 {@code patient/{peopleId}}。
 */
public final class MediaObjectKeys {

    public static final Set<String> PREFIXES = Set.of("dev", "test", "prod");

    private static final String ID = "[A-Za-z0-9_-]{1,64}";
    private static final Pattern ID_PATTERN = Pattern.compile("^" + ID + "$");
    private static final Pattern KEY = Pattern.compile("^(dev|test|prod)/org/" + ID + "/(patient/" + ID + "|shared)/"
            + "[a-z_]{1,32}/[0-9]{6}/[0-9a-f]{32}\\.(jpg|png|webp|pdf|mp4)$");
    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("yyyyMM");

    private MediaObjectKeys() {}

    public static String requirePrefix(String prefix) {
        if (prefix == null || !PREFIXES.contains(prefix)) {
            throw new IllegalStateException("COS_KEY_PREFIX 只能是 dev、test 或 prod");
        }
        return prefix;
    }

    public static String build(
            String prefix, String orgId, String peopleId, MediaBizType bizType, YearMonth month, String ext) {
        requirePrefix(prefix);
        String owner = peopleId == null || peopleId.isBlank() ? "shared" : "patient/" + requireId(peopleId);
        String key = prefix + "/org/" + requireId(orgId) + "/" + owner + "/" + bizType.pathSegment() + "/"
                + month.format(MONTH) + "/" + UUID.randomUUID().toString().replace("-", "") + "." + ext;
        return require(prefix, key);
    }

    /** 校验格式，并拒绝其他环境前缀的对象。 */
    public static String require(String prefix, String key) {
        if (key == null || !KEY.matcher(key).matches() || !key.startsWith(prefix + "/")) {
            throw new BusinessException(404, "文件不存在");
        }
        return key;
    }

    private static String requireId(String id) {
        if (id == null || !ID_PATTERN.matcher(id).matches()) {
            throw new BusinessException(400, "无法保存文件");
        }
        return id;
    }
}
