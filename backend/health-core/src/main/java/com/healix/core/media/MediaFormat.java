package com.healix.core.media;

import com.healix.common.exception.BusinessException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Set;

/** 允许上传的格式白名单。以文件头为准，扩展名与声明的 MIME 只做一致性校验。 */
public enum MediaFormat {
    JPG(MediaKind.IMAGE, "jpg", "image/jpeg", Set.of("jpg", "jpeg"), Set.of("image/jpeg", "image/jpg", "image/pjpeg")),
    PNG(MediaKind.IMAGE, "png", "image/png", Set.of("png"), Set.of("image/png", "image/x-png")),
    WEBP(MediaKind.IMAGE, "webp", "image/webp", Set.of("webp"), Set.of("image/webp")),
    PDF(MediaKind.PDF, "pdf", "application/pdf", Set.of("pdf"), Set.of("application/pdf", "application/x-pdf")),
    MP4(MediaKind.VIDEO, "mp4", "video/mp4", Set.of("mp4"), Set.of("video/mp4", "application/mp4"));

    public static final int HEAD_BYTES = 16;
    static final String UNSUPPORTED = "仅支持 JPG、PNG、WEBP 图片，PDF 文件和 MP4 视频";

    private static final Set<String> MP4_BRANDS =
            Set.of("isom", "iso2", "iso4", "iso5", "iso6", "mp41", "mp42", "avc1", "M4V ", "dash", "mmp4", "MSNV");

    private final MediaKind kind;
    private final String ext;
    private final String mime;
    private final Set<String> exts;
    private final Set<String> mimes;

    MediaFormat(MediaKind kind, String ext, String mime, Set<String> exts, Set<String> mimes) {
        this.kind = kind;
        this.ext = ext;
        this.mime = mime;
        this.exts = exts;
        this.mimes = mimes;
    }

    public MediaKind kind() {
        return kind;
    }

    public String ext() {
        return ext;
    }

    public String mime() {
        return mime;
    }

    public static MediaFormat ofMime(String mime) {
        for (MediaFormat f : values()) {
            if (f.mime.equals(mime)) {
                return f;
            }
        }
        return null;
    }

    public static MediaFormat detect(byte[] head, String fileName, String declaredMime) {
        MediaFormat actual = sniff(head);
        if (actual == null) {
            throw new BusinessException(400, UNSUPPORTED);
        }
        String ext = extensionOf(fileName);
        if (!ext.isEmpty()) {
            MediaFormat named = byExt(ext);
            if (named == null) {
                throw new BusinessException(400, UNSUPPORTED);
            }
            checkSame(named, actual);
        }
        String mime = declaredMime == null ? "" : declaredMime.split(";")[0].trim().toLowerCase(Locale.ROOT);
        // 部分手机浏览器不给类型，此时只看文件头
        if (!mime.isEmpty() && !"application/octet-stream".equals(mime)) {
            MediaFormat declared = byDeclared(mime);
            if (declared == null) {
                throw new BusinessException(400, UNSUPPORTED);
            }
            checkSame(declared, actual);
        }
        return actual;
    }

    /** 图片之间改错后缀很常见，按真实格式保存；跨大类则拒绝。 */
    private static void checkSame(MediaFormat claimed, MediaFormat actual) {
        if (claimed.kind != actual.kind) {
            throw new BusinessException(400, "文件内容与格式不符，请重新选择");
        }
    }

    static String extensionOf(String fileName) {
        if (fileName == null) {
            return "";
        }
        int dot = fileName.lastIndexOf('.');
        return dot < 0 ? "" : fileName.substring(dot + 1).trim().toLowerCase(Locale.ROOT);
    }

    private static MediaFormat byExt(String ext) {
        for (MediaFormat f : values()) {
            if (f.exts.contains(ext)) {
                return f;
            }
        }
        return null;
    }

    private static MediaFormat byDeclared(String mime) {
        for (MediaFormat f : values()) {
            if (f.mimes.contains(mime)) {
                return f;
            }
        }
        return null;
    }

    static MediaFormat sniff(byte[] b) {
        if (b == null || b.length < 8) {
            return null;
        }
        if ((b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xD8 && (b[2] & 0xFF) == 0xFF) {
            return JPG;
        }
        if ((b[0] & 0xFF) == 0x89 && ascii(b, 1, 3).equals("PNG") && b[4] == 0x0D && b[5] == 0x0A
                && b[6] == 0x1A && b[7] == 0x0A) {
            return PNG;
        }
        if (ascii(b, 0, 5).equals("%PDF-")) {
            return PDF;
        }
        if (b.length >= 12) {
            if (ascii(b, 0, 4).equals("RIFF") && ascii(b, 8, 4).equals("WEBP")) {
                return WEBP;
            }
            if (ascii(b, 4, 4).equals("ftyp") && MP4_BRANDS.contains(ascii(b, 8, 4))) {
                return MP4;
            }
        }
        return null;
    }

    private static String ascii(byte[] b, int off, int len) {
        return new String(b, off, len, StandardCharsets.ISO_8859_1);
    }
}
