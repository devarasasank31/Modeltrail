-- V1: core schema for ModelTrial.
--
-- Design notes:
--   * Large log payloads live in run_logs (one row per line) so dashboard queries
--     never touch them.
--   * Metrics carry an explicit availability column: unavailable values are NULL
--     with a reason, never a fabricated number.
--   * Secrets are not stored. model_configurations.configuration_reference holds
--     non-sensitive references only (e.g. the env var NAME holding an API key).

CREATE TABLE users (
    id            BIGSERIAL PRIMARY KEY,
    email         VARCHAR(320)  NOT NULL,
    password_hash VARCHAR(255)  NOT NULL,
    created_at    TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT uk_users_email UNIQUE (email)
);

CREATE TABLE experiments (
    id                        BIGSERIAL PRIMARY KEY,
    name                      VARCHAR(200)  NOT NULL,
    description               VARCHAR(2000),
    task_title                VARCHAR(300)  NOT NULL,
    task_description          TEXT          NOT NULL,
    repository_path           VARCHAR(1000) NOT NULL,
    base_branch               VARCHAR(255)  NOT NULL,
    base_commit               VARCHAR(64),
    status                    VARCHAR(20)   NOT NULL DEFAULT 'DRAFT',
    execution_consent         BOOLEAN       NOT NULL DEFAULT FALSE,
    test_command              VARCHAR(1000),
    build_command             VARCHAR(1000),
    lint_command              VARCHAR(1000),
    custom_validation_command VARCHAR(1000),
    max_execution_time_ms     BIGINT        NOT NULL DEFAULT 900000,
    max_output_bytes          BIGINT        NOT NULL DEFAULT 5242880,
    created_at                TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at                TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT uk_experiments_name UNIQUE (name),
    CONSTRAINT ck_experiments_status
        CHECK (status IN ('DRAFT','RUNNING','COMPLETED','FAILED','ARCHIVED'))
);

CREATE INDEX idx_experiments_status_created ON experiments (status, created_at);
CREATE INDEX idx_experiments_created_at ON experiments (created_at DESC);

CREATE TABLE model_configurations (
    id                      BIGSERIAL PRIMARY KEY,
    experiment_id           BIGINT        NOT NULL REFERENCES experiments (id) ON DELETE CASCADE,
    provider                VARCHAR(60)   NOT NULL,
    model_identifier        VARCHAR(255)  NOT NULL,
    display_name            VARCHAR(200)  NOT NULL,
    execution_timeout_ms    BIGINT,
    configuration_reference TEXT,
    created_at              TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT uk_model_config_experiment_model
        UNIQUE (experiment_id, provider, model_identifier)
);

CREATE INDEX idx_model_config_experiment ON model_configurations (experiment_id);

CREATE TABLE model_runs (
    id                      BIGSERIAL PRIMARY KEY,
    experiment_id           BIGINT       NOT NULL REFERENCES experiments (id) ON DELETE CASCADE,
    model_configuration_id  BIGINT       NOT NULL REFERENCES model_configurations (id) ON DELETE CASCADE,
    status                  VARCHAR(20)  NOT NULL DEFAULT 'PENDING',
    attempt                 INT          NOT NULL DEFAULT 1,
    worktree_path           VARCHAR(1000),
    baseline_commit         VARCHAR(64),
    result_commit           VARCHAR(64),
    queued_at               TIMESTAMPTZ,
    started_at              TIMESTAMPTZ,
    completed_at            TIMESTAMPTZ,
    duration_ms             BIGINT,
    exit_code               INT,
    error_message           TEXT,
    status_detail           VARCHAR(500),
    cancel_requested        BOOLEAN      NOT NULL DEFAULT FALSE,
    created_at              TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at              TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT uk_model_runs_config_attempt UNIQUE (model_configuration_id, attempt),
    CONSTRAINT ck_model_runs_status
        CHECK (status IN ('PENDING','QUEUED','PREPARING','RUNNING','VALIDATING',
                          'COMPLETED','FAILED','TIMED_OUT','CANCELLED'))
);

