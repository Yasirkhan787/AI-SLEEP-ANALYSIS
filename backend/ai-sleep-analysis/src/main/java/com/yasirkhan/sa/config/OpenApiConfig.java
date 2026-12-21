package com.yasirkhan.sa.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OpenApiConfig {

    public static final String BEARER_AUTH_SCHEME = "bearerAuth";
    public static final String DEVICE_UID_SCHEME = "deviceUidAuth";
    public static final String DEVICE_KEY_SCHEME = "deviceKeyAuth";

    @Bean
    public OpenAPI sleepAnalysisOpenApi() {
        return new OpenAPI()
            .info(new Info()
                .title("AI Sleep Analysis API")
                .version("v1")
                .description("Phase 2 REST API for auth, user profile, device pairing, sleep sessions, IoT telemetry, and analytics."))
            .addSecurityItem(new SecurityRequirement().addList(BEARER_AUTH_SCHEME))
            .components(new Components()
                .addSecuritySchemes(BEARER_AUTH_SCHEME, new SecurityScheme()
                    .name(BEARER_AUTH_SCHEME)
                    .type(SecurityScheme.Type.HTTP)
                    .scheme("bearer")
                    .bearerFormat("JWT")
                    .description("Paste the JWT access token from /api/v1/auth/login or /api/v1/auth/register."))
                .addSecuritySchemes(DEVICE_UID_SCHEME, new SecurityScheme()
                    .name("X-Device-Uid")
                    .type(SecurityScheme.Type.APIKEY)
                    .in(SecurityScheme.In.HEADER)
                    .description("Unique paired device UID for /api/v1/iot/** endpoints."))
                .addSecuritySchemes(DEVICE_KEY_SCHEME, new SecurityScheme()
                    .name("X-Device-Key")
                    .type(SecurityScheme.Type.APIKEY)
                    .in(SecurityScheme.In.HEADER)
                    .description("Plaintext device key returned once by POST /api/v1/devices/pair.")));
    }
}
