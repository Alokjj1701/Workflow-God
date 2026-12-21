package io.workflowgod.server.files;

import io.workflowgod.server.WgProperties;
import jakarta.servlet.MultipartConfigElement;
import org.springframework.boot.web.servlet.MultipartConfigFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.unit.DataSize;

/**
 * The web server's own limit on uploads follows WG_UPLOAD_MAX_MB, so raising the upload size in one
 * place is enough (before, the server stopped files over 25 MB whatever that setting said).
 */
@Configuration
public class UploadLimits {

    @Bean
    public MultipartConfigElement multipartConfigElement(WgProperties props) {
        int mb = props.uploadMaxMbOrDefault();
        MultipartConfigFactory f = new MultipartConfigFactory();
        f.setMaxFileSize(DataSize.ofMegabytes(mb));
        f.setMaxRequestSize(DataSize.ofMegabytes(mb + 5L));
        return f.createMultipartConfig();
    }
}
