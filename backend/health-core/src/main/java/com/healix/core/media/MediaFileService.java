package com.healix.core.media;

import com.healix.common.exception.BusinessException;
import com.healix.common.util.SnowflakeId;
import com.healix.core.job.support.JobCronSupport;
import com.healix.core.media.domain.MediaFile;
import com.healix.core.media.mapper.MediaFileMapper;
import java.io.IOException;
import java.io.InputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/** 文件的校验、保存与签发。这里不判断登录人权限，对外入口见 {@link MediaAccessService}。 */
@Slf4j
@Service
public class MediaFileService {

    public static final String STAFF = "STAFF";
    public static final String PATIENT = "PATIENT";
    public static final String PORTAL_B = "b";
    public static final String PORTAL_C = "c";

    private static final int MAX_NAME = 120;

    private final MediaStorageService storage;
    private final MediaFileMapper mapper;
    private final Duration ttl;

    public MediaFileService(MediaStorageService storage, MediaFileMapper mapper, MediaStorageProperties props) {
        this.storage = storage;
        this.mapper = mapper;
        this.ttl = Duration.ofSeconds(props.getPresignTtlSeconds());
    }

    @FunctionalInterface
    public interface Source {
        InputStream open() throws IOException;
    }

    /** @param bizType 为空时按文件类型归为沟通图片或沟通文件 */
    public record Upload(
            String tenantId,
            String orgId,
            String peopleId,
            String bizType,
            String uploaderType,
            String uploaderId,
            String fileName,
            String declaredMime,
            long size,
            Source source) {}

    public record Content(byte[] body, String mimeType, String name, MediaKind kind) {}

    public MediaFile store(Upload up) {
        if (up.size() <= 0) {
            throw new BusinessException(400, "文件内容为空");
        }
        if (up.size() > MediaKind.MAX_BYTES) {
            throw new BusinessException(400, "文件不能超过 50MB");
        }
        MediaBizType requested = up.bizType() == null || up.bizType().isBlank() ? null : MediaBizType.parse(up.bizType());
        byte[] head;
        try (InputStream in = up.source().open()) {
            head = in.readNBytes(MediaFormat.HEAD_BYTES);
        } catch (IOException e) {
            throw new BusinessException(400, "读取上传文件失败");
        }
        MediaFormat format = MediaFormat.detect(head, up.fileName(), up.declaredMime());
        MediaKind kind = format.kind();
        MediaBizType bizType = requested != null
                ? requested
                : kind == MediaKind.IMAGE ? MediaBizType.CHAT_IMAGE : MediaBizType.CHAT_FILE;
        if (!bizType.allows(kind)) {
            throw new BusinessException(400, "这里不支持上传" + kind.label());
        }
        if (up.size() > kind.maxBytes()) {
            throw new BusinessException(400, kind.label() + "不能超过 " + kind.maxMb() + "MB");
        }

        String key = MediaObjectKeys.build(
                storage.keyPrefix(), up.orgId(), up.peopleId(), bizType, YearMonth.now(JobCronSupport.ZONE), format.ext());
        String name = cleanName(up.fileName(), format);
        try (InputStream in = up.source().open()) {
            storage.put(key, in, up.size(), format.mime(), disposition(name));
        } catch (IOException e) {
            throw new BusinessException("保存文件失败，请重试");
        }

        MediaFile row = new MediaFile();
        row.setId(SnowflakeId.nextBizId());
        row.setTenantId(up.tenantId());
        row.setOrgId(up.orgId());
        row.setPeopleId(up.peopleId());
        row.setBizType(bizType.name());
        row.setStorageType(storage.type());
        row.setBucket(storage.bucket());
        row.setObjectKey(key);
        row.setOriginalName(name);
        row.setMimeType(format.mime());
        row.setFileSize(up.size());
        row.setUploaderType(up.uploaderType());
        row.setUploaderId(up.uploaderId());
        row.setCreatedAt(LocalDateTime.now());
        try {
            mapper.insert(row);
        } catch (RuntimeException e) {
            storage.delete(key);
            throw e;
        }
        return row;
    }

