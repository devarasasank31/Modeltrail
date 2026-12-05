package com.modeltrial.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Contact;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.info.License;
import io.swagger.v3.oas.models.security.SecurityScheme;

/**
 * OpenAPI metadata served at {@code /api-docs} and {@code /swagger-ui.html}.
 */
@Configuration
public class OpenApiConfig {

    @Bean
    public OpenAPI modelTrialOpenApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("ModelTrial API")
                        .description("""
                                REST API for ModelTrial — a platform that compares AI coding \
                                models on identical programming tasks using real execution \
                                evidence (logs, Git diffs, test and build results).

                                Every metric is measured; anything not observed is reported as \
                                unavailable rather than estimated.""")
                        .version("0.1.0")
                        .license(new License().name("MIT")
                                .url("https://github.com/devarasasank31/Modeltrail/blob/main/LICENSE"))
                        .contact(new Contact().name("ModelTrial")
                                .url("https://github.com/devarasasank31/Modeltrail")))
                .components(new Components()
                        .addSecuritySchemes("bearer", new SecurityScheme()
                                .type(SecurityScheme.Type.HTTP)
                                .scheme("bearer")
                                .description("Not used in the single-user MVP; reserved for "
                                        + "future authenticated deployments.")));
    }
}
