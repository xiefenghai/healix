package com.healix.core.media;

import java.util.Arrays;
import java.util.Locale;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.util.StringUtils;

@Slf4j
@Configuration
@EnableConfigurationProperties(MediaStorageProperties.class)
public class MediaStorageConfig {

    @Bean
    public MediaStorageService mediaStorageService(MediaStorageProperties props, Environment env) {
        boolean prodProfile = Arrays.stream(env.getActiveProfiles()).anyMatch(p -> p.equalsIgnoreCase("prod"));
        return create(props, prodProfile);
    }

    static MediaStorageService create(MediaStorageProperties props, boolean prodProfile) {
        if (props.getPresignTtlSeconds() < 60 || props.getPresignTtlSeconds() > 3600) {
            throw new IllegalStateException("healix.storage.presign-ttl-seconds 需在 60 到 3600 之间");
        }
        MediaStorageProperties.Cos cos = props.getCos();
        String prefix = MediaObjectKeys.requirePrefix(cos.getKeyPrefix() == null ? null : cos.getKeyPrefix().trim());
        cos.setKeyPrefix(prefix);
        String type = props.getType() == null ? "" : props.getType().trim().toLowerCase(Locale.ROOT);
        if (type.isEmpty() || MediaStorageService.LOCAL.equals(type)) {
            log.info("[Media] storage=local prefix={}", prefix);
            return new LocalMediaStorageService(props.getLocal().getBaseDir(), prefix);
        }
        if (!MediaStorageService.COS.equals(type)) {
            throw new IllegalStateException("STORAGE_TYPE 只能是 local 或 cos");
        }
        boolean dev = "dev".equals(prefix);
        if (prodProfile && dev) {
            throw new IllegalStateException("生产环境使用 COS 时，COS_KEY_PREFIX 必须设为 prod 或 test");
        }
        boolean ready = StringUtils.hasText(cos.getSecretId())
                && StringUtils.hasText(cos.getSecretKey())
                && StringUtils.hasText(cos.getBucket())
                && StringUtils.hasText(cos.getRegion());
        if (!ready) {
            // 测试与线上缺配置直接失败，避免文件悄悄落到容器本地盘
            if (!dev) {
                throw new IllegalStateException("使用 COS 存储需配置 COS_SECRET_ID、COS_SECRET_KEY、COS_REGION、COS_BUCKET");
            }
            log.warn("[Media] COS 配置不完整，已回落到本地存储");
            return new LocalMediaStorageService(props.getLocal().getBaseDir(), prefix);
        }
        MediaStorageService service = TencentCosMediaStorageService.create(cos);
        log.info("[Media] storage=cos region={} bucket={} prefix={} domain={}", cos.getRegion(), cos.getBucket(), prefix,
                TencentCosMediaStorageService.parseDomain(cos.getCustomDomain()));
        return service;
    }
}
