import type { ReactNode } from 'react';
import { Link } from 'react-router-dom';

import { ApiError, NetworkError } from '../api/client';
import type { ExperimentStatus, RunStatus } from '../api/types';

// ---- status presentation ---------------------------------------------------

export type Tone = 'ok' | 'bad' | 'warn' | 'info' | 'muted';

const RUN_TONES: Record<RunStatus, Tone> = {
  PENDING: 'muted',
  QUEUED: 'info',
  PREPARING: 'info',
  RUNNING: 'info',
  VALIDATING: 'info',
  COMPLETED: 'ok',
  FAILED: 'bad',
  TIMED_OUT: 'bad',
  CANCELLED: 'warn',
};

const EXPERIMENT_TONES: Record<ExperimentStatus, Tone> = {
  DRAFT: 'muted',
  RUNNING: 'info',
  COMPLETED: 'ok',
  FAILED: 'bad',
  ARCHIVED: 'muted',
};

/** Human label for an enum value: `TIMED_OUT` → `Timed out`. */
export function humanize(value: string): string {
  return value
    .toLowerCase()
    .split('_')
    .map((word, index) =>
      index === 0 ? word.charAt(0).toUpperCase() + word.slice(1) : word,
    )
    .join(' ');
}

export function StatusBadge({
  status,
  kind = 'run',
}: {
  status: RunStatus | ExperimentStatus;
  kind?: 'run' | 'experiment';
}) {
  const tone =
    kind === 'run'
      ? RUN_TONES[status as RunStatus]
      : EXPERIMENT_TONES[status as ExperimentStatus];
  return (
    <span className={`badge badge-${tone}`}>
      <span className="badge-dot" aria-hidden="true" />
      {humanize(status)}
    </span>
  );
}

// ---- primitives ------------------------------------------------------------

export function Card({
  children,
  className = '',
  title,
  actions,
}: {
  children: ReactNode;
  className?: string;
  title?: ReactNode;
  actions?: ReactNode;
}) {
  return (
    <section className={`card ${className}`.trim()}>
      {(title || actions) && (
        <header className="card-head">
          {title ? <h2 className="card-title">{title}</h2> : <span />}
          {actions ? <div className="card-actions">{actions}</div> : null}
        </header>
      )}
      {children}
    </section>
  );
}

export function Stat({
  label,
  value,
  hint,
  tone,
}: {
  label: string;
  value: ReactNode;
  hint?: ReactNode;
  tone?: Tone;
}) {
  return (
    <div className="stat">
      <span className="stat-label">{label}</span>
      <span className={`stat-value${tone ? ` text-${tone}` : ''}`}>{value}</span>
      {hint ? <span className="stat-hint">{hint}</span> : null}
    </div>
  );
}

export function Button({
  children,
  onClick,
  type = 'button',
  variant = 'primary',
  disabled,
  busy,
  title,
  className = '',
}: {
  children: ReactNode;
  onClick?: () => void;
  type?: 'button' | 'submit';
  variant?: 'primary' | 'secondary' | 'ghost' | 'danger';
  disabled?: boolean;
  busy?: boolean;
  title?: string;
  className?: string;
}) {
  return (
    <button
      type={type}
      className={`btn btn-${variant} ${className}`.trim()}
      onClick={onClick}
      disabled={disabled || busy}
      title={title}
    >
      {busy ? <span className="spinner" aria-hidden="true" /> : null}
      {children}
    </button>
  );
}

export function Field({
  label,
  htmlFor,
  hint,
  error,
  children,
  required,
}: {
  label: string;
  htmlFor: string;
  hint?: ReactNode;
  error?: string;
  children: ReactNode;
  required?: boolean;
}) {
  return (
    <div className={`field${error ? ' field-error' : ''}`}>
      <label className="field-label" htmlFor={htmlFor}>
        {label}
        {required ? <span className="field-required" aria-hidden="true"> *</span> : null}
      </label>
      {children}
      {error ? (
        <p className="field-message" role="alert">
          {error}
        </p>
      ) : hint ? (
        <p className="field-hint">{hint}</p>
      ) : null}
    </div>
  );
}

export function Loading({ label = 'Loading…' }: { label?: string }) {
  return (
    <div className="loading" role="status">
      <span className="spinner" aria-hidden="true" />
      <span>{label}</span>
    </div>
  );
}

export function EmptyState({
  title,
  description,
  action,
}: {
  title: string;
  description?: ReactNode;
  action?: ReactNode;
}) {
  return (
    <div className="empty">
      <p className="empty-title">{title}</p>
      {description ? <p className="empty-description">{description}</p> : null}
      {action ? <div className="empty-action">{action}</div> : null}
    </div>
  );
}

/**
 * Renders any thrown value from the API layer as something a user can act on:
 * field errors for form submissions, a plain sentence otherwise.
 */
export function ErrorState({
  error,
  onRetry,
}: {
  error: unknown;
  onRetry?: () => void;
}) {
  const message = toMessage(error);

  return (
    <div className="error-state" role="alert">
      <p className="error-title">Something went wrong</p>
      <p className="error-message">{message}</p>
      {error instanceof ApiError && error.fieldErrors.length > 0 ? (
        <ul className="error-fields">
          {error.fieldErrors.map((field) => (
            <li key={field.field}>
              <strong>{field.field}</strong>: {field.message}
            </li>
          ))}
        </ul>
      ) : null}
      {onRetry ? (
        <Button variant="secondary" onClick={onRetry}>
          Try again
        </Button>
      ) : null}
    </div>
  );
}

/** Best-effort human message for anything the API layer threw. */
export function toMessage(error: unknown): string {
  if (error instanceof ApiError) return error.message;
  if (error instanceof NetworkError) return error.message;
  if (error instanceof Error) return error.message;
  return 'An unexpected error occurred.';
}

// ---- misc ------------------------------------------------------------------

export function Notice({
  children,
  tone = 'info',
}: {
  children: ReactNode;
  tone?: Tone;
}) {
  return <div className={`notice notice-${tone}`}>{children}</div>;
}

export function BackLink({ to, children }: { to: string; children: ReactNode }) {
  return (
    <Link className="back-link" to={to}>
      <span aria-hidden="true">←</span> {children}
    </Link>
  );
}
