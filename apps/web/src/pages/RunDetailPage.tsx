import { useEffect, useMemo, useRef, useState } from 'react';
import { useParams } from 'react-router-dom';

import {
  cancelRun,
  completeRunManually,
  getRun,
  getRunDiff,
  getRawTestOutput,
  retryRun,
} from '../api/endpoints';
import type { DiffResponse, LogLine, RunStatus } from '../api/types';
import { streamUrl } from '../api/client';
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

type Tab = 'logs' | 'diff' | 'raw';

const TERMINAL: RunStatus[] = ['COMPLETED', 'FAILED', 'TIMED_OUT', 'CANCELLED'];
const isTerminal = (status: RunStatus) => TERMINAL.includes(status);

const STREAM_OPTIONS = [
  { value: '', label: 'All streams' },
  { value: 'SYSTEM', label: 'System' },
  { value: 'STDOUT', label: 'stdout' },
  { value: 'STDERR', label: 'stderr' },
  { value: 'VALIDATION_OUT', label: 'Validation out' },
  { value: 'VALIDATION_ERR', label: 'Validation err' },
];

/**
 * Run detail: live log stream, diff viewer, raw test output and the evidence
 * the score was computed from.
 *
 * The log view is a real `EventSource`, not polling — the server replays lines
 * the client has not seen and then pushes new ones until the run is terminal,
 * so output produced between polls is never missed.
 */
