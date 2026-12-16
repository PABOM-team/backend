package com.pabom.backend.handover.presentation;

import com.pabom.backend.config.SwaggerConfig;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import java.util.List;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class HandoverOpenApi {
    @Bean
    OpenApiCustomizer handoverPreviewOptionalAuthentication() {
        return api -> {
            if (api.getPaths() == null) return;
            var path = api.getPaths().get("/api/v1/handover-cards/{code}");
            if (path == null || path.getGet() == null) return;
            // An empty OpenAPI security requirement allows anonymous callers.
            path.getGet().setSecurity(List.of(
                    new SecurityRequirement(), new SecurityRequirement().addList(SwaggerConfig.AUTHORIZATION)));
        };
    }
}
