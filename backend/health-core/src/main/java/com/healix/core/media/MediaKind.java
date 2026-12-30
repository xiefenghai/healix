package com.healix.core.media;

/** 文件大类与体积上限。 */
public enum MediaKind {
    IMAGE("图片", 10),
    PDF("PDF 文件", 20),
    VIDEO("视频", 50);

    public static final long MAX_BYTES = 50L * 1024 * 1024;

    private final String label;
    private final int maxMb;

    MediaKind(String label, int maxMb) {
        this.label = label;
        this.maxMb = maxMb;
    }

    public String label() {
        return label;
    }

    public int maxMb() {
        return maxMb;
    }

    public long maxBytes() {
        return maxMb * 1024L * 1024L;
    }
}
