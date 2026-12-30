package com.healix.core.media;

import com.healix.common.exception.BusinessException;
import com.healix.core.media.domain.MediaFile;
import com.qcloud.cos.COS;
import com.qcloud.cos.COSClient;
import com.qcloud.cos.ClientConfig;
import com.qcloud.cos.auth.BasicCOSCredentials;
import com.qcloud.cos.endpoint.UserSpecifiedEndpointBuilder;
import com.qcloud.cos.exception.CosClientException;
import com.qcloud.cos.exception.CosServiceException;
import com.qcloud.cos.http.HttpMethodName;
import com.qcloud.cos.http.HttpProtocol;
import com.qcloud.cos.model.CannedAccessControlList;
import com.qcloud.cos.model.ObjectMetadata;
import com.qcloud.cos.model.PutObjectRequest;
import com.qcloud.cos.region.Region;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.time.Duration;
import java.util.Date;
import java.util.Locale;
import lombok.extern.slf4j.Slf4j;

/** 腾讯云 COS 私有存储：对象一律私有读，访问只发临时预签名地址。只操作当前环境的桶和前缀。 */
@Slf4j
public class TencentCosMediaStorageService implements MediaStorageService, AutoCloseable {

    private final COS client;
    /** 配置了自定义域名时单独用它签名，读写仍走默认域名 */
    private final COS signer;
    private final String bucket;
    private final String prefix;

    TencentCosMediaStorageService(COS client, String bucket, String prefix) {
        this(client, client, bucket, prefix);
    }

    private TencentCosMediaStorageService(COS client, COS signer, String bucket, String prefix) {
        this.client = client;
        this.signer = signer;
        this.bucket = bucket;
        this.prefix = MediaObjectKeys.requirePrefix(prefix);
    }

    public static TencentCosMediaStorageService create(MediaStorageProperties.Cos cos) {
        String prefix = MediaObjectKeys.requirePrefix(cos.getKeyPrefix());
        String domain = parseDomain(cos.getCustomDomain());
        BasicCOSCredentials cred = new BasicCOSCredentials(cos.getSecretId().trim(), cos.getSecretKey().trim());
        COSClient client = new COSClient(cred, clientConfig(cos.getRegion()));
        COS signer = client;
        if (domain != null) {
            ClientConfig custom = clientConfig(cos.getRegion());
            custom.setEndpointBuilder(new UserSpecifiedEndpointBuilder(domain, "service.cos.myqcloud.com"));
            signer = new COSClient(cred, custom);
        }
        return new TencentCosMediaStorageService(client, signer, cos.getBucket().trim(), prefix);
    }

    private static ClientConfig clientConfig(String region) {
        ClientConfig config = new ClientConfig(new Region(region.trim()));
        config.setHttpProtocol(HttpProtocol.https);
        config.setConnectionTimeout(10_000);
        config.setSocketTimeout(60_000);
        config.setMaxErrorRetry(2);
        return config;
    }

    /** 接受 https://host 或 host，返回主机名；未配置返回 null。 */
    static String parseDomain(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String v = raw.trim();
        try {
            URI uri = URI.create(v.contains("://") ? v : "https://" + v);
            boolean bare = uri.getPort() == -1 && uri.getUserInfo() == null && uri.getQuery() == null
                    && uri.getFragment() == null && (uri.getPath().isEmpty() || "/".equals(uri.getPath()));
            if ("https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null && bare) {
                return uri.getHost().toLowerCase(Locale.ROOT);
            }
        } catch (IllegalArgumentException e) {
            // 统一在下面报错
        }
        throw new IllegalStateException("COS_CUSTOM_DOMAIN 需为 https 域名，例如 https://media.example.com");
    }

    @Override
    public String type() {
        return COS;
    }

    @Override
    public String keyPrefix() {
        return prefix;
    }

    @Override
    public String bucket() {
        return bucket;
    }

    @Override
    public void put(String objectKey, InputStream body, long size, String mimeType, String contentDisposition) {
        ObjectMetadata meta = new ObjectMetadata();
        meta.setContentLength(size);
        meta.setContentType(mimeType);
        meta.setContentDisposition(contentDisposition);
        meta.setCacheControl("private, max-age=900");
        PutObjectRequest req = new PutObjectRequest(bucket, MediaObjectKeys.require(prefix, objectKey), body, meta)
                .withCannedAcl(CannedAccessControlList.Private);
        try {
            client.putObject(req);
        } catch (CosClientException e) {
            warn("put", e);
            throw new BusinessException("保存文件失败，请重试");
        }
    }

    @Override
    public byte[] read(MediaFile file) {
        String key = owned(file);
        try (InputStream in = client.getObject(bucket, key).getObjectContent()) {
            return in.readAllBytes();
        } catch (CosServiceException e) {
            warn("get", e);
            if (e.getStatusCode() == 404) {
                throw new BusinessException(404, "文件不存在");
            }
            throw new BusinessException("读取文件失败");
        } catch (CosClientException | IOException e) {
            warn("get", e);
            throw new BusinessException("读取文件失败");
        }
    }

    @Override
    public AccessUrl accessUrl(MediaFile file, Duration ttl, String portal) {
        String key = owned(file);
        Date expires = new Date(System.currentTimeMillis() + ttl.toMillis());
        try {
            return new AccessUrl(
                    signer.generatePresignedUrl(bucket, key, expires, HttpMethodName.GET).toString(), false);
        } catch (CosClientException e) {
            warn("presign", e);
            throw new BusinessException("生成文件链接失败");
        }
    }

    @Override
    public void delete(String objectKey) {
        try {
            client.deleteObject(bucket, MediaObjectKeys.require(prefix, objectKey));
        } catch (CosClientException e) {
            warn("delete", e);
        }
    }

    @Override
    public void close() {
        if (client instanceof COSClient c) {
            c.shutdown();
        }
        if (signer != client && signer instanceof COSClient c) {
            c.shutdown();
        }
    }

    /** 数据库从别的环境拷来时，不跨桶、跨前缀读取。 */
    private String owned(MediaFile file) {
        if (!bucket.equals(file.getBucket())) {
            log.warn("[Media] reject file from another bucket id={}", file.getId());
            throw new BusinessException(404, "文件不存在");
        }
        return MediaObjectKeys.require(prefix, file.getObjectKey());
    }

    private static void warn(String op, Exception e) {
        if (e instanceof CosServiceException s) {
            log.warn("[Media] cos {} failed status={} code={} requestId={}",
                    op, s.getStatusCode(), s.getErrorCode(), s.getRequestId());
        } else {
            log.warn("[Media] cos {} failed: {}", op, e.getClass().getSimpleName());
        }
    }
}
