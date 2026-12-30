package com.healix.core.media;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** healix.storage.*，密钥只从环境变量注入。 */
@Getter
@Setter
@ConfigurationProperties(prefix = "healix.storage")
public class MediaStorageProperties {

    private String type = "local";
    private long presignTtlSeconds = 900;
    private Local local = new Local();
    private Cos cos = new Cos();

    @Getter
    @Setter
    public static class Local {
        private String baseDir = "./data/uploads";
    }

    /** 不生成 toString，避免密钥进日志。 */
    @Getter
    @Setter
    public static class Cos {
        private String secretId = "";
        private String secretKey = "";
        private String region = "ap-shanghai";
        private String bucket = "";
        private String keyPrefix = "dev";
        /** 可选，存储桶绑定的自定义域名，只用于生成访问链接 */
        private String customDomain = "";
    }
}