export function RunDetailPage() {
  const params = useParams();
  const id = Number(params.id);

  const run = useAsync((signal) => getRun(id, signal), [id]);
  const [tab, setTab] = useState<Tab>('logs');
  const [actionError, setActionError] = useState<unknown>(null);
  const [busy, setBusy] = useState<'cancel' | 'retry' | 'complete' | null>(null);

  const data = run.data;
  const terminal = data ? isTerminal(data.status) : false;

  async function act(kind: 'cancel' | 'retry' | 'complete') {
    setActionError(null);
    setBusy(kind);
    try {
      if (kind === 'cancel') await cancelRun(id);
      else if (kind === 'retry') await retryRun(id);
      else await completeRunManually(id, 'Marked complete from the UI.');
      run.reload();
    } catch (cause) {
      setActionError(cause);
    } finally {
      setBusy(null);
    }
  }

  // While the run is live, refresh the header so status changes appear without
  // a manual reload. The log stream itself is pushed, not polled.
  useEffect(() => {
    if (terminal) return undefined;
    const timer = window.setInterval(() => run.reload(), 5000);
    return () => window.clearInterval(timer);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [terminal, id]);

  if (run.loading && !data) return <Loading label="Loading run…" />;
  if (run.error) return <ErrorState error={run.error} onRetry={run.reload} />;
  if (!data) return null;

  return (
    <>
      <BackLink to={`/experiments/${data.experimentId}`}>
        {data.experimentName}
      </BackLink>

      <header className="page-head">
        <div className="page-head-text">
          <div className="row" style={{ gap: '10px' }}>
            <h1>{data.displayName}</h1>
            <StatusBadge status={data.status} />
            <span className="pill">attempt {data.attempt}</span>
          </div>
          <p className="page-subtitle">
            {data.provider} · <span className="mono">{data.modelIdentifier}</span>
          </p>
        </div>
        <div className="page-actions">
          {!terminal ? (
            <Button
              variant="danger"
              onClick={() => act('cancel')}
              busy={busy === 'cancel'}
              disabled={busy !== null || data.cancelRequested}
              title={data.cancelRequested ? 'Cancellation requested' : 'Stop this run'}
            >
              {data.cancelRequested ? 'Cancelling…' : 'Cancel'}
            </Button>
          ) : null}
          {data.status === 'FAILED' || data.status === 'TIMED_OUT' ? (
            <Button
              variant="secondary"
              onClick={() => act('retry')}
              busy={busy === 'retry'}
              disabled={busy !== null}
            >
              Retry
            </Button>
          ) : null}
          {data.status === 'PENDING' || data.status === 'QUEUED' ? (
            <Button
              variant="secondary"
              onClick={() => act('complete')}
              busy={busy === 'complete'}
              disabled={busy !== null}
              title="For a manual-provider run: record that a human finished the task."
            >
              Mark complete
            </Button>
          ) : null}
        </div>
      </header>

      {actionError ? (
        <div className="mb-4">
          <ErrorState error={actionError} onRetry={() => setActionError(null)} />
        </div>
      ) : null}

      {data.errorMessage ? (
        <Notice tone="bad">
          <strong>Run failed:</strong> {data.errorMessage}
        </Notice>
      ) : null}
      {data.statusDetail && !data.errorMessage ? (
        <Notice tone="info">{data.statusDetail}</Notice>
      ) : null}

      <div className="grid grid-stats mb-4">
        <Stat
          label="Test pass rate"
          value={
            data.tests?.passRate === null || data.tests?.passRate === undefined
              ? '—'
              : formatPercent(data.tests.passRate)
          }
          hint={
            data.tests
              ? `${data.tests.passedTests ?? '—'} passed / ${data.tests.totalTests ?? '—'} total`
              : 'no test results recorded'
          }
          tone={
            data.tests?.passRate === null || data.tests?.passRate === undefined
              ? undefined
              : data.tests.passRate >= 0.99
                ? 'ok'
                : data.tests.passRate >= 0.6
                  ? 'warn'
                  : 'bad'
          }
        />
        <Stat
          label="Build"
          value={
            data.build?.success === null || data.build?.success === undefined
              ? '—'
              : data.build.success
                ? 'Passed'
                : 'Failed'
          }
          hint={
            data.build?.lintFindings !== null && data.build?.lintFindings !== undefined
              ? `${data.build.lintFindings} lint finding(s)`
              : 'no lint results'
          }
          tone={
            data.build?.success === null || data.build?.success === undefined
              ? undefined
              : data.build.success
                ? 'ok'
                : 'bad'
          }
        />
        <Stat label="Duration" value={formatDuration(data.durationMs)} />
        <Stat
          label="Files changed"
          value={data.changes.length}
          hint={
            data.changes.length > 0
              ? `+${data.changes.reduce((sum, c) => sum + c.additions, 0)} / -${data.changes.reduce((sum, c) => sum + c.deletions, 0)} lines`
              : 'no diff recorded'
          }
        />
      </div>

      <Card title="Run metadata">
        <div className="kv">
          <div className="kv-item">
            <span className="kv-label">Baseline commit</span>
            <span className="kv-value mono" title={data.baselineCommit ?? ''}>
              {shortHash(data.baselineCommit)}
            </span>
          </div>
          <div className="kv-item">
            <span className="kv-label">Result commit</span>
            <span className="kv-value mono" title={data.resultCommit ?? ''}>
              {shortHash(data.resultCommit)}
            </span>
          </div>
          <div className="kv-item">
            <span className="kv-label">Queued</span>
            <span className="kv-value">{formatDateTime(data.queuedAt)}</span>
          </div>
          <div className="kv-item">
            <span className="kv-label">Started</span>
            <span className="kv-value">{formatDateTime(data.startedAt)}</span>
          </div>
          <div className="kv-item">
            <span className="kv-label">Completed</span>
            <span className="kv-value">{formatDateTime(data.completedAt)}</span>
          </div>
          <div className="kv-item">
            <span className="kv-label">Exit code</span>
            <span className="kv-value mono">
              {data.exitCode === null || data.exitCode === undefined ? '—' : data.exitCode}
            </span>
          </div>
        </div>

        {data.metrics.length > 0 ? (
          <div className="table-wrap mt-4">
            <table>
              <thead>
                <tr>
                  <th>Metric</th>
                  <th className="numeric">Value</th>
                  <th>Evidence</th>
                </tr>
              </thead>
              <tbody>
                {data.metrics.map((metric) => (
                  <tr key={metric.metricName}>
                    <td className="cell-strong">{metric.metricName}</td>
                    <td className="numeric">
                      {metric.availability === 'AVAILABLE'
                        ? String(metric.metricValue ?? '—')
                        : 'Not available'}
                    </td>
                    <td className="muted small">
                      {metric.availability === 'AVAILABLE'
                        ? metric.evidenceSource ?? '—'
                        : metric.unavailableReason ?? 'Not reported for this run'}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        ) : (
          <p className="muted small mt-4">No metrics recorded for this run.</p>
        )}
      </Card>

      <div className="tabs mt-4" role="tablist">
        <button
          type="button"
          role="tab"
          aria-selected={tab === 'logs'}
          className={`tab${tab === 'logs' ? ' active' : ''}`}
          onClick={() => setTab('logs')}
        >
          Logs
        </button>
        <button
          type="button"
          role="tab"
          aria-selected={tab === 'diff'}
          className={`tab${tab === 'diff' ? ' active' : ''}`}
          onClick={() => setTab('diff')}
        >
          Diff
        </button>
        <button
          type="button"
          role="tab"
          aria-selected={tab === 'raw'}
          className={`tab${tab === 'raw' ? ' active' : ''}`}
          onClick={() => setTab('raw')}
        >
          Raw test output
        </button>
      </div>

      {tab === 'logs' ? <LogsTab runId={id} terminal={terminal} /> : null}
      {tab === 'diff' ? <DiffTab runId={id} /> : null}
      {tab === 'raw' ? <RawOutputTab runId={id} /> : null}
    </>
  );
}

// ---- logs -----------------------------------------------------------------

function LogsTab({ runId, terminal }: { runId: number; terminal: boolean }) {
  const [lines, setLines] = useState<LogLine[]>([]);
  const [stream, setStream] = useState('');
  const [search, setSearch] = useState('');
  const [follow, setFollow] = useState(true);
  const [connection, setConnection] = useState<'connecting' | 'open' | 'closed'>('connecting');
  const [streamError, setStreamError] = useState<string | null>(null);

  const maxSeqRef = useRef(0);
  const viewerRef = useRef<HTMLDivElement>(null);

  // (Re)connect whenever the run id or terminal state changes. `sinceSeq` makes
  // the server replay only what this client has not already received, so a
  // reconnect never duplicates lines.
  useEffect(() => {
    setConnection('connecting');
    setStreamError(null);

    const source = new EventSource(
      streamUrl(`/api/runs/${runId}/logs/stream`, { sinceSeq: maxSeqRef.current }),
    );

    source.addEventListener('open', () => setConnection('open'));

    source.addEventListener('log', (event) => {
      try {
        const payload = JSON.parse((event as MessageEvent<string>).data) as LogLine;
        maxSeqRef.current = Math.max(maxSeqRef.current, payload.seq);
        setLines((current) => {
          if (current.some((line) => line.seq === payload.seq)) return current;
          const next = [...current, payload];
          // Bound memory on a very chatty run: keep the newest 20 000 lines,
          // which matches the server's own log cap.
          return next.length > 20_000 ? next.slice(next.length - 20_000) : next;
        });
      } catch {
        setStreamError('Received a malformed log event.');
      }
    });

    source.addEventListener('status', (event) => {
      try {
        const payload = JSON.parse((event as MessageEvent<string>).data) as {
          status: string;
          terminal: boolean;
        };
        if (payload.terminal) {
          setConnection('closed');
          source.close();
        }
      } catch {
        // A malformed status frame is not worth failing the stream over.
      }
    });

    source.onerror = () => {
      // EventSource retries on its own; only surface it when the run is over
      // and the server has deliberately closed the stream.
      setConnection(terminal ? 'closed' : 'connecting');
      if (terminal) source.close();
    };

    return () => source.close();
  }, [runId, terminal]);

  const visible = useMemo(() => {
    const needle = search.trim().toLowerCase();
    return lines.filter((line) => {
      if (stream && line.stream !== stream) return false;
      if (needle && !line.message.toLowerCase().includes(needle)) return false;
      return true;
    });
  }, [lines, stream, search]);

  // Auto-scroll when following; any manual scroll-up disables it so the view
  // does not yank the reader back down mid-investigation.
  useEffect(() => {
    if (!follow) return;
    const viewer = viewerRef.current;
    if (viewer) viewer.scrollTop = viewer.scrollHeight;
  }, [visible, follow]);

  function handleScroll() {
    const viewer = viewerRef.current;
    if (!viewer) return;
    const atBottom =
      viewer.scrollHeight - viewer.scrollTop - viewer.clientHeight < 40;
    if (!atBottom && follow) setFollow(false);
  }

  return (
    <Card>
      <div className="toolbar">
        <select
          value={stream}
          onChange={(e) => setStream(e.target.value)}
          aria-label="Filter by stream"
          style={{ width: 'auto' }}
        >
          {STREAM_OPTIONS.map((option) => (
            <option key={option.value} value={option.value}>
              {option.label}
            </option>
          ))}
        </select>
        <input
          className="search"
          type="search"
          placeholder="Filter lines…"
          value={search}
          onChange={(e) => setSearch(e.target.value)}
          aria-label="Filter log lines"
        />
        <Button variant="ghost" onClick={() => setFollow((f) => !f)}>
          {follow ? 'Following' : 'Follow'}
        </Button>
        <span className="muted small">
          {visible.length} line{visible.length === 1 ? '' : 's'}
          {connection === 'open'
            ? ' · live'
            : connection === 'connecting'
              ? ' · connecting…'
              : ' · stream closed'}
        </span>
      </div>

      {streamError ? <Notice tone="warn">{streamError}</Notice> : null}

      {visible.length === 0 ? (
        <EmptyState
          title={lines.length === 0 ? 'No output yet' : 'No lines match the filter'}
          description={
            lines.length === 0
              ? terminal
                ? 'This run produced no captured output.'
                : 'Waiting for the execution engine to emit output…'
              : 'Clear the search or stream filter to see everything.'
          }
        />
      ) : (
        <div
          className="log-viewer"
          ref={viewerRef}
          onScroll={handleScroll}
          role="log"
          aria-live="polite"
        >
          {visible.map((line) => (
            <div className="log-line" key={line.seq}>
              <span className="log-seq">{line.seq}</span>
              <span className={`log-stream log-stream-${line.stream}`}>{line.stream}</span>
              <span className="log-message">{highlight(line.message, search)}</span>
            </div>
          ))}
        </div>
      )}
    </Card>
  );
}

function highlight(message: string, needle: string) {
  const trimmed = needle.trim();
  if (!trimmed) return message;
  const index = message.toLowerCase().indexOf(trimmed.toLowerCase());
  if (index < 0) return message;
  return (
    <>
      {message.slice(0, index)}
      <mark>{message.slice(index, index + trimmed.length)}</mark>
      {message.slice(index + trimmed.length)}
    </>
  );
}

// ---- diff -----------------------------------------------------------------

function DiffTab({ runId }: { runId: number }) {
  const { data, error, loading, reload } = useAsync(
    (signal) => getRunDiff(runId, signal),
    [runId],
  );

  if (loading && !data) return <Loading label="Loading diff…" />;
  if (error) return <ErrorState error={error} onRetry={reload} />;
  if (!data) return null;

  const diff: DiffResponse = data;

  if (!diff.available) {
    return (
      <Card>
        <EmptyState
          title="Diff unavailable"
          description={diff.reason ?? 'No diff could be produced for this run.'}
        />
      </Card>
    );
  }

  if (!diff.unifiedDiff.trim()) {
    return (
      <Card>
        <EmptyState
          title="No changes"
          description="This run finished without modifying any file."
        />
        {diff.changes.length > 0 ? <ChangesTable changes={diff.changes} /> : null}
      </Card>
    );
  }

  return (
    <>
      <Card>
        <div className="row spread mb-4">
          <span className="muted small mono">
            baseline {shortHash(diff.baselineCommit)}
          </span>
          <span className="muted small">
            {diff.changes.length} file{diff.changes.length === 1 ? '' : 's'} changed
          </span>
        </div>
        <DiffViewer unified={diff.unifiedDiff} />
      </Card>
      {diff.changes.length > 0 ? (
        <Card title="Change summary">
          <ChangesTable changes={diff.changes} />
        </Card>
      ) : null}
    </>
  );
}

function ChangesTable({ changes }: { changes: DiffResponse['changes'] }) {
  return (
    <div className="table-wrap">
      <table>
        <thead>
          <tr>
            <th>File</th>
            <th>Type</th>
            <th>Category</th>
            <th className="numeric">+ / −</th>
          </tr>
        </thead>
        <tbody>
          {changes.map((change) => (
            <tr key={change.filePath}>
              <td className="mono">{change.filePath}</td>
              <td>{change.changeType}</td>
              <td className="muted">{change.category}</td>
              <td className="numeric">
                <span className="text-ok">+{change.additions}</span>{' '}
                <span className="text-bad">−{change.deletions}</span>
              </td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}

/** Renders a unified diff with added/removed lines coloured and hunk headers. */
function DiffViewer({ unified }: { unified: string }) {
  const rows = useMemo(() => {
    const lines = unified.split('\n');
    let oldLine = 0;
    let newLine = 0;
    return lines.map((text, index) => {
      if (text.startsWith('@@')) {
        const match = /@@ -(\d+)(?:,\d+)? \+(\d+)/.exec(text);
        oldLine = Number(match?.[1] ?? 0);
        newLine = Number(match?.[2] ?? 0);
        return { key: `h-${index}`, kind: 'hunk' as const, num: '', text };
      }
      if (text.startsWith('+++') || text.startsWith('---') || text.startsWith('diff --git')) {
        return { key: `f-${index}`, kind: 'file' as const, num: '', text };
      }
      if (text.startsWith('+')) {
        const num = String(newLine);
        newLine += 1;
        return { key: `a-${index}`, kind: 'add' as const, num, text };
      }
      if (text.startsWith('-')) {
        const num = String(oldLine);
        oldLine += 1;
        return { key: `d-${index}`, kind: 'del' as const, num, text };
      }
      if (text.startsWith(' ')) {
        const num = String(newLine);
        oldLine += 1;
        newLine += 1;
        return { key: `c-${index}`, kind: 'ctx' as const, num, text };
      }
      return { key: `x-${index}`, kind: 'ctx' as const, num: '', text };
    });
  }, [unified]);

  return (
    <div className="diff-view">
      {rows.map((row) => (
        <div
          key={row.key}
          className={
            row.kind === 'add'
              ? 'diff-line diff-add'
              : row.kind === 'del'
                ? 'diff-line diff-del'
                : row.kind === 'hunk' || row.kind === 'file'
                  ? 'diff-line diff-hunk'
                  : 'diff-line'
          }
        >
          <span className="diff-line-num">{row.num}</span>
          <span>{row.text}</span>
        </div>
      ))}
    </div>
  );
}

// ---- raw output -----------------------------------------------------------

function RawOutputTab({ runId }: { runId: number }) {
  const { data, error, loading, reload } = useAsync(
    (signal) => getRawTestOutput(runId, signal),
    [runId],
  );

  if (loading && !data) return <Loading label="Loading raw output…" />;
  if (error) return <ErrorState error={error} onRetry={reload} />;
  if (!data) return null;

  if (!data.available) {
    return (
      <Card>
        <EmptyState
          title="No raw test output"
          description={data.reason ?? 'Nothing was captured for this run.'}
        />
      </Card>
    );
  }

  return (
    <Card>
      <div className="row spread mb-4">
        <span className="muted small">
          Parser status: <strong>{data.parserStatus}</strong>
        </span>
        {data.truncated ? <span className="pill">truncated</span> : null}
      </div>
      <pre className="log-viewer" style={{ margin: 0 }}>
        {data.output}
      </pre>
    </Card>
  );
}
