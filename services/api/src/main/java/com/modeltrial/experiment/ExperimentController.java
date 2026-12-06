package com.modeltrial.experiment;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.UriComponentsBuilder;

import com.modeltrial.api.ApiException;
import com.modeltrial.api.ApiResponse;
import com.modeltrial.domain.Experiment;
import com.modeltrial.domain.ExperimentStatus;
import com.modeltrial.domain.ModelConfiguration;
import com.modeltrial.domain.ModelRun;
import com.modeltrial.experiment.dto.ExperimentDtos.ExperimentRequest;
import com.modeltrial.experiment.dto.ExperimentDtos.ExperimentResponse;
import com.modeltrial.experiment.dto.ExperimentDtos.ExperimentSummary;
import com.modeltrial.experiment.dto.ExperimentDtos.ModelConfigurationResponse;
import com.modeltrial.experiment.dto.ExperimentDtos.RunSummary;
import com.modeltrial.repository.ExperimentRepository;
import com.modeltrial.repository.LikePatterns;
import com.modeltrial.repository.ModelConfigurationRepository;
import com.modeltrial.repository.ModelRunRepository;

import jakarta.validation.Valid;

/**
 * REST API for experiments (create, read, update, delete, duplicate, list).
 */
@RestController
@RequestMapping("/api/experiments")
public class ExperimentController {

    private static final int MAX_PAGE_SIZE = 100;

    private final ExperimentService experimentService;
    private final ExperimentRepository experimentRepository;
    private final ModelConfigurationRepository modelConfigurationRepository;
    private final ModelRunRepository modelRunRepository;

    public ExperimentController(ExperimentService experimentService,
                                ExperimentRepository experimentRepository,
                                ModelConfigurationRepository modelConfigurationRepository,
                                ModelRunRepository modelRunRepository) {
        this.experimentService = experimentService;
        this.experimentRepository = experimentRepository;
        this.modelConfigurationRepository = modelConfigurationRepository;
        this.modelRunRepository = modelRunRepository;
    }

    @PostMapping
    public ResponseEntity<ApiResponse<ExperimentResponse>> create(
            @Valid @RequestBody ExperimentRequest request,
            UriComponentsBuilder uriBuilder) {

        Experiment experiment = experimentService.create(toEntity(request));
        var location = uriBuilder.path("/api/experiments/{id}")
                .buildAndExpand(experiment.getId()).toUri();
        return ResponseEntity.created(location)
                .body(ApiResponse.ok(toResponse(experiment)));
    }

