import { Link } from 'react-router-dom';

import type { ComparisonResult, MetricRow } from '../api/types';
import { formatDuration, formatNumber } from '../format';
import { EmptyState, Notice, humanize } from '../components/ui';

/**
 * Side-by-side comparison.
 *
 * Two rules shape the presentation: a metric that is not comparable for every
 * run is rendered as excluded rather than ranked, and an absent value is shown
 * as "Not available" instead of a zero — missing evidence must never look like
 * measured evidence.
 */
export function ComparisonView({ result }: { result: ComparisonResult }) {
  const { verdict } = result;

  if (result.models.length === 0) {
    return <EmptyState title="No runs to compare" />;
  }

  const ordered = [...result.models].sort((a, b) => {
    const rankA = a.rank ?? Number.MAX_SAFE_INTEGER;
    const rankB = b.rank ?? Number.MAX_SAFE_INTEGER;
    return rankA - rankB;
  });

  return (
    <>
      <div className={`verdict ${verdict.declared ? 'verdict-declared' : 'verdict-refused'}`}>
        {verdict.declared ? (
          <>
            <span className="kv-label">Winner</span>
            <span className="verdict-name">
              {verdict.displayName ?? `Run ${verdict.runId}`}
            </span>
            <span className="muted small">
              {verdict.reason} · margin {verdict.marginPercent.toFixed(1)}%
            </span>
          </>
        ) : (
          <>
            <span className="kv-label">No winner declared</span>
            <span className="muted">{verdict.reason}</span>
          </>
        )}
      </div>

      <div className="table-wrap mt-4">
        <table>
          <thead>
            <tr>
              <th>#</th>
              <th>Model</th>
              <th>Status</th>
              <th className="numeric">Score</th>
              <th className="numeric">Duration</th>
            </tr>
          </thead>
          <tbody>
            {ordered.map((model) => (
              <tr key={model.runId}>
                <td className="numeric">{model.rank ?? '—'}</td>
                <td>
                  <Link className="cell-strong" to={`/runs/${model.runId}`}>
                    {model.displayName}
                  </Link>
                  <span className="cell-sub">
                    {model.provider} · attempt {model.attempt}
                  </span>
                  {model.scoreNotes.length > 0 ? (
                    <ul className="score-notes">
                      {model.scoreNotes.map((note) => (
                        <li key={note}>{note}</li>
                      ))}
                    </ul>
                  ) : null}
                </td>
                <td>{humanize(model.status)}</td>
                <td className="numeric cell-strong">
                  {model.score === null || model.score === undefined
                    ? '—'
                    : model.score.toFixed(1)}
                </td>
                <td className="numeric">{formatDuration(model.durationMs)}</td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>

      <h3 className="mt-4 mb-4">Metrics</h3>
      <div className="table-wrap">
        <table className="metric-table">
          <thead>
            <tr>
              <th>Metric</th>
              {ordered.map((model) => (
                <th key={model.runId} className="numeric">
                  {model.displayName}
                </th>
              ))}
              <th>Direction</th>
            </tr>
          </thead>
          <tbody>
            {result.metrics.map((row) => (
              <MetricCells key={row.metric} row={row} runIds={ordered.map((m) => m.runId)} />
            ))}
          </tbody>
        </table>
      </div>

      {result.limitations.length > 0 ? (
        <Notice tone="warn">
          <strong>Limitations of this comparison</strong>
          <ul className="limitations">
            {result.limitations.map((line) => (
              <li key={line}>{line}</li>
            ))}
          </ul>
        </Notice>
      ) : null}
    </>
  );
}

function MetricCells({ row, runIds }: { row: MetricRow; runIds: number[] }) {
  return (
    <tr>
      <td>
        <span className="cell-strong">{row.label}</span>
        {!row.comparable ? (
          <span className="cell-sub">{row.exclusionReason ?? 'Not comparable'}</span>
        ) : null}
        {row.unit ? <span className="cell-sub">unit: {row.unit}</span> : null}
      </td>

      {runIds.map((runId) => {
        const value = row.values[String(runId)];
        const isWinner = row.comparable && row.winners.includes(runId);
        return (
          <td
            key={runId}
            className={`numeric${isWinner ? ' metric-winner' : ''}`}
          >
            {value ? value.display : '—'}
          </td>
        );
      })}

      <td className="muted small">
        {row.comparable
          ? row.direction === 'higher'
            ? 'Higher is better'
            : 'Lower is better'
          : '—'}
      </td>
    </tr>
  );
}

/** Exported for reuse in the report view: total diff size for a run. */
export function totalDiffSize(additions: number, deletions: number): string {
  return formatNumber(additions + deletions);
}
