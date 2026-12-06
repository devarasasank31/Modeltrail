import { useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';

import { ApiError } from '../api/client';
import { createExperiment, listProviders } from '../api/endpoints';
import type { ExperimentRequest, ModelConfigurationRequest } from '../api/types';
import { useAsync } from '../useAsync';
import {
  Button,
  Card,
  ErrorState,
  Field,
  Loading,
  Notice,
  toMessage,
} from '../components/ui';

interface DraftModel {
  key: number;
  provider: string;
  modelIdentifier: string;
  displayName: string;
}

const STEPS = ['Task', 'Validation', 'Models', 'Review'] as const;

const REPO_HINT =
  'Absolute path to a Git repository, as seen by the API server. It must be ' +
  'inside the allow-listed repository root (MODELTRIAL_ALLOWED_REPO_ROOTS). ' +
  'With Docker Compose that root is /repos, which maps to ./fixtures.';

const CONSENT_TEXT =
  'I understand ModelTrial will execute this repository’s build, test and lint ' +
  'commands — and any code the selected models write — on this machine, inside ' +
  'an isolated Git worktree.';

let nextKey = 1;

/**
 * Four-step creation wizard. Each step validates only its own fields, so the
 * user is never blocked by a later step they have not reached yet; the final
 * submit re-checks everything and surfaces the server's field errors inline.
 */
export function NewExperimentPage() {
  const navigate = useNavigate();
  const providers = useAsync((signal) => listProviders(signal), []);

  const [step, setStep] = useState(0);
  const [submitting, setSubmitting] = useState(false);
  const [submitError, setSubmitError] = useState<unknown>(null);
  const [fieldErrors, setFieldErrors] = useState<Record<string, string>>({});

  // Step 1 — task and repository
  const [name, setName] = useState('');
  const [taskTitle, setTaskTitle] = useState('');
  const [description, setDescription] = useState('');
  const [taskDescription, setTaskDescription] = useState('');
  const [repositoryPath, setRepositoryPath] = useState('/repos/sample-repo');
  const [baseBranch, setBaseBranch] = useState('HEAD');
  const [baseCommit, setBaseCommit] = useState('');

  // Step 2 — validation commands and limits
  const [testCommand, setTestCommand] = useState('node test/run-tests.js');
  const [buildCommand, setBuildCommand] = useState('node build.js');
  const [lintCommand, setLintCommand] = useState('node lint.js');
  const [customValidationCommand, setCustomValidationCommand] = useState('');
  const [maxExecutionTimeMs, setMaxExecutionTimeMs] = useState('900000');
  const [maxOutputBytes, setMaxOutputBytes] = useState('5242880');
  const [consent, setConsent] = useState(false);

  // Step 3 — models
  const [models, setModels] = useState<DraftModel[]>([
    { key: nextKey++, provider: 'manual', modelIdentifier: 'human-baseline', displayName: '' },
  ]);

  function errorFor(field: string): string | undefined {
    return fieldErrors[field];
  }

  function validateStep(index: number): boolean {
    const errors: Record<string, string> = {};

    if (index === 0) {
      if (!name.trim()) errors.name = 'Give the experiment a name.';
      if (!taskTitle.trim()) errors.taskTitle = 'Describe the task in one line.';
      if (!repositoryPath.trim()) {
        errors.repositoryPath = 'A repository path is required.';
      } else if (!repositoryPath.startsWith('/')) {
        errors.repositoryPath = 'Use an absolute path (it must start with a slash).';
      }
    }

    if (index === 1) {
      if (!testCommand.trim() && !customValidationCommand.trim()) {
        errors.testCommand =
          'Provide at least a test command or a custom validation command — a run with nothing to verify produces no evidence.';
      }
      const timeout = Number(maxExecutionTimeMs);
      if (!Number.isFinite(timeout) || timeout < 1000) {
        errors.maxExecutionTimeMs = 'Timeout must be at least 1000 ms.';
      }
      const output = Number(maxOutputBytes);
      if (!Number.isFinite(output) || output < 1024) {
        errors.maxOutputBytes = 'Output cap must be at least 1024 bytes.';
      }
      if (!consent) errors.executionConsent = 'Consent is required before code can run.';
    }

    if (index === 2) {
      if (models.length === 0) {
        errors.models = 'Add at least one model to compare.';
      }
      models.forEach((model, i) => {
        if (!model.provider.trim()) errors[`model.${i}.provider`] = 'Choose a provider.';
        if (!model.modelIdentifier.trim()) {
          errors[`model.${i}.modelIdentifier`] = 'Model identifier is required.';
        }
      });
    }

    setFieldErrors(errors);
    return Object.keys(errors).length === 0;
  }

  function next() {
    if (validateStep(step)) setStep((s) => Math.min(STEPS.length - 1, s + 1));
  }

  function back() {
    setFieldErrors({});
    setStep((s) => Math.max(0, s - 1));
  }

  function updateModel(key: number, patch: Partial<DraftModel>) {
    setModels((current) =>
      current.map((model) => (model.key === key ? { ...model, ...patch } : model)),
    );
  }

  function addModel() {
    const provider = providers.data?.[0]?.provider ?? 'manual';
    setModels((current) => [
      ...current,
      { key: nextKey++, provider, modelIdentifier: '', displayName: '' },
    ]);
  }

  function removeModel(key: number) {
    setModels((current) => current.filter((model) => model.key !== key));
  }

  async function submit() {
    // Re-validate every step: back-navigation must not bypass a fix.
    for (let i = 0; i < STEPS.length; i++) {
      if (!validateStep(i)) {
        setStep(i);
        return;
      }
    }

    const payload: ExperimentRequest = {
      name: name.trim(),
      description: description.trim() || null,
      taskTitle: taskTitle.trim(),
      taskDescription: taskDescription.trim() || null,
      repositoryPath: repositoryPath.trim(),
      baseBranch: baseBranch.trim() || 'HEAD',
      baseCommit: baseCommit.trim() || null,
      testCommand: testCommand.trim() || null,
      buildCommand: buildCommand.trim() || null,
      lintCommand: lintCommand.trim() || null,
      customValidationCommand: customValidationCommand.trim() || null,
      maxExecutionTimeMs: Number(maxExecutionTimeMs),
      maxOutputBytes: Number(maxOutputBytes),
      executionConsent: consent,
      modelConfigurations: models.map(
        (model): ModelConfigurationRequest => ({
          provider: model.provider.trim(),
          modelIdentifier: model.modelIdentifier.trim(),
          displayName: model.displayName.trim() || model.modelIdentifier.trim(),
        }),
      ),
    };

    setSubmitting(true);
    setSubmitError(null);
    setFieldErrors({});
    try {
      const created = await createExperiment(payload);
      navigate(`/experiments/${created.id}`);
    } catch (cause) {
      setSubmitError(cause);
      if (cause instanceof ApiError) {
        const mapped: Record<string, string> = {};
        for (const field of cause.fieldErrors) mapped[field.field] = field.message;
        // Server-side messages use the record's field names; map the ones the
        // wizard owns back onto its inputs so the error appears in context.
        if (cause.fieldErrors.length === 0 && cause.message) {
          mapped._form = cause.message;
        }
        setFieldErrors(mapped);
      }
    } finally {
      setSubmitting(false);
    }
  }

  return (
    <>
      <header className="page-head">
        <div className="page-head-text">
          <h1>New experiment</h1>
          <p className="page-subtitle">
            Pin a repository, a task and a set of models. ModelTrial will run each
            model in an isolated worktree and record only evidence it can verify.
          </p>
        </div>
        <div className="page-actions">
          <Link className="btn btn-ghost" to="/experiments">
            Cancel
          </Link>
        </div>
      </header>

      <div className="steps" aria-label="Progress">
        {STEPS.map((label, index) => (
          <span
            key={label}
            className={`step${index === step ? ' active' : index < step ? ' done' : ''}`}
          >
            <span className="step-index">{index + 1}</span>
            {label}
          </span>
        ))}
      </div>

      {submitError ? (
        <div className="mb-4">
          <ErrorState error={submitError} />
        </div>
      ) : null}
      {fieldErrors._form ? (
        <Notice tone="bad">{fieldErrors._form}</Notice>
      ) : null}

      <Card>
        {step === 0 ? (
          <>
            <Field
              label="Experiment name"
              htmlFor="name"
              required
              error={errorFor('name')}
              hint="Shown throughout the UI and in exported reports."
            >
              <input
                id="name"
                type="text"
                value={name}
                onChange={(e) => setName(e.target.value)}
                placeholder="Fix calculator rounding"
              />
            </Field>

            <Field
              label="Task (one line)"
              htmlFor="taskTitle"
              required
              error={errorFor('taskTitle')}
            >
              <input
                id="taskTitle"
                type="text"
                value={taskTitle}
                onChange={(e) => setTaskTitle(e.target.value)}
                placeholder="Make add() round to two decimal places"
              />
            </Field>

            <Field label="Description" htmlFor="description" error={errorFor('description')}>
              <input
                id="description"
                type="text"
                value={description}
                onChange={(e) => setDescription(e.target.value)}
                placeholder="Optional context for collaborators"
              />
            </Field>

            <Field
              label="Task instructions"
              htmlFor="taskDescription"
              error={errorFor('taskDescription')}
              hint="What each model is told to do. Plain language works best."
            >
              <textarea
                id="taskDescription"
                value={taskDescription}
                onChange={(e) => setTaskDescription(e.target.value)}
                placeholder={'The test suite fails. Fix the implementation without changing the tests.'}
              />
            </Field>

            <Field
              label="Repository path"
              htmlFor="repositoryPath"
              required
              error={errorFor('repositoryPath')}
              hint={REPO_HINT}
            >
              <input
                id="repositoryPath"
                type="text"
                value={repositoryPath}
                onChange={(e) => setRepositoryPath(e.target.value)}
                className="mono"
              />
            </Field>

            <div className="grid grid-2">
              <Field
                label="Base branch"
                htmlFor="baseBranch"
                error={errorFor('baseBranch')}
                hint="Leave as HEAD to use the repository's current HEAD."
              >
                <input
                  id="baseBranch"
                  type="text"
                  value={baseBranch}
                  onChange={(e) => setBaseBranch(e.target.value)}
                  className="mono"
                />
              </Field>
              <Field
                label="Base commit"
                htmlFor="baseCommit"
                error={errorFor('baseCommit')}
                hint="Optional. Pin an exact commit so every model starts from identical code."
              >
                <input
                  id="baseCommit"
                  type="text"
                  value={baseCommit}
                  onChange={(e) => setBaseCommit(e.target.value)}
                  className="mono"
                  placeholder="abc1234…"
                />
              </Field>
            </div>
          </>
        ) : null}

        {step === 1 ? (
          <>
            <p className="muted small mb-4">
              These commands run inside each model's worktree after the model
              finishes. They are the evidence a score is built from, so they must
              be deterministic — no network access, no flaky tests.
            </p>

            <Field
              label="Test command"
              htmlFor="testCommand"
              error={errorFor('testCommand')}
              hint="Exit code 0 means all tests passed. JUnit XML, Maven, Gradle and Jest output are parsed automatically."
            >
              <input
                id="testCommand"
                type="text"
                value={testCommand}
                onChange={(e) => setTestCommand(e.target.value)}
                className="mono"
              />
            </Field>

            <Field label="Build command" htmlFor="buildCommand" error={errorFor('buildCommand')}>
              <input
                id="buildCommand"
                type="text"
                value={buildCommand}
                onChange={(e) => setBuildCommand(e.target.value)}
                className="mono"
                placeholder="Leave empty to skip"
              />
            </Field>

            <Field label="Lint command" htmlFor="lintCommand" error={errorFor('lintCommand')}>
              <input
                id="lintCommand"
                type="text"
                value={lintCommand}
                onChange={(e) => setLintCommand(e.target.value)}
                className="mono"
                placeholder="Leave empty to skip"
              />
            </Field>

            <Field
              label="Custom validation command"
              htmlFor="customValidation"
              error={errorFor('customValidationCommand')}
              hint="Optional extra check, run after the test command."
            >
              <input
                id="customValidation"
                type="text"
                value={customValidationCommand}
                onChange={(e) => setCustomValidationCommand(e.target.value)}
                className="mono"
                placeholder="Leave empty to skip"
              />
            </Field>

            <div className="grid grid-2">
              <Field
                label="Max execution time (ms)"
                htmlFor="timeout"
                error={errorFor('maxExecutionTimeMs')}
              >
                <input
                  id="timeout"
                  type="number"
                  min={1000}
                  step={1000}
                  value={maxExecutionTimeMs}
                  onChange={(e) => setMaxExecutionTimeMs(e.target.value)}
                />
              </Field>
              <Field
                label="Max captured output (bytes)"
                htmlFor="output"
                error={errorFor('maxOutputBytes')}
              >
                <input
                  id="output"
                  type="number"
                  min={1024}
                  step={1024}
                  value={maxOutputBytes}
                  onChange={(e) => setMaxOutputBytes(e.target.value)}
                />
              </Field>
            </div>

            <label className="checkbox">
              <input
                type="checkbox"
                checked={consent}
                onChange={(e) => setConsent(e.target.checked)}
              />
              <span className="checkbox-text">{CONSENT_TEXT}</span>
            </label>
            {errorFor('executionConsent') ? (
              <p className="field-message" role="alert">
                {errorFor('executionConsent')}
              </p>
            ) : null}
          </>
        ) : null}

        {step === 2 ? (
          <>
            {providers.loading ? <Loading label="Loading providers…" /> : null}
            {providers.error ? <ErrorState error={providers.error} onRetry={providers.reload} /> : null}

            <div className="row spread mb-4">
              <p className="muted small" style={{ maxWidth: '60ch' }}>
                Each row becomes one run. The manual provider records a human
                baseline; automated providers drive a local agent CLI.
              </p>
              <Button variant="secondary" onClick={addModel}>
                Add model
              </Button>
            </div>

            {errorFor('models') ? (
              <p className="field-message mb-4" role="alert">
                {errorFor('models')}
              </p>
            ) : null}

            {models.map((model, index) => (
              <div className="model-row" key={model.key}>
                <Field
                  label="Provider"
                  htmlFor={`provider-${model.key}`}
                  error={errorFor(`model.${index}.provider`)}
                >
                  <select
                    id={`provider-${model.key}`}
                    value={model.provider}
                    onChange={(e) => updateModel(model.key, { provider: e.target.value })}
                  >
                    {(providers.data ?? [{ provider: 'manual', displayName: 'Manual' }]).map(
                      (provider) => (
                        <option key={provider.provider} value={provider.provider}>
                          {provider.displayName}
                        </option>
                      ),
                    )}
                  </select>
                </Field>

                <Field
                  label="Model identifier"
                  htmlFor={`model-${model.key}`}
                  error={errorFor(`model.${index}.modelIdentifier`)}
                >
                  <input
                    id={`model-${model.key}`}
                    type="text"
                    value={model.modelIdentifier}
                    onChange={(e) => updateModel(model.key, { modelIdentifier: e.target.value })}
                    className="mono"
                    placeholder="provider/model-id"
                  />
                </Field>

                <Field
                  label="Display name"
                  htmlFor={`display-${model.key}`}
                  hint="Optional"
                >
                  <input
                    id={`display-${model.key}`}
                    type="text"
                    value={model.displayName}
                    onChange={(e) => updateModel(model.key, { displayName: e.target.value })}
                    placeholder="Shown in tables"
                  />
                </Field>

                <Button
                  variant="ghost"
                  onClick={() => removeModel(model.key)}
                  disabled={models.length === 1}
                  title={models.length === 1 ? 'At least one model is required' : 'Remove'}
                >
                  Remove
                </Button>
              </div>
            ))}
          </>
        ) : null}

        {step === 3 ? (
          <>
            <dl className="review-list">
              <dt>Name</dt>
              <dd>{name || <span className="muted">—</span>}</dd>

              <dt>Task</dt>
              <dd>{taskTitle || <span className="muted">—</span>}</dd>

              <dt>Repository</dt>
              <dd className="mono">{repositoryPath}</dd>

              <dt>Base</dt>
              <dd className="mono">
                {baseCommit ? `${baseBranch} @ ${baseCommit}` : baseBranch}
              </dd>

              <dt>Test command</dt>
              <dd className="mono">{testCommand || customValidationCommand || '—'}</dd>

              <dt>Build / lint</dt>
              <dd className="mono">
                {[buildCommand, lintCommand].filter(Boolean).join(' · ') || '—'}
              </dd>

              <dt>Limits</dt>
              <dd>
                {Number(maxExecutionTimeMs).toLocaleString()} ms ·{' '}
                {Number(maxOutputBytes).toLocaleString()} bytes of output
              </dd>

              <dt>Models</dt>
              <dd>
                <div className="pill-list">
                  {models.map((model) => (
                    <span className="pill" key={model.key}>
                      {model.displayName || model.modelIdentifier || 'unnamed'}{' '}
                      <span className="muted">({model.provider})</span>
                    </span>
                  ))}
                </div>
              </dd>

              {taskDescription ? (
                <>
                  <dt>Instructions</dt>
                  <dd style={{ whiteSpace: 'pre-wrap' }}>{taskDescription}</dd>
                </>
              ) : null}
            </dl>

            <Notice tone="warn">
              Launching runs executes code on the server. ModelTrial isolates each
              run in a detached Git worktree and never modifies the source
              repository, but only point it at repositories you are willing to
              execute.
            </Notice>
          </>
        ) : null}

        <div className="form-actions">
          <Button variant="ghost" onClick={back} disabled={step === 0 || submitting}>
            Back
          </Button>
          <div className="row" style={{ gap: '8px' }}>
            {step < STEPS.length - 1 ? (
              <Button variant="primary" onClick={next}>
                Continue
              </Button>
            ) : (
              <Button variant="primary" onClick={submit} busy={submitting}>
                {submitting ? 'Creating…' : 'Create experiment'}
              </Button>
            )}
          </div>
        </div>
      </Card>

      {submitError instanceof ApiError && submitError.fieldErrors.length > 0 ? (
        <p className="muted small mt-4">{toMessage(submitError)}</p>
      ) : null}
    </>
  );
}
