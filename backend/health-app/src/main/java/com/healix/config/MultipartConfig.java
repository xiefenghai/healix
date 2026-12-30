package com.healix.config;

import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Set;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.MultiValueMap;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.multipart.MultipartHttpServletRequest;
import org.springframework.web.multipart.support.StandardServletMultipartResolver;
import org.springframework.web.servlet.DispatcherServlet;

/** 全局上限按媒体上传放宽到 50MB，其余上传接口保持原来的 5MB / 21MB。 */
@Configuration
public class MultipartConfig {

    private static final long MB = 1024L * 1024L;
    private static final long LEGACY_FILE = 5 * MB;
    private static final long LEGACY_REQUEST = 21 * MB;
    private static final Set<String> MEDIA_UPLOADS = Set.of("/api/b/v1/media/upload", "/api/c/v1/media/upload");

    @Bean(name = DispatcherServlet.MULTIPART_RESOLVER_BEAN_NAME)
    public StandardServletMultipartResolver multipartResolver() {
        return new StandardServletMultipartResolver() {
            @Override
            public MultipartHttpServletRequest resolveMultipart(HttpServletRequest request) {
                String path = request.getRequestURI().substring(request.getContextPath().length());
                if (MEDIA_UPLOADS.contains(path)) {
                    return super.resolveMultipart(request);
                }
                if (request.getContentLengthLong() > LEGACY_REQUEST) {
                    throw new MaxUploadSizeExceededException(LEGACY_REQUEST);
                }
                MultipartHttpServletRequest resolved = super.resolveMultipart(request);
                MultiValueMap<String, MultipartFile> files = resolved.getMultiFileMap();
                long total = 0;
                for (List<MultipartFile> list : files.values()) {
                    for (MultipartFile f : list) {
                        if (f.getSize() > LEGACY_FILE) {
                            throw new MaxUploadSizeExceededException(LEGACY_FILE);
                        }
                        total += f.getSize();
                    }
                }
                if (total > LEGACY_REQUEST) {
                    throw new MaxUploadSizeExceededException(LEGACY_REQUEST);
                }
                return resolved;
            }
        };
    }
}
