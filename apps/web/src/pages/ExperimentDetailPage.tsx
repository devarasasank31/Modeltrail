import { useState } from 'react';
import { Link, useNavigate, useParams } from 'react-router-dom';

import {
  deleteExperiment,
  downloadReportJson,
  downloadReportMarkdown,
  duplicateExperiment,
  getComparison,
  getExperiment,
  getReport,
  launchRuns,
  listRuns,
} from '../api/endpoints';
import type { ComparisonResult, ExperimentResponse, Report, RunDetail } from '../api/types';
import { formatDateTime, formatDuration, formatPercent, shortHash } from '../format';
import { useAsync } from '../useAsync';
import {
  BackLink,
  Button,
  Card,
  EmptyState,
  ErrorState,
  Loading,
  Notice,
  Stat,
  StatusBadge,
} from '../components/ui';
import { ComparisonView } from './ComparisonView';

type Tab = 'runs' | 'comparison' | 'report';

/**
 * Single experiment: configuration, its runs, the side-by-side comparison and
 * the exported report. Each tab loads its own data so opening the page does not
 * wait on the heaviest query (the report embeds the comparison).
 */
export function ExperimentDetailPage() {
  const params = useParams();
  const navigate = useNavigate();
  const id = Number(params.id);

  const [tab, setTab] = useState<Tab>('runs');
  const [actionError, setActionError] = useState<unknown>(null);
  const [busy, setBusy] = useState<'launch' | 'duplicate' | 'delete' | null>(null);

  const experiment = useAsync((signal) => getExperiment(id, signal), [id]);
  const runs = useAsync((signal) => listRuns(id, signal), [id, experiment.data?.updatedAt]);

  const comparison = useAsync<ComparisonResult>(
    (signal) => getComparison(id, undefined, signal),
    [id, tab === 'comparison', runs.data?.length],
    );

  const report = useAsync<Report>(
    (signal) => getReport(id, signal),
    [id, tab === 'report'],
  );

  if (experiment.loading && !experiment.data) {
    return <Loading label="Loading experiment…" />;
  }
  if (experiment.error) {
    return <ErrorState error={experiment.error} onRetry={experiment.reload} />;
  }
  const data: ExperimentResponse | null = experiment.data;
  if (!data) return null;

  async function runAction(kind: 'launch' | 'duplicate' | 'delete') {
    setActionError(null);
    setBusy(kind);
    try {
      if (kind === 'launch') {
        await launchRuns(id);
        runs.reload();
        setTab('runs');
      } else if (kind === 'duplicate') {
        const copy = await duplicateExperiment(id);
        navigate(`/experiments/${copy.id}`);
      } else {
        if (
          !window.confirm(
            'Delete this experiment and all of its runs? Logs, metrics and reports will be removed. This cannot be undone.',
          )
        ) {
          return;
        }
        await deleteExperiment(id);
        navigate('/experiments');
      }
    } catch (cause) {
      setActionError(cause);
    } finally {
      setBusy(null);
    }
  }

  const runList: RunDetail[] = runs.data ?? [];

  return (
    <>
      <BackLink to="/experiments">All experiments</BackLink>

      <header className="page-head">
        <div className="page-head-text">
          <div className="row" style={{ gap: '10px' }}>
            <h1>{data.name}</h1>
            <StatusBadge status={data.status} kind="experiment" />
          </div>
          <p className="page-subtitle">
            {data.taskTitle}
            {data.description ? ` — ${data.description}` : ''}
          </p>
        </div>
        <div className="page-actions">
          <Button
            variant="primary"
            onClick={() => runAction('launch')}
            busy={busy === 'launch'}
            disabled={busy !== null || data.modelConfigurations.length === 0}
            title={
              data.modelConfigurations.length === 0
                ? 'Add at least one model first'
                : 'Queue a run for every configured model'
            }
          >
            Launch runs
          </Button>
          <Button
            variant="secondary"
            onClick={() => runAction('duplicate')}
            busy={busy === 'duplicate'}
            disabled={busy !== null}
          >
            Duplicate
          </Button>
          <Button
            variant="danger"
            onClick={() => runAction('delete')}
            busy={busy === 'delete'}
            disabled={busy !== null}
          >
            Delete
          </Button>
        </div>
      </header>

      {actionError ? (
        <div className="mb-4">
          <ErrorState error={actionError} onRetry={() => setActionError(null)} />
        </div>
      ) : null}

      <div className="grid grid-stats mb-4">
        <Stat label="Models" value={data.modelConfigurations.length} />
        <Stat label="Runs" value={data.runCount} hint={`${runList.length} listed below`} />
        <Stat
          label="Completed"
          value={runList.filter((run) => run.status === 'COMPLETED').length}
          hint="runs that produced verified evidence"
        />
        <Stat label="Created" value={formatDateTime(data.createdAt)} />
      </div>

      <div className="tabs" role="tablist">
        <button
          type="button"
          role="tab"
          aria-selected={tab === 'runs'}
          className={`tab${tab === 'runs' ? ' active' : ''}`}
          onClick={() => setTab('runs')}
        >
          Runs
        </button>
        <button
          type="button"
          role="tab"
          aria-selected={tab === 'comparison'}
          className={`tab${tab === 'comparison' ? ' active' : ''}`}
          onClick={() => setTab('comparison')}
        >
          Comparison
        </button>
        <button
          type="button"
          role="tab"
          aria-selected={tab === 'report'}
          className={`tab${tab === 'report' ? ' active' : ''}`}
          onClick={() => setTab('report')}
        >
          Report
        </button>
      </div>

      {tab === 'runs' ? (
        <>
          <Card title="Configuration">
            <div className="kv">
              <div className="kv-item">
                <span className="kv-label">Repository</span>
                <span className="kv-value mono">{data.repositoryPath}</span>
              </div>
              <div className="kv-item">
                <span className="kv-label">Base</span>
                <span className="kv-value mono">
                  {data.baseCommit ? `${data.baseBranch} @ ${shortHash(data.baseCommit)}` : data.baseBranch}
                </span>
              </div>
              <div className="kv-item">
                <span className="kv-label">Test command</span>
                <span className="kv-value mono">{data.testCommand || '—'}</span>
              </div>
              <div className="kv-item">
                <span className="kv-label">Build command</span>
                <span className="kv-value mono">{data.buildCommand || '—'}</span>
              </div>
              <div className="kv-item">
                <span className="kv-label">Lint command</span>
                <span className="kv-value mono">{data.lintCommand || '—'}</span>
              </div>
              <div className="kv-item">
                <span className="kv-label">Limits</span>
                <span className="kv-value">
                  {data.maxExecutionTimeMs.toLocaleString()} ms ·{' '}
                  {data.maxOutputBytes.toLocaleString()} bytes
                </span>
              </div>
            </div>

            <div className="mt-4">
              <span className="kv-label">Configured models</span>
              <div className="pill-list" style={{ marginTop: '6px' }}>
                {data.modelConfigurations.map((configuration) => (
                  <span className="pill" key={configuration.id}>
                    {configuration.displayName}{' '}
                    <span className="muted">({configuration.provider})</span>
                  </span>
                ))}
              </div>
            </div>
          </Card>

          <Card title="Runs">
            {runs.loading && !runs.data ? <Loading label="Loading runs…" /> : null}
            {runs.error ? <ErrorState error={runs.error} onRetry={runs.reload} /> : null}
            {runs.data && runList.length === 0 ? (
              <EmptyState
                title="No runs yet"
                description="Launching runs creates one isolated worktree per model and executes the validation commands in each."
                action={
                  <Button
                    variant="primary"
                    onClick={() => runAction('launch')}
                    busy={busy === 'launch'}
                    disabled={data.modelConfigurations.length === 0}
                  >
                    Launch runs
                  </Button>
                }
              />
            ) : null}
            {runList.length > 0 ? (
              <div className="table-wrap">
                <table>
                  <thead>
                    <tr>
                      <th>Model</th>
                      <th>Status</th>
                      <th className="numeric">Attempt</th>
                      <th className="numeric">Pass rate</th>
                      <th className="numeric">Duration</th>
                      <th>Finished</th>
                    </tr>
                  </thead>
                  <tbody>
                    {runList.map((run) => (
                      <tr key={run.id}>
                        <td>
                          <Link className="cell-strong" to={`/runs/${run.id}`}>
                            {run.displayName}
                          </Link>
                          <span className="cell-sub">{run.provider}</span>
                        </td>
                        <td>
                          <StatusBadge status={run.status} />
                          {run.statusDetail ? (
                            <span className="cell-sub">{run.statusDetail}</span>
                          ) : null}
                        </td>
                        <td className="numeric">{run.attempt}</td>
                        <td className="numeric">
                          {run.tests?.passRate === null ||
                          run.tests?.passRate === undefined
                            ? '—'
                            : formatPercent(run.tests.passRate)}
                        </td>
                        <td className="numeric">{formatDuration(run.durationMs)}</td>
                        <td className="muted small">
                          {formatDateTime(run.completedAt ?? run.startedAt)}
                        </td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            ) : null}
          </Card>
        </>
      ) : null}

      {tab === 'comparison' ? (
        <Card>
          {comparison.loading && !comparison.data ? (
            <Loading label="Computing comparison…" />
          ) : null}
          {comparison.error ? (
            <ErrorState error={comparison.error} onRetry={comparison.reload} />
          ) : null}
          {comparison.data ? (
            <ComparisonView result={comparison.data} />
          ) : null}
          {!comparison.loading && !comparison.error && comparison.data === null ? (
            <EmptyState title="No comparison available" />
          ) : null}
        </Card>
      ) : null}

      {tab === 'report' ? (
        <>
          <div className="row spread mb-4">
            <p className="muted small" style={{ maxWidth: '60ch' }}>
              The report embeds the comparison, per-run evidence and an explicit
              list of anything that could not be measured.
            </p>
            <div className="row" style={{ gap: '8px' }}>
              <Button
                variant="secondary"
                onClick={() =>
                  downloadReportMarkdown(id, `experiment-${id}-report.md`).catch((cause) =>
                    setActionError(cause),
                  )
                }
              >
                Download Markdown
              </Button>
              <Button
                variant="secondary"
                onClick={() =>
                  downloadReportJson(id, `experiment-${id}-report.json`).catch((cause) =>
                    setActionError(cause),
                  )
                }
              >
                Download JSON
              </Button>
            </div>
          </div>

          <Card>
            {report.loading && !report.data ? <Loading label="Building report…" /> : null}
            {report.error ? <ErrorState error={report.error} onRetry={report.reload} /> : null}
            {report.data ? <ReportView report={report.data} /> : null}
          </Card>
        </>
      ) : null}
    </>
  );
}

function ReportView({ report }: { report: Report }) {
  return (
    <>
      <div className="grid grid-stats mb-4">
        <Stat
          label="Models compared"
          value={report.runs.length}
          hint={report.experiment.models.join(', ') || '—'}
        />
        <Stat
          label="Generated"
          value={formatDateTime(report.generatedAt)}
        />
        <Stat
          label="Winner declared"
          value={report.comparison.verdict.declared ? 'Yes' : 'No'}
          tone={report.comparison.verdict.declared ? 'ok' : 'muted'}
        />
      </div>

      <dl className="review-list">
        <dt>Repository</dt>
        <dd>{report.experiment.repositoryName}</dd>
        <dt>Base</dt>
        <dd className="mono">
          {report.experiment.baseBranch}
          {report.experiment.baseCommit ? ` @ ${shortHash(report.experiment.baseCommit)}` : ''}
        </dd>
        <dt>Test command</dt>
        <dd className="mono">{report.experiment.testCommand || '—'}</dd>
        <dt>Build command</dt>
        <dd className="mono">{report.experiment.buildCommand || '—'}</dd>
        <dt>Lint command</dt>
        <dd className="mono">{report.experiment.lintCommand || '—'}</dd>
      </dl>

      {report.runs.length === 0 ? (
        <EmptyState title="No runs to report on yet" />
      ) : (
        <div className="table-wrap mt-4">
          <table>
            <thead>
              <tr>
                <th>Model</th>
                <th>Status</th>
                <th className="numeric">Tests</th>
                <th className="numeric">Pass rate</th>
                <th className="numeric">Duration</th>
              </tr>
            </thead>
            <tbody>
              {report.runs.map((run) => (
                <tr key={run.runId}>
                  <td>
                    <Link className="cell-strong" to={`/runs/${run.runId}`}>
                      {run.displayName}
                    </Link>
                  </td>
                  <td>
                    <StatusBadge status={run.status} />
                  </td>
                  <td className="numeric">
                    {run.tests?.passed ?? '—'}/{run.tests?.total ?? '—'}
                  </td>
                  <td className="numeric">
                    {run.tests?.passRate === null || run.tests?.passRate === undefined
                      ? '—'
                      : formatPercent(run.tests.passRate)}
                  </td>
                  <td className="numeric">{formatDuration(run.durationMs)}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}

      {report.limitations.length > 0 ? (
        <div className="mt-4">
          <Notice tone="warn">
            <strong>Reported limitations</strong>
            <ul className="limitations">
              {report.limitations.map((line) => (
                <li key={line}>{line}</li>
              ))}
            </ul>
          </Notice>
        </div>
      ) : null}

      {report.comparison && report.comparison.limitations.length > 0 ? (
        <p className="muted small mt-4">
          Comparison caveats: {report.comparison.limitations.join(' · ')}
        </p>
      ) : null}
    </>
  );
}
