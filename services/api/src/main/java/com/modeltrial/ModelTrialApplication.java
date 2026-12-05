package com.modeltrial;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableAsync;

/**
 * ModelTrial API entry point.
 *
 * <p>ModelTrial compares AI coding models by running the same task against isolated
 * Git worktrees and collecting real execution evidence (logs, diffs, test and build
 * results).</p>
 */
@SpringBootApplication
@ConfigurationPropertiesScan
@EnableAsync
public class ModelTrialApplication {

    public static void main(String[] args) {
        SpringApplication.run(ModelTrialApplication.class, args);
    }
}
