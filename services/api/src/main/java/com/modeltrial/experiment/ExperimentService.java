package com.modeltrial.experiment;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.modeltrial.api.ApiException;
import com.modeltrial.domain.Experiment;
import com.modeltrial.domain.ExperimentStatus;
import com.modeltrial.domain.ModelConfiguration;
import com.modeltrial.repository.ExperimentRepository;

/**
 * Creating, updating and duplicating experiments.
 *
 * <p>All writes are transactional so a partially-configured experiment is never
 * persisted: model configurations are cascaded with the parent.</p>
 */
@Service
public class ExperimentService {

    private static final int MAX_MODEL_CONFIGURATIONS = 10;

    private final ExperimentRepository experimentRepository;
    private final RepositoryValidator repositoryValidator;

    public ExperimentService(ExperimentRepository experimentRepository,
                             RepositoryValidator repositoryValidator) {
        this.experimentRepository = experimentRepository;
        this.repositoryValidator = repositoryValidator;
    }

    @Transactional
    public Experiment create(Experiment experiment) {
        ensureUniqueName(experiment.getName(), null);
        validateModelConfigurations(experiment.getModelConfigurations());
        repositoryValidator.validateRepositoryPath(experiment.getRepositoryPath());
        return experimentRepository.save(experiment);
    }

    @Transactional
    public Experiment update(Long id, Experiment incoming) {
        Experiment existing = get(id);
        if (existing.getStatus() == ExperimentStatus.RUNNING) {
            throw ApiException.conflict(
                    "An experiment that is currently running cannot be edited.");
        }
        ensureUniqueName(incoming.getName(), id);
        validateModelConfigurations(incoming.getModelConfigurations());
        if (!existing.getRepositoryPath().equals(incoming.getRepositoryPath())) {
            repositoryValidator.validateRepositoryPath(incoming.getRepositoryPath());
        }
        applyFields(existing, incoming);
        return experimentRepository.save(existing);
    }

    /**
     * Copies the configuration (never the run history) into a new draft experiment.
     */
    @Transactional
    public Experiment duplicate(Long id, String newName) {
        Experiment source = get(id);
        Experiment copy = new Experiment();
        copy.setName(newName == null || newName.isBlank()
                ? source.getName() + " (copy)" : newName.trim());
        copy.setDescription(source.getDescription());
        copy.setTaskTitle(source.getTaskTitle());
        copy.setTaskDescription(source.getTaskDescription());
        copy.setRepositoryPath(source.getRepositoryPath());
        copy.setBaseBranch(source.getBaseBranch());
        copy.setBaseCommit(source.getBaseCommit());
        copy.setTestCommand(source.getTestCommand());
        copy.setBuildCommand(source.getBuildCommand());
        copy.setLintCommand(source.getLintCommand());
        copy.setCustomValidationCommand(source.getCustomValidationCommand());
        copy.setMaxExecutionTimeMs(source.getMaxExecutionTimeMs());
        copy.setMaxOutputBytes(source.getMaxOutputBytes());
        // Consent is intentionally NOT copied: it must be re-affirmed per launch.
        copy.setExecutionConsent(false);
        copy.setStatus(ExperimentStatus.DRAFT);
        for (ModelConfiguration configuration : source.getModelConfigurations()) {
            ModelConfiguration duplicate = new ModelConfiguration();
            duplicate.setProvider(configuration.getProvider());
            duplicate.setModelIdentifier(configuration.getModelIdentifier());
            duplicate.setDisplayName(configuration.getDisplayName());
            duplicate.setExecutionTimeoutMs(configuration.getExecutionTimeoutMs());
            duplicate.setConfigurationReference(configuration.getConfigurationReference());
            copy.addModelConfiguration(duplicate);
        }
        ensureUniqueName(copy.getName(), null);
        return experimentRepository.save(copy);
    }

    @Transactional
    public void delete(Long id) {
        Experiment experiment = get(id);
        if (experiment.getStatus() == ExperimentStatus.RUNNING) {
            throw ApiException.conflict(
                    "Cancel the running experiment before deleting it.");
        }
        experimentRepository.delete(experiment);
    }

    /**
     * Reads one experiment, with its model configurations already loaded.
     *
     * <p>The configurations are fetched eagerly because callers map the entity
     * outside any transaction: with {@code open-in-view} off, a lazy collection
     * is unusable once this method returns.</p>
     */
    public Experiment get(Long id) {
        return experimentRepository.findWithConfigurations(id)
                .orElseThrow(() -> ApiException.notFound(
                        "Experiment " + id + " does not exist."));
    }

    private void applyFields(Experiment target, Experiment source) {
        target.setName(source.getName());
        target.setDescription(source.getDescription());
        target.setTaskTitle(source.getTaskTitle());
        target.setTaskDescription(source.getTaskDescription());
        target.setRepositoryPath(source.getRepositoryPath());
        target.setBaseBranch(source.getBaseBranch());
        target.setBaseCommit(source.getBaseCommit());
        target.setTestCommand(source.getTestCommand());
        target.setBuildCommand(source.getBuildCommand());
        target.setLintCommand(source.getLintCommand());
        target.setCustomValidationCommand(source.getCustomValidationCommand());
        target.setMaxExecutionTimeMs(source.getMaxExecutionTimeMs());
        target.setMaxOutputBytes(source.getMaxOutputBytes());
        target.setExecutionConsent(source.isExecutionConsent());

        target.getModelConfigurations().clear();
        source.getModelConfigurations().forEach(target::addModelConfiguration);
    }

    private void ensureUniqueName(String name, Long ignoreId) {
        experimentRepository.findByNameIgnoreCase(name).ifPresent(existing -> {
            if (ignoreId == null || !existing.getId().equals(ignoreId)) {
                throw ApiException.conflict(
                        "An experiment named \"" + name + "\" already exists.");
            }
        });
    }

    private void validateModelConfigurations(List<ModelConfiguration> configurations) {
        if (configurations == null || configurations.isEmpty()) {
            throw ApiException.badRequest(
                    "Select at least one model configuration before saving.");
        }
        if (configurations.size() > MAX_MODEL_CONFIGURATIONS) {
            throw ApiException.badRequest(
                    "At most " + MAX_MODEL_CONFIGURATIONS + " model configurations are allowed.");
        }
        List<String> seen = new ArrayList<>();
        for (ModelConfiguration configuration : configurations) {
            String provider = configuration.getProvider();
            if (provider == null || provider.isBlank()) {
                throw ApiException.badRequest("Every model configuration needs a provider.");
            }
            if (configuration.getModelIdentifier() == null
                    || configuration.getModelIdentifier().isBlank()) {
                throw ApiException.badRequest(
                        "Every model configuration needs a model identifier.");
            }
            if (configuration.getDisplayName() == null
                    || configuration.getDisplayName().isBlank()) {
                configuration.setDisplayName(configuration.getModelIdentifier());
            }
            String key = provider.toLowerCase(Locale.ROOT) + "/"
                    + configuration.getModelIdentifier().toLowerCase(Locale.ROOT);
            if (seen.contains(key)) {
                throw ApiException.badRequest(
                        "Duplicate model configuration: " + provider + "/"
                                + configuration.getModelIdentifier());
            }
            seen.add(key);
        }
    }
}