CREATE INDEX idx_model_runs_experiment_status ON model_runs (experiment_id, status);
CREATE INDEX idx_model_runs_status ON model_runs (status);

CREATE TABLE run_logs (
    id          BIGSERIAL PRIMARY KEY,
    run_id      BIGINT       NOT NULL REFERENCES model_runs (id) ON DELETE CASCADE,
    stream_type VARCHAR(20)  NOT NULL,
    message     TEXT         NOT NULL,
    seq         BIGINT       NOT NULL,
    timestamp   TIMESTAMPTZ  NOT NULL DEFAULT now(),
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT ck_run_logs_stream
        CHECK (stream_type IN ('SYSTEM','STDOUT','STDERR','VALIDATION_OUT','VALIDATION_ERR'))
);

CREATE INDEX idx_run_logs_run_seq ON run_logs (run_id, seq);

CREATE TABLE test_results (
    id                 BIGSERIAL PRIMARY KEY,
    run_id             BIGINT       NOT NULL UNIQUE REFERENCES model_runs (id) ON DELETE CASCADE,
    total_tests        INT,
    passed_tests       INT,
    failed_tests       INT,
    skipped_tests      INT,
    duration_ms        BIGINT,
    exit_code          INT,
    parser_status      VARCHAR(20)  NOT NULL DEFAULT 'NOT_RUN',
    parser_name        VARCHAR(60),
    raw_output         TEXT,
    raw_output_truncated BOOLEAN    NOT NULL DEFAULT FALSE,
    created_at         TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT ck_test_results_parser_status
        CHECK (parser_status IN ('PARSED','UNPARSED','NOT_CONFIGURED','NOT_RUN'))
);

CREATE INDEX idx_test_results_run ON test_results (run_id);

CREATE TABLE build_results (
    id                BIGSERIAL PRIMARY KEY,
    run_id            BIGINT       NOT NULL UNIQUE REFERENCES model_runs (id) ON DELETE CASCADE,
    success           BOOLEAN,
    duration_ms       BIGINT,
    exit_code         INT,
    command           VARCHAR(1000),
    output            TEXT,
    output_truncated  BOOLEAN      NOT NULL DEFAULT FALSE,
    lint_success      BOOLEAN,
    lint_duration_ms  BIGINT,
    lint_exit_code    INT,
    lint_findings     INT,
    lint_output       TEXT,
    created_at        TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE INDEX idx_build_results_run ON build_results (run_id);

CREATE TABLE code_changes (
    id          BIGSERIAL PRIMARY KEY,
    run_id      BIGINT       NOT NULL REFERENCES model_runs (id) ON DELETE CASCADE,
    file_path   VARCHAR(1000) NOT NULL,
    change_type VARCHAR(20)  NOT NULL,
    additions   INT          NOT NULL DEFAULT 0,
    deletions   INT          NOT NULL DEFAULT 0,
    category    VARCHAR(20)  NOT NULL DEFAULT 'OTHER',
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT uk_code_changes_run_path UNIQUE (run_id, file_path),
    CONSTRAINT ck_code_changes_type
        CHECK (change_type IN ('ADDED','REMOVED','MODIFIED','RENAMED'))
);

CREATE INDEX idx_code_changes_run ON code_changes (run_id);

CREATE TABLE benchmark_metrics (
    id                BIGSERIAL PRIMARY KEY,
    run_id            BIGINT        NOT NULL REFERENCES model_runs (id) ON DELETE CASCADE,
    metric_name       VARCHAR(80)   NOT NULL,
    metric_value      DOUBLE PRECISION,
    availability      VARCHAR(20)   NOT NULL DEFAULT 'AVAILABLE',
    evidence_source   VARCHAR(200),
    unavailable_reason VARCHAR(500),
    created_at        TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT uk_benchmark_metrics_run_name UNIQUE (run_id, metric_name),
    CONSTRAINT ck_benchmark_metrics_availability
        CHECK (availability IN ('AVAILABLE','UNAVAILABLE','NOT_APPLICABLE'))
);

CREATE INDEX idx_benchmark_metrics_run ON benchmark_metrics (run_id);
