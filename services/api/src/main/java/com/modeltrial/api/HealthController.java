package com.modeltrial.api;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.info.BuildProperties;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.modeltrial.config.ExecutionProperties;

import javax.sql.DataSource;

import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Liveness and readiness style health endpoint used by Docker health checks and
 * the frontend banner.
 *
 * <p>Reports only non-sensitive facts: version, database reachability, the number
 * of allow-listed repository roots and whether a work root exists. It never
 * returns environment values, connection strings or paths outside the work root.</p>
 */
@RestController
@RequestMapping("/api")
public class HealthController {

    private final DataSource dataSource;
    private final ExecutionProperties executionProperties;
    private final ObjectProvider<BuildProperties> buildProperties;

    /**
     * `BuildProperties` is injected through an {@link ObjectProvider} because it
     * only exists when the build-info goal has run. A missing version string is
     * a cosmetic loss; a missing bean must never stop the app from starting or
     * take the health endpoint down with it.
     */
    public HealthController(DataSource dataSource,
                            ExecutionProperties executionProperties,
                            ObjectProvider<BuildProperties> buildProperties) {
        this.dataSource = dataSource;
        this.executionProperties = executionProperties;
        this.buildProperties = buildProperties;
    }

    @GetMapping("/health")
    public ResponseEntity<ApiResponse<Map<String, Object>>> health() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", "UP");
        body.put("timestamp", Instant.now());
        body.put("version", version());
        body.put("database", databaseStatus());
        body.put("allowedRepositoryRoots", executionProperties.allowedRepositoryRoots().size());
        body.put("maxConcurrentRuns", executionProperties.maxConcurrentRuns());
        return ResponseEntity.ok(ApiResponse.ok(body));
    }

    private String version() {
        BuildProperties properties = buildProperties.getIfAvailable();
        return properties == null ? "0.1.0-SNAPSHOT" : properties.getVersion();
    }

    private String databaseStatus() {
        try (var connection = dataSource.getConnection()) {
            return connection.isValid(3) ? "UP" : "DOWN";
        } catch (Exception e) {
            return "DOWN";
        }
    }
}
