package com.healix.core.media;

import com.healix.common.exception.BusinessException;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Set;

/** 文件用途。 */
public enum MediaBizType {
    CHAT_IMAGE(EnumSet.of(MediaKind.IMAGE)),
    CHAT_FILE(EnumSet.of(MediaKind.PDF, MediaKind.VIDEO)),
    LAB_REPORT(EnumSet.of(MediaKind.IMAGE, MediaKind.PDF));

    private final Set<MediaKind> kinds;

    MediaBizType(Set<MediaKind> kinds) {
        this.kinds = kinds;
    }

    public boolean allows(MediaKind kind) {
        return kinds.contains(kind);
    }

    public boolean isChat() {
        return this == CHAT_IMAGE || this == CHAT_FILE;
    }

    public String pathSegment() {
        return name().toLowerCase(Locale.ROOT);
    }

    public static MediaBizType parse(String raw) {
        if (raw != null) {
            for (MediaBizType t : values()) {
                if (t.name().equalsIgnoreCase(raw.trim())) {
                    return t;
                }
            }
        }
        throw new BusinessException(400, "不支持的文件用途");
    }
}
