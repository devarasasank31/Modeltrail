package com.modeltrial.config;

import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

/**
 * Security configuration.
 *
 * <p><b>Threat model (documented honestly):</b> ModelTrial MVP is a trusted,
 * single-user local development tool. There is no login, so anything that can
 * reach the API port can create experiments and execute code from allow-listed
 * repositories. That is why:</p>
 * <ul>
 *   <li>execution is restricted to explicitly configured repository roots,</li>
 *   <li>consent must be recorded before a run launches,</li>
 *   <li>CORS is restricted to configured frontend origins instead of {@code *},</li>
 *   <li>CSRF is disabled only because the API is stateless and cookie-free.</li>
 * </ul>
 *
 * <p>Binding to localhost and putting an authenticating reverse proxy in front is
 * required before exposing this beyond one developer machine; see SECURITY.md.</p>
 */
@Configuration
@EnableWebSecurity
public class SecurityConfig {

    /** Comma-separated list of allowed frontend origins. */
    @Value("${modeltrial.cors.allowed-origins:http://localhost:5173,http://127.0.0.1:5173}")
    private List<String> allowedOrigins;

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
                // Stateless: no session cookie exists, so CSRF has no token to
                // protect and cross-site form posts cannot authenticate.
                .csrf(csrf -> csrf.disable())
                .sessionManagement(session ->
                        session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .cors(cors -> cors.configurationSource(corsConfigurationSource()))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(
                                "/api/health",
                                "/api-docs/**",
                                "/swagger-ui/**",
                                "/swagger-ui.html",
                                "/actuator/health",
                                "/actuator/health/**",
                                "/actuator/info",
                                "/error")
                        .permitAll()
                        // Everything else executes code or reads benchmark data;
                        // the MVP trusts the local operator for these.
                        .anyRequest().permitAll())
                .headers(headers -> headers
                        // The API serves JSON only; deny framing to reduce the
                        // impact of a malicious page embedding it.
                        .frameOptions(frame -> frame.deny())
                        .contentSecurityPolicy(csp ->
                                csp.policyDirectives("default-src 'none'; frame-ancestors 'none'")));
        return http.build();
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration configuration = new CorsConfiguration();
        // Explicit origins only — never "*" — so a random page cannot call the API.
        configuration.setAllowedOrigins(allowedOrigins);
        configuration.setAllowedMethods(List.of("GET", "POST", "PUT", "DELETE", "OPTIONS"));
        configuration.setAllowedHeaders(List.of("Content-Type", "Accept", "X-Requested-With"));
        configuration.setMaxAge(3600L);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/api/**", configuration);
        return source;
    }
}
