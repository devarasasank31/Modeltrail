package com.modeltrial.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.modeltrial.domain.ModelRun;
import com.modeltrial.domain.RunStatus;
import com.modeltrial.repository.ExperimentRepository;
import com.modeltrial.repository.ModelConfigurationRepository;
import com.modeltrial.repository.ModelRunRepository;

import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * End-to-end HTTP tests against a real PostgreSQL instance.
 *
 * <p>These are tagged {@code requires-docker} and excluded from the default
 * {@code mvn test} run so that unit tests stay runnable without a Docker
 * daemon; run them with {@code -Pintegration}.</p>
 *
 * <p>They exist because the first request made against the running stack
 * revealed a bug no unit test could have found: {@code GET /api/experiments}
 * returned 500, because wrapping the nullable search parameter in
 * {@code concat()} made PostgreSQL reject {@code lower(bytea)}. Exercising the
 * real query against the real database is the only way to catch that.</p>
 */
@Tag("requires-docker")
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class ApiIntegrationTest {

    @Container
    @SuppressWarnings("unused")
    static final PostgreSQLContainer<?> POSTGRES =
            new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void overrideDatasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @TempDir
    static Path tempDir;

    @Autowired
    TestRestTemplate rest;

    @Autowired
    ObjectMapper mapper;

    @Autowired
    ExperimentRepository experimentRepository;

    @Autowired
    ModelRunRepository modelRunRepository;

    @Autowired
    ModelConfigurationRepository modelConfigurationRepository;

    private static Path gitRepo;
    private static Path allowedRoot;

    @BeforeAll
    static void createGitRepository() throws Exception {
        // The test profile allow-lists exactly one directory, mirroring how the
        // deployment allow-lists ./fixtures. The fixture repository therefore
        // has to live inside it, and everything else in the temp tree is
        // genuinely outside — which is what makes the refusal tests real.
        allowedRoot = Path.of(System.getProperty("java.io.tmpdir"),
                "modeltrial-allowed");
        Files.createDirectories(allowedRoot);

        gitRepo = allowedRoot.resolve("api-fixture-" + System.nanoTime());
        Files.createDirectories(gitRepo);
        run(allowedRoot, "git", "init", "-q", gitRepo.toString());
        Files.writeString(gitRepo.resolve("README.md"), "# fixture\n");
        run(gitRepo, "git", "add", ".");
        run(gitRepo, "git", "-c", "user.email=test@example.com",
                "-c", "user.name=Test", "commit", "-q", "-m", "initial");
    }

    private static void run(Path cwd, String... command) throws Exception {
        Process process = new ProcessBuilder(command)
                .directory(cwd.toFile())
                .redirectErrorStream(true)
                .start();
        boolean finished = process.waitFor(60, TimeUnit.SECONDS);
        assertThat(finished).as("command timed out: %s", String.join(" ", command)).isTrue();
        assertThat(process.exitValue())
                .as("command failed: %s", String.join(" ", command))
                .isZero();
    }

    // ---- helpers ----

    private ResponseEntity<String> get(String path) {
        return rest.getForEntity(path, String.class);
    }

    private ResponseEntity<String> post(String path, String body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        return rest.exchange(path, HttpMethod.POST, new HttpEntity<>(body, headers),
                String.class);
    }

    private ResponseEntity<String> put(String path, String body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        return rest.exchange(path, HttpMethod.PUT, new HttpEntity<>(body, headers),
                String.class);
    }

    private ResponseEntity<String> delete(String path) {
        return rest.exchange(path, HttpMethod.DELETE, null, String.class);
    }

    private JsonNode body(ResponseEntity<String> response) throws Exception {
        assertThat(response.getBody()).as("response body").isNotNull();
        return mapper.readTree(response.getBody());
    }

    /**
     * Reads the {@code error} object of a failed response.
     *
     * <p>The raw body is attached to the failure message on purpose: without
     * it, a response that omits the envelope surfaces as a bare
     * NullPointerException at the call site, which says nothing about what the
     * server actually sent.</p>
     */
    private JsonNode errorEnvelope(ResponseEntity<String> response) throws Exception {
        JsonNode error = body(response).get("error");
        assertThat(error)
                .as("error envelope (status %s), body was: %s",
                        response.getStatusCode(), response.getBody())
                .isNotNull();
        return error;
    }

    /** Experiment id from a create/duplicate response; the id lives under {@code data}. */
    private long createdId(ResponseEntity<String> response) throws Exception {
        return body(response).get("data").get("id").asLong();
    }

    /** Minimal valid experiment payload; callers override what they need. */
    private String experimentJson(String name) {
        return """
                {
                  "name": %s,
                  "taskTitle": "Integration test task",
                  "taskDescription": "Fix the seeded bug without changing the tests.",
                  "repositoryPath": %s,
                  "baseBranch": "HEAD",
                  "testCommand": "node test/run-tests.js",
                  "buildCommand": "node build.js",
                  "executionConsent": true,
                  "modelConfigurations": [
                    { "provider": "manual", "modelIdentifier": "human-baseline",
                      "displayName": "Human" }
                  ]
                }
                """.formatted(quote(name), quote(gitRepo.toString()));
    }

    private static String quote(String value) {
        return "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }

    // ---- health ----

    @Test
    @DisplayName("health reports the API and database as up")
    void healthReportsUp() throws Exception {
        ResponseEntity<String> response = get("/api/health");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode data = body(response).get("data");
        assertThat(data.get("status").asText()).isEqualTo("UP");
        assertThat(data.get("database").asText()).isEqualTo("UP");
        assertThat(data.get("allowedRepositoryRoots").asInt()).isGreaterThan(0);
        // Never leak connection details through the health endpoint.
        assertThat(response.getBody()).doesNotContain("jdbc:postgresql");
        assertThat(response.getBody()).doesNotContain("password");
    }

    @Test
    @DisplayName("the OpenAPI document and Swagger UI are served")
    void openApiIsServed() {
        assertThat(get("/api-docs").getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(get("/swagger-ui.html").getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    // ---- experiment lifecycle ----

    @Test
    @DisplayName("an empty experiment list is a 200, not a 500")
    void emptyExperimentListIsOk() throws Exception {
        // Regression: this exact request failed with
        // "function lower(bytea) does not exist" before the query was fixed.
        ResponseEntity<String> response = get("/api/experiments?size=100");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode envelope = body(response);
        assertThat(envelope.get("success").asBoolean()).isTrue();
        assertThat(envelope.get("data").isArray()).isTrue();
        // Other tests in this class create experiments, so the invariant is
        // internal consistency, not emptiness.
        JsonNode page = envelope.get("meta").get("page");
        assertThat(envelope.get("data").size()).isEqualTo(page.get("total").asInt());
        assertThat(page.get("size").asInt()).isEqualTo(100);
    }

    @Test
    @DisplayName("experiment create, read, update and delete round-trip")
    void lifecycleRoundTrip() throws Exception {
        String name = "lifecycle-" + System.nanoTime();

        ResponseEntity<String> created = post("/api/experiments", experimentJson(name));
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(created.getHeaders().getLocation()).isNotNull();
        long id = createdId(created);

        ResponseEntity<String> fetched = get("/api/experiments/" + id);
        assertThat(fetched.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode data = body(fetched).get("data");
        assertThat(data.get("name").asText()).isEqualTo(name);
        assertThat(data.get("repositoryPath").asText()).isEqualTo(gitRepo.toString());
        assertThat(data.get("modelConfigurations")).hasSize(1);
        assertThat(data.get("runCount").asInt()).isZero();
        assertThat(data.get("status").asText()).isEqualTo("DRAFT");

        // Update: same payload with a different task title.
        String updated = experimentJson(name).replace("Integration test task",
                "Updated task title");
        ResponseEntity<String> saved = put("/api/experiments/" + id, updated);
        assertThat(saved.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(body(saved).get("data").get("taskTitle").asText())
                .isEqualTo("Updated task title");

        ResponseEntity<String> removed = delete("/api/experiments/" + id);
        assertThat(removed.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);

        assertThat(get("/api/experiments/" + id).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    @DisplayName("the list endpoint filters by search text")
    void searchFiltersByText() throws Exception {
        String unique = "Searchable" + System.nanoTime();
        String other = "Unrelated" + System.nanoTime();

        long first = createdId(post("/api/experiments", experimentJson(unique)));
        long second = createdId(post("/api/experiments", experimentJson(other)));

        try {
            ResponseEntity<String> response =
                    get("/api/experiments?search=" + unique.toLowerCase());
            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
            JsonNode data = body(response).get("data");
            assertThat(data.size()).isEqualTo(1);
            assertThat(data.get(0).get("id").asLong()).isEqualTo(first);

            // A term matching nothing is an empty page, not an error.
            ResponseEntity<String> none = get("/api/experiments?search=zzz-no-match-zzz");
            assertThat(none.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(body(none).get("data").size()).isZero();

            // Paging metadata stays accurate alongside filtering.
            ResponseEntity<String> all = get("/api/experiments?size=1");
            assertThat(all.getStatusCode()).isEqualTo(HttpStatus.OK);
            JsonNode page = body(all).get("meta").get("page");
            assertThat(page.get("size").asInt()).isEqualTo(1);
            assertThat(page.get("total").asLong())
                    .isGreaterThanOrEqualTo(2);
            assertThat(page.get("hasMore").asBoolean()).isTrue();
        } finally {
            delete("/api/experiments/" + first);
            delete("/api/experiments/" + second);
        }
    }

    @Test
    @DisplayName("status filtering narrows the list")
    void searchFiltersByStatus() throws Exception {
        String name = "StatusFilter" + System.nanoTime();
        long id = createdId(post("/api/experiments", experimentJson(name)));

        try {
            ResponseEntity<String> drafts =
                    get("/api/experiments?status=DRAFT&search=" + name);
            assertThat(drafts.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(body(drafts).get("data").size()).isEqualTo(1);

            ResponseEntity<String> running =
                    get("/api/experiments?status=RUNNING&search=" + name);
            assertThat(running.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(body(running).get("data").size()).isZero();

            // An unknown status is a 400, not a 500.
            ResponseEntity<String> bogus = get("/api/experiments?status=NOT_A_STATUS");
            assertThat(bogus.getStatusCode().is4xxClientError()).isTrue();
            assertThat(body(bogus).get("success").asBoolean()).isFalse();
        } finally {
            delete("/api/experiments/" + id);
        }
    }

    // ---- validation and errors ----

    @Test
    @DisplayName("a missing required field is a 400 naming the field")
    void missingFieldIsBadRequest() throws Exception {
        // repositoryPath is a real Windows path, so it must go through quote():
        // splicing it in raw produces invalid JSON and the request would never
        // reach the controller's validation at all.
        String payload = """
                {"taskTitle":"no name","repositoryPath":%s,
                 "executionConsent":true}
                """.formatted(quote(gitRepo.toString()));

        ResponseEntity<String> response = post("/api/experiments", payload);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        JsonNode error = errorEnvelope(response);
        assertThat(error.get("code").asText()).isNotBlank();
        // The controller raises a plain badRequest, so the field is named in
        // the message rather than in a structured fieldErrors list.
        assertThat(error.get("message").asText()).contains("name");
        assertThat(response.getBody()).doesNotContain("Exception");
    }

    @Test
    @DisplayName("an unparseable request body is a 400 in the shared envelope")
    void malformedJsonUsesTheEnvelope() throws Exception {
        // A truncated body must not fall through to the container's bare error
        // page: every failure, including one the controller never sees, still
        // has to carry the envelope the frontend and the docs promise.
        ResponseEntity<String> response = post("/api/experiments",
                "{\"taskTitle\":\"truncated\",");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(errorEnvelope(response).get("code").asText())
                .isEqualTo("MALFORMED_REQUEST");
        assertThat(response.getBody()).doesNotContain("Exception");
    }

    @Test
    @DisplayName("an unsupported media type is a 415 in the shared envelope")
    void unsupportedMediaTypeUsesTheEnvelope() throws Exception {
        // Content the API cannot consume is the caller's mistake, not a server
        // fault: it must answer 415 with the envelope, not fall through to the
        // last-resort handler's 500 INTERNAL_ERROR.
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_XML);
        ResponseEntity<String> response = rest.exchange("/api/experiments",
                HttpMethod.POST,
                new HttpEntity<>("<?xml version=\"1.0\"?><experiment/>", headers),
                String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNSUPPORTED_MEDIA_TYPE);
        JsonNode error = errorEnvelope(response);
        assertThat(error.get("code").asText()).isEqualTo("UNSUPPORTED_MEDIA_TYPE");
        assertThat(error.get("message").asText()).contains("application/xml");
        assertThat(error.get("path").asText()).isEqualTo("/api/experiments");
        assertThat(response.getBody()).doesNotContain("Exception");
    }

    @Test
    @DisplayName("a repository outside the allow-list is refused")
    void repositoryOutsideAllowListIsRefused() throws Exception {
        // A real directory with a real .git, but outside the allow-listed root:
        // it must be refused for its location, not for being missing.
        Path outside = tempDir.resolve("outside-repo");
        Files.createDirectories(outside.resolve(".git"));

        String name = "Outside" + System.nanoTime();
        String payload = experimentJson(name).replace(
                quote(gitRepo.toString()), quote(outside.toString()));

        ResponseEntity<String> response = post("/api/experiments", payload);

        // RepositoryValidator raises `forbidden` for an allow-list violation.
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(errorEnvelope(response).get("code").asText())
                .isEqualTo("FORBIDDEN");
        assertThat(errorEnvelope(response).get("message").asText())
                .containsIgnoringCase("allow-list");
    }

    @Test
    @DisplayName("an unknown experiment is a 404 in the standard envelope")
    void unknownExperimentIsNotFound() throws Exception {
        ResponseEntity<String> response = get("/api/experiments/99999999");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        JsonNode error = errorEnvelope(response);
        assertThat(error.get("code").asText()).isEqualTo("NOT_FOUND");
        assertThat(error.get("message").asText()).contains("does not exist");
        assertThat(response.getBody()).doesNotContain("Exception");
        assertThat(response.getBody()).doesNotContain("at com.modeltrial");
    }

    @Test
    @DisplayName("an unknown run is a 404, and lifecycle verbs refuse it")
    void unknownRunIsNotFound() {
        assertThat(get("/api/runs/99999999").getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(post("/api/runs/99999999/cancel", "{}").getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(post("/api/runs/99999999/retry", "{}").getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(get("/api/runs/99999999/logs").getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(get("/api/runs/99999999/diff").getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    @DisplayName("a run list and a single run are readable once runs exist")
    void runReadsWithRunsExistAreOk() throws Exception {
        // Regression: the run endpoints answered 500 LazyInitializationException
        // the moment an experiment actually had runs. Mapping a run reads
        // run.experiment.getName() and run.modelConfiguration.* after the
        // session has closed (open-in-view is deliberately off), and both
        // associations are LAZY -- so the first real e2e experiment, with two
        // queued runs, could not list them. Empty lists never touched a proxy,
        // which is exactly why the suite had stayed green.
        String name = "RunReads" + System.nanoTime();
        JsonNode created = body(post("/api/experiments", experimentJson(name)))
                .get("data");
        long id = created.get("id").asLong();
        long configurationId =
                created.get("modelConfigurations").get(0).get("id").asLong();

        try {
            ModelRun run = new ModelRun();
            run.setExperiment(experimentRepository.findById(id).orElseThrow());
            run.setModelConfiguration(
                    modelConfigurationRepository.findById(configurationId).orElseThrow());
            run.setStatus(RunStatus.PENDING);
            run.setAttempt(1);
            modelRunRepository.save(run);

            ResponseEntity<String> list = get("/api/experiments/" + id + "/runs");
            assertThat(list.getStatusCode()).isEqualTo(HttpStatus.OK);
            JsonNode runs = body(list).get("data");
            assertThat(runs.size()).isEqualTo(1);
            assertThat(runs.get(0).get("experimentName").asText()).isEqualTo(name);
            assertThat(runs.get(0).get("displayName").asText()).isEqualTo("Human");

            ResponseEntity<String> single = get("/api/runs/" + run.getId());
            assertThat(single.getStatusCode()).isEqualTo(HttpStatus.OK);
            JsonNode detail = body(single).get("data");
            assertThat(detail.get("experimentName").asText()).isEqualTo(name);
            assertThat(detail.get("modelIdentifier").asText())
                    .isEqualTo("human-baseline");
            assertThat(single.getBody()).doesNotContain("Exception");
        } finally {
            delete("/api/experiments/" + id);
        }
    }

    // ---- comparison and reports ----

    @Test
    @DisplayName("comparing an experiment that has no runs is a clear 400")
    void comparisonWithoutRunsIsBadRequest() throws Exception {
        String name = "NoRuns" + System.nanoTime();
        long id = createdId(post("/api/experiments", experimentJson(name)));

        try {
            ResponseEntity<String> response =
                    get("/api/experiments/" + id + "/comparison");
            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
            assertThat(errorEnvelope(response).get("message").asText())
                    .contains("no runs");
        } finally {
            delete("/api/experiments/" + id);
        }
    }

    @Test
    @DisplayName("a report for an experiment with no runs is a clear 400")
    void reportWithoutRunsIsBadRequest() throws Exception {
        String name = "Report" + System.nanoTime();
        long id = createdId(post("/api/experiments", experimentJson(name)));

        try {
            ResponseEntity<String> response =
                    get("/api/experiments/" + id + "/report");
            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
            assertThat(errorEnvelope(response).get("message").asText())
                    .contains("no runs");
        } finally {
            delete("/api/experiments/" + id);
        }
    }

    @Test
    @DisplayName("a report renders once a run exists, with a safe download filename")
    void reportRendersWithSeededRun() throws Exception {
        String name = "Seeded Report (v2)!" + System.nanoTime();
        ResponseEntity<String> createdResponse = post("/api/experiments", experimentJson(name));
        JsonNode created = body(createdResponse).get("data");
        long id = created.get("id").asLong();
        long configurationId = created.get("modelConfigurations").get(0).get("id").asLong();

        try {
            // Seed a completed run directly: the report's job is to render
            // persisted evidence, so a terminal run is enough to exercise it
            // without invoking the execution engine.
            ModelRun run = new ModelRun();
            run.setExperiment(experimentRepository.findById(id).orElseThrow());
            run.setModelConfiguration(
                    modelConfigurationRepository.findById(configurationId).orElseThrow());
            run.setStatus(RunStatus.COMPLETED);
            run.setAttempt(1);
            run.setBaselineCommit("0000000000000000000000000000000000000000");
            run.setDurationMs(1_500L);
            run.setExitCode(0);
            modelRunRepository.save(run);

            ResponseEntity<String> response =
                    get("/api/experiments/" + id + "/report");
            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
            JsonNode report = body(response).get("data");
            assertThat(report.get("experiment").get("name").asText()).isEqualTo(name);
            assertThat(report.get("runs").size()).isEqualTo(1);

            // The experiment name contains spaces and punctuation; the export
            // filename must be sanitised to [A-Za-z0-9._-]. Because the name is
            // already plain ASCII, Content-Disposition is emitted in the simple
            // quoted form — no RFC 2047 `=?UTF-8?Q?…?=` encoding, which browsers
            // disagree about how to decode.
            ResponseEntity<String> markdown =
                    get("/api/experiments/" + id + "/report/markdown");
            assertThat(markdown.getStatusCode()).isEqualTo(HttpStatus.OK);
            String disposition = markdown.getHeaders().getFirst("Content-Disposition");
            assertThat(disposition).isNotNull();
            assertThat(disposition).contains("attachment");
            assertThat(disposition).doesNotContain("(");
            assertThat(disposition).doesNotContain("!");
            assertThat(disposition).doesNotContain("=?UTF-8?");
            assertThat(disposition).containsPattern(
                    "filename=\"[A-Za-z0-9._-]+-report\\.md\"");

            // JSON export carries the same filename contract.
            ResponseEntity<String> json =
                    get("/api/experiments/" + id + "/report/json");
            assertThat(json.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(json.getHeaders().getFirst("Content-Disposition"))
                    .containsPattern("filename=\"[A-Za-z0-9._-]+-report\\.json\"");

            // The comparison now has a run to look at, but a single run can
            // never produce a winner — the guard must refuse, not guess.
            ResponseEntity<String> comparison =
                    get("/api/experiments/" + id + "/comparison");
            assertThat(comparison.getStatusCode()).isEqualTo(HttpStatus.OK);
            JsonNode verdict = body(comparison).get("data").get("verdict");
            assertThat(verdict.get("declared").asBoolean()).isFalse();
            assertThat(verdict.get("reason").asText()).isNotBlank();
        } finally {
            // Deleting an experiment that already has runs used to fail with a
            // NOT NULL violation on model_runs.model_configuration_id, because
            // Hibernate removed the configuration before the run. Asserting the
            // status here keeps that regression from hiding in a cleanup block
            // that nobody checks.
            ResponseEntity<String> removed = delete("/api/experiments/" + id);
            assertThat(removed.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        }
    }

    // ---- providers and dashboard ----

    @Test
    @DisplayName("the provider catalogue includes the manual provider")
    void providersAreListed() throws Exception {
        ResponseEntity<String> response = get("/api/providers");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode data = body(response).get("data");
        assertThat(data.size()).isGreaterThanOrEqualTo(3);

        List<String> ids = new java.util.ArrayList<>();
        data.forEach(node -> ids.add(node.get("provider").asText()));
        assertThat(ids).contains("manual", "openai-compatible", "opencode");

        // Capabilities must be declared honestly rather than assumed.
        data.forEach(node -> {
            assertThat(node.has("automated")).isTrue();
            assertThat(node.has("reportsTokenUsage")).isTrue();
            assertThat(node.get("notes").isArray()).isTrue();
        });
    }

    @Test
    @DisplayName("provider validation never echoes a credential back")
    void providerValidationIsMasked() throws Exception {
        ResponseEntity<String> response = post("/api/providers/validate",
                """
                {"provider":"openai-compatible",
                 "configuration":{"apiKeyEnvVar":"OPENAI_API_KEY"}}
                """);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode data = body(response).get("data");
        assertThat(data.get("provider").asText()).isEqualTo("openai-compatible");
        assertThat(data.has("valid")).isTrue();
        assertThat(data.get("problems").isArray()).isTrue();

        // Whatever comes back must be a reference, never a value.
        data.get("maskedConfiguration").fields().forEachRemaining(entry -> {
            assertThat(entry.getValue().asText()).doesNotContain("sk-");
            assertThat(entry.getValue().asText()).doesNotContain("Bearer");
        });
    }

    @Test
    @DisplayName("dashboard statistics come from persisted data only")
    void dashboardReportsCounts() throws Exception {
        ResponseEntity<String> response = get("/api/dashboard/stats");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode data = body(response).get("data");
        assertThat(data.has("totalExperiments")).isTrue();
        assertThat(data.has("totalRuns")).isTrue();
        assertThat(data.get("topModels").isArray()).isTrue();
        assertThat(data.get("recentExperiments").isArray()).isTrue();
        assertThat(data.get("latestResults").isArray()).isTrue();
        // Sample sizes must accompany averages so a null average is
        // interpretable rather than ambiguous.
        assertThat(data.has("testPassRateSampleSize")).isTrue();
        assertThat(data.has("durationSampleSize")).isTrue();
    }

    // ---- envelope contract ----

    @Test
    @DisplayName("every error response uses the shared envelope")
    void errorsUseTheSharedEnvelope() throws Exception {
        Map<String, String> cases = Map.of(
                "/api/experiments/0", "404",
                "/api/runs/0", "404",
                "/api/experiments/0/report", "404");

        for (var entry : cases.entrySet()) {
            ResponseEntity<String> response = get(entry.getKey());
            JsonNode envelope = body(response);
            assertThat(envelope.get("success").asBoolean())
                    .as("success flag for %s", entry.getKey())
                    .isFalse();
            JsonNode error = envelope.get("error");
            assertThat(error)
                    .as("error envelope for %s, body was: %s",
                            entry.getKey(), response.getBody())
                    .isNotNull();
            assertThat(error.get("code").asText())
                    .as("error code for %s", entry.getKey())
                    .isNotBlank();
            assertThat(error.get("message").asText())
                    .as("error message for %s", entry.getKey())
                    .isNotBlank();
            assertThat(error.get("path").asText())
                    .as("error path for %s", entry.getKey())
                    .isEqualTo(entry.getKey());
        }
    }

    @Test
    @DisplayName("the repository allow-list rejects a sibling directory")
    void allowListRejectsSiblingDirectory() throws Exception {
        // Shares the allow-listed root's name as a string prefix but is not
        // inside it — string-prefix containment would wrongly accept this.
        Path sibling = Files.createTempDirectory("modeltrial-allowed-sibling-");
        Files.createDirectories(sibling.resolve(".git"));
        String name = "Sibling" + System.nanoTime();
        String payload = experimentJson(name).replace(
                quote(gitRepo.toString()), quote(sibling.toString()));

        ResponseEntity<String> response = post("/api/experiments", payload);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(errorEnvelope(response).get("code").asText())
                .isEqualTo("FORBIDDEN");
        assertThat(errorEnvelope(response).get("message").asText())
                .contains("allow-list");
    }

    @Test
    @DisplayName("duplicate creates an independent copy")
    void duplicateCreatesCopy() throws Exception {
        String name = "Original" + System.nanoTime();
        long id = createdId(post("/api/experiments", experimentJson(name)));

        try {
            ResponseEntity<String> copy =
                    post("/api/experiments/" + id + "/duplicate", null);
            assertThat(copy.getStatusCode()).isEqualTo(HttpStatus.CREATED);
            JsonNode data = body(copy).get("data");
            assertThat(data.get("id").asLong()).isNotEqualTo(id);
            assertThat(data.get("name").asText()).isNotEqualTo(name);

            // The copy must not carry runs across (there are none here, but the
            // count must be explicitly zero rather than inherited).
            assertThat(data.get("runCount").asInt()).isZero();

            delete("/api/experiments/" + data.get("id").asLong());
        } finally {
            delete("/api/experiments/" + id);
        }
    }

    @Test
    @DisplayName("the experiment repository is usable in transactions")
    void repositoryIsUsable() {
        assertThat(experimentRepository.count()).isGreaterThanOrEqualTo(0);
    }
}