    @GetMapping
    public ResponseEntity<ApiResponse<List<ExperimentSummary>>> list(
            @RequestParam(required = false) String search,
            @RequestParam(required = false) ExperimentStatus status,
            @RequestParam(required = false) Instant from,
            @RequestParam(required = false) Instant to,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {

        Pageable pageable = PageRequest.of(clampPage(page), clampSize(size),
                Sort.by(Sort.Direction.DESC, "createdAt"));
        // from/to are never bound as null: an untyped null Instant is rejected
        // by PostgreSQL, so an absent filter is expressed as a real bound that
        // sits outside every experiment window. See ExperimentRepository.search.
        Page<Experiment> result = experimentRepository.search(
                status, LikePatterns.of(search),
                ExperimentRepository.lowerBound(from),
                ExperimentRepository.upperBound(to),
                pageable);
        return ResponseEntity.ok(ApiResponse.ok(
                result.map(this::toSummary).getContent(),
                ApiResponse.PageMeta.of(result.getNumber(), result.getSize(),
                        result.getTotalElements())));
    }

    @GetMapping("/{id}")
    public ResponseEntity<ApiResponse<ExperimentResponse>> get(@PathVariable Long id) {
        return ResponseEntity.ok(ApiResponse.ok(toResponse(experimentService.get(id))));
    }

    @PutMapping("/{id}")
    public ResponseEntity<ApiResponse<ExperimentResponse>> update(
            @PathVariable Long id, @Valid @RequestBody ExperimentRequest request) {
        Experiment updated = experimentService.update(id, toEntity(request));
        return ResponseEntity.ok(ApiResponse.ok(toResponse(updated)));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<ApiResponse<Void>> delete(@PathVariable Long id) {
        experimentService.delete(id);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{id}/duplicate")
    public ResponseEntity<ApiResponse<ExperimentResponse>> duplicate(
            @PathVariable Long id,
            @RequestParam(required = false) String name,
            UriComponentsBuilder uriBuilder) {

        Experiment copy = experimentService.duplicate(id, name);
        var location = uriBuilder.path("/api/experiments/{id}")
                .buildAndExpand(copy.getId()).toUri();
        return ResponseEntity.status(HttpStatus.CREATED)
                .header("Location", location.toString())
                .body(ApiResponse.ok(toResponse(copy)));
    }

    // ---- mapping ----

    private Experiment toEntity(ExperimentRequest request) {
        Experiment experiment = new Experiment();
        applyRequest(experiment, request);
        return experiment;
    }

    private void applyRequest(Experiment experiment, ExperimentRequest request) {
        experiment.setName(trim(request.name(), "name"));
        experiment.setDescription(blankToNull(request.description()));
        experiment.setTaskTitle(trim(request.taskTitle(), "taskTitle"));
        experiment.setTaskDescription(trim(request.taskDescription(), "taskDescription"));
        experiment.setRepositoryPath(trim(request.repositoryPath(), "repositoryPath"));
        experiment.setBaseBranch(blankToNull(request.baseBranch()) == null
                ? "HEAD" : request.baseBranch().trim());
        experiment.setBaseCommit(blankToNull(request.baseCommit()));
        experiment.setTestCommand(blankToNull(request.testCommand()));
        experiment.setBuildCommand(blankToNull(request.buildCommand()));
        experiment.setLintCommand(blankToNull(request.lintCommand()));
        experiment.setCustomValidationCommand(blankToNull(request.customValidationCommand()));
        if (request.maxExecutionTimeMs() != null) {
            experiment.setMaxExecutionTimeMs(request.maxExecutionTimeMs());
        }
        if (request.maxOutputBytes() != null) {
            experiment.setMaxOutputBytes(request.maxOutputBytes());
        }
        experiment.setExecutionConsent(Boolean.TRUE.equals(request.executionConsent()));

        experiment.getModelConfigurations().clear();
        if (request.modelConfigurations() != null) {
            for (var configRequest : request.modelConfigurations()) {
                ModelConfiguration configuration = new ModelConfiguration();
                configuration.setProvider(trim(configRequest.provider(), "provider"));
                configuration.setModelIdentifier(
                        trim(configRequest.modelIdentifier(), "modelIdentifier"));
                configuration.setDisplayName(blankToNull(configRequest.displayName()) == null
                        ? configRequest.modelIdentifier().trim()
                        : configRequest.displayName().trim());
                configuration.setExecutionTimeoutMs(configRequest.executionTimeoutMs());
                configuration.setConfigurationReference(
                        blankToNull(configRequest.configurationReference()));
                experiment.addModelConfiguration(configuration);
            }
        }
    }

    private ExperimentResponse toResponse(Experiment experiment) {
        List<ModelConfigurationResponse> configurations =
                experiment.getModelConfigurations().stream()
                        .map(c -> new ModelConfigurationResponse(
                                c.getId(), c.getProvider(), c.getModelIdentifier(),
                                c.getDisplayName(), c.getExecutionTimeoutMs(),
                                c.getConfigurationReference()))
                        .toList();

        List<ModelRun> runs = modelRunRepository.findByExperimentIdOrderByIdAsc(experiment.getId());
        List<RunSummary> runSummaries = runs.stream().map(run -> new RunSummary(
                run.getId(),
                run.getModelConfiguration().getId(),
                run.getModelConfiguration().getDisplayName(),
                run.getModelConfiguration().getProvider(),
                run.getModelConfiguration().getModelIdentifier(),
                run.getStatus(),
                run.getAttempt(),
                run.getStartedAt(),
                run.getCompletedAt(),
                run.resolveDurationMs(),
                run.getStatusDetail(),
                run.getErrorMessage()
        )).toList();

        return new ExperimentResponse(
                experiment.getId(),
                experiment.getName(),
                experiment.getDescription(),
                experiment.getTaskTitle(),
                experiment.getTaskDescription(),
                experiment.getRepositoryPath(),
                experiment.getBaseBranch(),
                experiment.getBaseCommit(),
                experiment.getStatus(),
                experiment.isExecutionConsent(),
                experiment.getTestCommand(),
                experiment.getBuildCommand(),
                experiment.getLintCommand(),
                experiment.getCustomValidationCommand(),
                experiment.getMaxExecutionTimeMs(),
                experiment.getMaxOutputBytes(),
                experiment.getCreatedAt(),
                experiment.getUpdatedAt(),
                configurations,
                runSummaries,
                runs.size()
        );
    }

    private ExperimentSummary toSummary(Experiment experiment) {
        int modelCount = modelConfigurationRepository
                .findByExperimentIdOrderByIdAsc(experiment.getId()).size();
        long runCount = modelRunRepository.countByExperimentId(experiment.getId());
        long completed = modelRunRepository.countByExperimentIdAndStatus(
                experiment.getId(), com.modeltrial.domain.RunStatus.COMPLETED);
        return new ExperimentSummary(
                experiment.getId(),
                experiment.getName(),
                experiment.getTaskTitle(),
                experiment.getStatus(),
                experiment.getRepositoryPath(),
                modelCount,
                runCount,
                completed,
                experiment.getCreatedAt(),
                experiment.getUpdatedAt()
        );
    }

    // ---- helpers ----

    private static String trim(String value, String field) {
        if (value == null || value.isBlank()) {
            throw ApiException.badRequest("Field '" + field + "' is required.");
        }
        return value.trim();
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static int clampPage(int page) {
        return Math.max(0, page);
    }

    private static int clampSize(int size) {
        return Math.min(Math.max(1, size), MAX_PAGE_SIZE);
    }
}