    public MediaFile find(String fileId) {
        return fileId == null || fileId.isBlank() ? null : mapper.findById(fileId.trim());
    }

    /** 取属于该机构该患者的文件，否则 404。 */
    public MediaFile requireOwned(String tenantId, String orgId, String peopleId, String fileId) {
        MediaFile f = find(fileId);
        if (f == null
                || !Objects.equals(tenantId, f.getTenantId())
                || !Objects.equals(orgId, f.getOrgId())
                || !Objects.equals(peopleId, f.getPeopleId())) {
            throw new BusinessException(404, "文件不存在");
        }
        return f;
    }

    public Content read(MediaFile f) {
        MediaFormat format = requireFormat(f);
        return new Content(storage.read(f), format.mime(), f.getOriginalName(), format.kind());
    }

    public MediaFileDto issue(MediaFile f, String portal) {
        requireFormat(f);
        MediaFileDto dto = describe(f);
        MediaStorageService.AccessUrl access = storage.accessUrl(f, ttl, portal);
        dto.setUrl(access.url());
        dto.setAuthRequired(access.authRequired());
        dto.setExpiresIn(ttl.toSeconds());
        return dto;
    }

    /** 批量签发。单个文件不可用时只返回基本信息，不影响整批。 */
    public Map<String, MediaFileDto> issueAll(String tenantId, Collection<String> ids, String portal) {
        Map<String, MediaFileDto> out = new HashMap<>();
        if (ids == null || ids.isEmpty()) {
            return out;
        }
        for (MediaFile f : mapper.listByIds(ids)) {
            if (!Objects.equals(tenantId, f.getTenantId())) {
                continue;
            }
            try {
                out.put(f.getId(), issue(f, portal));
            } catch (BusinessException e) {
                out.put(f.getId(), describe(f));
            }
        }
        return out;
    }

    public static MediaKind kindOf(MediaFile f) {
        MediaFormat format = MediaFormat.ofMime(f.getMimeType());
        return format == null ? null : format.kind();
    }

    public static String disposition(String name) {
        String encoded = URLEncoder.encode(name == null ? "file" : name, StandardCharsets.UTF_8).replace("+", "%20");
        return "inline; filename*=UTF-8''" + encoded;
    }

    private MediaFormat requireFormat(MediaFile f) {
        MediaFormat format = MediaFormat.ofMime(f.getMimeType());
        if (format == null || !storage.type().equals(f.getStorageType())) {
            log.warn("[Media] file unavailable in current storage id={} stored={}", f.getId(), f.getStorageType());
            throw new BusinessException(404, "文件不存在");
        }
        return format;
    }

    private static MediaFileDto describe(MediaFile f) {
        MediaFileDto dto = new MediaFileDto();
        dto.setFileId(f.getId());
        dto.setBizType(f.getBizType());
        MediaKind kind = kindOf(f);
        dto.setKind(kind == null ? null : kind.name());
        dto.setName(f.getOriginalName());
        dto.setMimeType(f.getMimeType());
        dto.setSize(f.getFileSize() == null ? 0 : f.getFileSize());
        return dto;
    }

    /** 去掉路径与控制字符，扩展名以真实格式为准。 */
    static String cleanName(String raw, MediaFormat format) {
        String name = raw == null ? "" : raw;
        name = name.substring(Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\')) + 1);
        name = name.replaceAll("[\\p{Cntrl}\\p{Cf}\"<>|*?:]", "").trim();
        int dot = name.lastIndexOf('.');
        String base = (dot > 0 ? name.substring(0, dot) : name).trim();
        if (base.isEmpty()) {
            base = switch (format.kind()) {
                case IMAGE -> "图片";
                case PDF -> "报告";
                case VIDEO -> "视频";
            };
        }
        if (base.length() > MAX_NAME) {
            base = base.substring(0, MAX_NAME);
        }
        return base + "." + format.ext();
    }
}
