package com.modeltrial.experiment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.modeltrial.api.ApiException;
import com.modeltrial.domain.Experiment;
import com.modeltrial.domain.ExperimentStatus;
import com.modeltrial.domain.ModelConfiguration;
import com.modeltrial.repository.ExperimentRepository;
import com.modeltrial.repository.ModelRunRepository;

/**
 * Update and delete semantics for model configurations.
 *
 * <p>These are the assertions that keep a save from rewriting rows that runs
 * already point at. {@code model_configurations} is unique on
 * {@code (experiment_id, provider, model_identifier)} and
 * {@code model_runs.model_configuration_id} is {@code NOT NULL ... ON DELETE
 * CASCADE}, so "clear the collection and re-add what was submitted" both trips
 * the unique constraint and destroys run history. The delete path has the same
 * hazard from the other direction, so it is asserted here too.</p>
 */
@ExtendWith(MockitoExtension.class)
class ExperimentServiceTest {

    @Mock
    private ExperimentRepository experimentRepository;

    @Mock
    private ModelRunRepository modelRunRepository;

    @Mock
    private RepositoryValidator repositoryValidator;

    private ExperimentService service;

    private Experiment existing;

    @BeforeEach
    void setUp() {
        service = new ExperimentService(experimentRepository, modelRunRepository,
                repositoryValidator);

        existing = new Experiment();
        existing.setId(7L);
        existing.setName("Update me");
        existing.setTaskTitle("Task");
        existing.setTaskDescription("Description");
        existing.setRepositoryPath("/repos/fixture");
        existing.setBaseBranch("main");
        existing.addModelConfiguration(configuration(11L, "manual", "human-baseline", "Baseline"));
        existing.addModelConfiguration(configuration(12L, "openai-compatible", "gpt-4o-mini", "Mini"));

        when(experimentRepository.findWithConfigurations(7L)).thenReturn(Optional.of(existing));
        // lenient: the duplicate-configuration case refuses before it ever saves.
        lenient().when(experimentRepository.save(any(Experiment.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
    }

    @Test
    @DisplayName("re-saving unchanged configurations keeps the existing rows")
    void updateRetainsUnchangedConfigurations() {
        Experiment incoming = request("Update me", "Task", "Description",
                configuration(null, "manual", "human-baseline", "Renamed baseline"),
                configuration(null, "openai-compatible", "gpt-4o-mini", "Mini"));

        Experiment saved = service.update(7L, incoming);

        // Same two instances, same ids: nothing was dropped and re-created, so
        // nothing that references them can be cascaded away.
        assertThat(saved.getModelConfigurations()).hasSize(2);
        assertThat(saved.getModelConfigurations())
                .extracting(ModelConfiguration::getId)
                .containsExactly(11L, 12L);
        assertThat(saved.getModelConfigurations().get(0).getDisplayName())
                .isEqualTo("Renamed baseline");
        // A transient replacement would have come back with no id at all.
        assertThat(saved.getModelConfigurations().get(1).getId()).isEqualTo(12L);
    }

    @Test
    @DisplayName("a configuration dropped from the request is removed, not duplicated")
    void updateRemovesConfigurationDroppedFromRequest() {
        Experiment incoming = request("Update me", "Task", "Description",
                configuration(null, "manual", "human-baseline", "Baseline"));

        Experiment saved = service.update(7L, incoming);

        assertThat(saved.getModelConfigurations()).hasSize(1);
        assertThat(saved.getModelConfigurations().get(0).getId()).isEqualTo(11L);
        assertThat(saved.getModelConfigurations().get(0).getModelIdentifier())
                .isEqualTo("human-baseline");
    }

    @Test
    @DisplayName("a genuinely new configuration is added alongside the retained ones")
    void updateAddsNewConfiguration() {
        Experiment incoming = request("Update me", "Task", "Description",
                configuration(null, "manual", "human-baseline", "Baseline"),
                configuration(null, "openai-compatible", "gpt-4o-mini", "Mini"),
                configuration(null, "opencode", "claude-sonnet", "Sonnet"));

        Experiment saved = service.update(7L, incoming);

        assertThat(saved.getModelConfigurations()).hasSize(3);
        assertThat(saved.getModelConfigurations().get(0).getId()).isEqualTo(11L);
        assertThat(saved.getModelConfigurations().get(1).getId()).isEqualTo(12L);
        assertThat(saved.getModelConfigurations().get(2).getId()).isNull();
        assertThat(saved.getModelConfigurations().get(2).getExperiment()).isSameAs(saved);
    }

    @Test
    @DisplayName("the same model submitted twice is refused before anything is written")
    void updateRejectsDuplicateConfigurations() {
        Experiment incoming = request("Update me", "Task", "Description",
                configuration(null, "manual", "human-baseline", "A"),
                configuration(null, "MANUAL", "Human-Baseline", "B"));

        assertThatThrownBy(() -> service.update(7L, incoming))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("Duplicate model configuration");
    }

    @Test
    @DisplayName("deleting an experiment removes its runs before the experiment itself")
    void deleteRemovesRunsBeforeTheExperiment() {
        service.delete(7L);

        // Ordering is the point: runs hold model_configuration_id NOT NULL, so
        // removing the configuration first makes Hibernate try to null it out.
        InOrder order = inOrder(modelRunRepository, experimentRepository);
        order.verify(modelRunRepository).deleteByExperimentId(7L);
        order.verify(experimentRepository).delete(existing);
    }

    @Test
    @DisplayName("a running experiment cannot be deleted out from under its runs")
    void deleteRefusesRunningExperiment() {
        existing.setStatus(ExperimentStatus.RUNNING);

        assertThatThrownBy(() -> service.delete(7L))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("Cancel the running experiment");

        verify(modelRunRepository, never()).deleteByExperimentId(anyLong());
        verify(experimentRepository, never()).delete(any(Experiment.class));
    }

    private Experiment request(String name, String title, String description,
                               ModelConfiguration... configurations) {
        Experiment incoming = new Experiment();
        incoming.setName(name);
        incoming.setTaskTitle(title);
        incoming.setTaskDescription(description);
        incoming.setRepositoryPath("/repos/fixture");
        incoming.setBaseBranch("main");
        incoming.setExecutionConsent(true);
        for (ModelConfiguration configuration : configurations) {
            incoming.addModelConfiguration(configuration);
        }
        return incoming;
    }

    private ModelConfiguration configuration(Long id, String provider,
                                             String modelIdentifier, String displayName) {
        ModelConfiguration configuration = new ModelConfiguration();
        configuration.setId(id);
        configuration.setProvider(provider);
        configuration.setModelIdentifier(modelIdentifier);
        configuration.setDisplayName(displayName);
        return configuration;
    }
}
