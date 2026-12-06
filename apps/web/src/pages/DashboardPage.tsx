import { Link } from 'react-router-dom';

import { getDashboardStats } from '../api/endpoints';
import { formatDuration, formatPercent, formatDateTime } from '../format';
import { useAsync } from '../useAsync';
import {
  Button,
  Card,
  EmptyState,
  ErrorState,
  Loading,
  Stat,
  StatusBadge,
} from '../components/ui';

/**
 * Dashboard: headline numbers computed by the server from persisted data
 * only — the client never aggregates raw runs itself, so the figures here and
 * in a report always agree.
 */
export function DashboardPage() {
  const { data, error, loading, reload } = useAsync(
    (signal) => getDashboardStats(signal),
    [],
  );

  return (
    <>
      <header className="page-head">
        <div className="page-head-text">
          <h1>Dashboard</h1>
          <p className="page-subtitle">
            Evidence-based comparison of AI coding models. Every figure below is
            derived from completed runs, not from model self-reports.
          </p>
        </div>
        <div className="page-actions">
          <Button variant="secondary" onClick={reload} disabled={loading}>
            Refresh
          </Button>
          <Link className="btn btn-primary" to="/experiments/new">
            New experiment
          </Link>
        </div>
      </header>

      {loading && !data ? <Loading label="Loading statistics…" /> : null}
      {error ? <ErrorState error={error} onRetry={reload} /> : null}

      {data ? (
        <>
          <div className="grid grid-stats mb-4">
            <Stat
              label="Experiments"
              value={data.totalExperiments}
              hint={`${data.completedExperiments} completed · ${data.runningExperiments} running`}
            />
            <Stat
              label="Runs"
              value={data.totalRuns}
              hint={`${data.successfulRuns} succeeded · ${data.failedRuns} failed`}
            />
            <Stat
              label="Avg. test pass rate"
              value={
                data.averageTestPassRate === null ||
                data.averageTestPassRate === undefined
                  ? '—'
                  : formatPercent(data.averageTestPassRate)
              }
              hint={`across ${data.testPassRateSampleSize} run(s) with parsed test output`}
              tone={
                data.averageTestPassRate !== null &&
                data.averageTestPassRate !== undefined
                  ? data.averageTestPassRate >= 0.9
                    ? 'ok'
                    : data.averageTestPassRate >= 0.6
                      ? 'warn'
                      : 'bad'
                  : undefined
              }
            />
            <Stat
              label="Avg. run duration"
              value={formatDuration(data.averageDurationMs)}
              hint={`across ${data.durationSampleSize} completed run(s)`}
            />
          </div>

          <div className="grid grid-2">
            <Card title="Recent experiments">
              {data.recentExperiments.length === 0 ? (
                <EmptyState
                  title="No experiments yet"
                  description="Create an experiment to benchmark models on a real repository task."
                  action={
                    <Link className="btn btn-primary" to="/experiments/new">
                      Create the first experiment
                    </Link>
                  }
                />
              ) : (
                <div className="table-wrap">
                  <table>
                    <thead>
                      <tr>
                        <th>Experiment</th>
                        <th>Status</th>
                        <th className="numeric">Runs</th>
                        <th>Updated</th>
                      </tr>
                    </thead>
                    <tbody>
                      {data.recentExperiments.map((experiment) => (
                        <tr key={experiment.id}>
                          <td>
                            <Link
                              className="cell-strong"
                              to={`/experiments/${experiment.id}`}
                            >
                              {experiment.name}
                            </Link>
                            {experiment.taskTitle ? (
                              <span className="cell-sub">{experiment.taskTitle}</span>
                            ) : null}
                          </td>
                          <td>
                            <StatusBadge
                              status={experiment.status}
                              kind="experiment"
                            />
                          </td>
                          <td className="numeric">{experiment.runCount}</td>
                          <td className="muted small">
                            {formatDateTime(experiment.updatedAt)}
                          </td>
                        </tr>
                      ))}
                    </tbody>
                  </table>
                </div>
              )}
            </Card>

            <Card title="Latest run results">
              {data.latestResults.length === 0 ? (
                <EmptyState
                  title="No completed runs"
                  description="Launch runs from an experiment to see per-model results here."
                />
              ) : (
                <div className="table-wrap">
                  <table>
                    <thead>
                      <tr>
                        <th>Model</th>
                        <th>Status</th>
                        <th className="numeric">Pass rate</th>
                        <th className="numeric">Duration</th>
                      </tr>
                    </thead>
                    <tbody>
                      {data.latestResults.map((result) => (
                        <tr key={result.runId}>
                          <td>
                            <Link className="cell-strong" to={`/runs/${result.runId}`}>
                              {result.displayName}
                            </Link>
                            <span className="cell-sub">{result.experimentName}</span>
                          </td>
                          <td>
                            <StatusBadge status={result.status} />
                          </td>
                          <td className="numeric">
                            {result.testPassRate === null ||
                            result.testPassRate === undefined
                              ? '—'
                              : formatPercent(result.testPassRate)}
                          </td>
                          <td className="numeric">{formatDuration(result.durationMs)}</td>
                        </tr>
                      ))}
                    </tbody>
                  </table>
                </div>
              )}
            </Card>
          </div>

          <Card title="Most used models" className="mt-4">
            {data.topModels.length === 0 ? (
              <EmptyState title="No model usage recorded yet" />
            ) : (
              <div className="pill-list">
                {data.topModels.map((model) => (
                  <span className="pill" key={`${model.provider}/${model.modelIdentifier}`}>
                    {model.displayName} · {model.runCount} run
                    {model.runCount === 1 ? '' : 's'}
                  </span>
                ))}
              </div>
            )}
          </Card>
        </>
      ) : null}
    </>
  );
}
