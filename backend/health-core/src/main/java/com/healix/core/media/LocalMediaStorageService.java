package com.healix.core.media;

import com.healix.common.exception.BusinessException;
import com.healix.core.media.domain.MediaFile;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import lombok.extern.slf4j.Slf4j;

/** 本地调试用：文件写本机目录，经受鉴权的后端接口读取。 */
@Slf4j
public class LocalMediaStorageService implements MediaStorageService {

    private final Path root;
    private final String prefix;

    public LocalMediaStorageService(String baseDir, String prefix) {
        this.root = Path.of(baseDir).toAbsolutePath().normalize();
        this.prefix = MediaObjectKeys.requirePrefix(prefix);
    }

    @Override
    public String type() {
        return LOCAL;
    }

    @Override
    public String keyPrefix() {
        return prefix;
    }

    @Override
    public String bucket() {
        return null;
    }

    @Override
    public void put(String objectKey, InputStream body, long size, String mimeType, String contentDisposition) {
        Path target = resolve(objectKey);
        try {
            Files.createDirectories(target.getParent());
            Files.copy(body, target);
        } catch (IOException e) {
            log.warn("[Media] local write failed: {}", e.getClass().getSimpleName());
            throw new BusinessException("保存文件失败，请重试");
        }
    }

    @Override
    public byte[] read(MediaFile file) {
        Path target = resolve(file.getObjectKey());
        if (!Files.isRegularFile(target)) {
            throw new BusinessException(404, "文件不存在");
        }
        try {
            return Files.readAllBytes(target);
        } catch (IOException e) {
            throw new BusinessException("读取文件失败");
        }
    }

    @Override
    public AccessUrl accessUrl(MediaFile file, Duration ttl, String portal) {
        resolve(file.getObjectKey());
        return new AccessUrl("/api/" + portal + "/v1/media/" + file.getId() + "/content", true);
    }

    @Override
    public void delete(String objectKey) {
        try {
            Files.deleteIfExists(resolve(objectKey));
        } catch (IOException e) {
            log.warn("[Media] local delete failed: {}", e.getClass().getSimpleName());
        }
    }

    private Path resolve(String key) {
        Path target = root.resolve(MediaObjectKeys.require(prefix, key)).normalize();
        if (!target.startsWith(root)) {
            throw new BusinessException(404, "文件不存在");
        }
        return target;
    }
}
