package com.modeltrial.repository;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

import com.modeltrial.domain.ModelConfiguration;

public interface ModelConfigurationRepository extends JpaRepository<ModelConfiguration, Long> {

    List<ModelConfiguration> findByExperimentIdOrderByIdAsc(Long experimentId);

    long countByExperimentId(Long experimentId);

    void deleteByExperimentId(Long experimentId);
}
