import { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';

import { listExperiments } from '../api/endpoints';
import type { ExperimentSummary } from '../api/types';
import { formatDateTime, repoName } from '../format';
import { useAsync } from '../useAsync';
import {
  Button,
  Card,
  EmptyState,
  ErrorState,
  Loading,
  StatusBadge,
} from '../components/ui';

const STATUS_OPTIONS = [
  { value: '', label: 'Any status' },
  { value: 'DRAFT', label: 'Draft' },
  { value: 'RUNNING', label: 'Running' },
  { value: 'COMPLETED', label: 'Completed' },
  { value: 'FAILED', label: 'Failed' },
  { value: 'ARCHIVED', label: 'Archived' },
];

const PAGE_SIZE = 20;

/**
 * Experiment history with server-side search, status filtering and paging.
 * Filtering resets to page 0 — otherwise changing the filter would land the
 * user on a page that no longer exists.
 */
export function ExperimentsPage() {
  const [search, setSearch] = useState('');
  const [status, setStatus] = useState('');
  const [page, setPage] = useState(0);
  const [debouncedSearch, setDebouncedSearch] = useState('');

  // Debounce so typing does not fire a request per keystroke.
  useEffect(() => {
    const timer = window.setTimeout(() => setDebouncedSearch(search), 300);
    return () => window.clearTimeout(timer);
  }, [search]);

  useEffect(() => {
    setPage(0);
  }, [debouncedSearch, status]);

  const { data, error, loading, reload } = useAsync(
    (signal) =>
      listExperiments(
        { search: debouncedSearch || undefined, status: status || undefined, page, size: PAGE_SIZE },
        signal,
      ),
    [debouncedSearch, status, page],
  );

  const items: ExperimentSummary[] = data?.items ?? [];
  const meta = data?.page;
  const total = meta?.total ?? 0;
  const hasPrev = page > 0;
  const hasNext = meta ? meta.hasMore : false;

  return (
    <>
      <header className="page-head">
        <div className="page-head-text">
          <h1>Experiments</h1>
          <p className="page-subtitle">
            Every benchmark run ModelTrial has recorded, newest first.
          </p>
        </div>
        <div className="page-actions">
          <Link className="btn btn-primary" to="/experiments/new">
            New experiment
          </Link>
        </div>
      </header>

      <div className="toolbar">
        <input
          className="search"
          type="search"
          placeholder="Search by name or task…"
          value={search}
          onChange={(event) => setSearch(event.target.value)}
          aria-label="Search experiments"
        />
        <select
          value={status}
          onChange={(event) => setStatus(event.target.value)}
          aria-label="Filter by status"
          style={{ width: 'auto' }}
        >
          {STATUS_OPTIONS.map((option) => (
            <option key={option.value} value={option.value}>
              {option.label}
            </option>
          ))}
        </select>
        <Button variant="ghost" onClick={reload} disabled={loading}>
          Refresh
        </Button>
      </div>

      {loading && !data ? <Loading label="Loading experiments…" /> : null}
      {error ? <ErrorState error={error} onRetry={reload} /> : null}

      {data ? (
        <Card>
          {items.length === 0 ? (
            <EmptyState
              title={debouncedSearch || status ? 'No matching experiments' : 'No experiments yet'}
              description={
                debouncedSearch || status
                  ? 'Try a different search term or clear the status filter.'
                  : 'An experiment pins a repository, a task and a set of models, then runs them in isolated worktrees.'
              }
              action={
                debouncedSearch || status ? undefined : (
                  <Link className="btn btn-primary" to="/experiments/new">
                    Create the first experiment
                  </Link>
                )
              }
            />
          ) : (
            <div className="table-wrap">
              <table>
                <thead>
                  <tr>
                    <th>Experiment</th>
                    <th>Status</th>
                    <th>Repository</th>
                    <th className="numeric">Models</th>
                    <th className="numeric">Runs</th>
                    <th>Created</th>
                  </tr>
                </thead>
                <tbody>
                  {items.map((experiment) => (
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
                        <StatusBadge status={experiment.status} kind="experiment" />
                      </td>
                      <td className="muted small">{repoName(experiment.repositoryPath)}</td>
                      <td className="numeric">{experiment.modelCount}</td>
                      <td className="numeric">
                        {experiment.completedRunCount}/{experiment.runCount}
                      </td>
                      <td className="muted small">
                        {formatDateTime(experiment.createdAt)}
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}
        </Card>
      ) : null}

      {meta && total > 0 ? (
        <div className="row spread mt-4">
          <span className="muted small">
            {page * PAGE_SIZE + 1}–{Math.min((page + 1) * PAGE_SIZE, total)} of {total}
          </span>
          <span className="row" style={{ gap: '8px' }}>
            <Button
              variant="secondary"
              disabled={!hasPrev || loading}
              onClick={() => setPage((p) => Math.max(0, p - 1))}
            >
              Previous
            </Button>
            <Button
              variant="secondary"
              disabled={!hasNext || loading}
              onClick={() => setPage((p) => p + 1)}
            >
              Next
            </Button>
          </span>
        </div>
      ) : null}
    </>
  );
}
