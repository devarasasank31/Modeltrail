import { useState } from 'react';

import { listProviders, validateProvider } from '../api/endpoints';
import type { ProviderSummary, ValidateResponse } from '../api/types';
import { useAsync } from '../useAsync';
import {
  Button,
  Card,
  EmptyState,
  ErrorState,
  Field,
  Loading,
  Notice,
  StatusBadge,
} from '../components/ui';

/**
 * Provider catalogue and configuration validation.
 *
 * Validation runs on the server, which is the only place that knows whether a
 * credential resolves; the response is masked, so no secret ever reaches this
 * page — only whether it was found and what is wrong.
 */
export function ProvidersPage() {
  const { data, error, loading, reload } = useAsync(
    (signal) => listProviders(signal),
    [],
  );

  return (
    <>
      <header className="page-head">
        <div className="page-head-text">
          <h1>Providers</h1>
          <p className="page-subtitle">
            How each backend produces a run, and what it can honestly report.
            Credentials are resolved on the server and never returned by the API.
          </p>
        </div>
        <div className="page-actions">
          <Button variant="secondary" onClick={reload} disabled={loading}>
            Refresh
          </Button>
        </div>
      </header>

      {loading && !data ? <Loading label="Loading providers…" /> : null}
      {error ? <ErrorState error={error} onRetry={reload} /> : null}

      {data && data.length === 0 ? (
        <EmptyState title="No providers registered" />
      ) : null}

      {data ? (
        <div className="grid grid-2">
          {data.map((provider) => (
            <ProviderCard key={provider.provider} provider={provider} />
          ))}
        </div>
      ) : null}

      {data && data.some((p) => p.provider === 'manual') ? (
        <Card title="Credential check" className="mt-4">
          <ValidateForm providers={data} />
        </Card>
      ) : null}
    </>
  );
}

function ProviderCard({ provider }: { provider: ProviderSummary }) {
  const capabilities = [
    provider.automated ? 'Automated' : 'Manual',
    provider.producesCodeChanges ? 'Writes code' : 'No code changes',
    provider.reportsTokenUsage ? 'Reports tokens' : 'No token usage',
    provider.reportsCost ? 'Reports cost' : 'No cost data',
    provider.supportsLiveOutput ? 'Live output' : 'Batch output',
  ];

  return (
    <Card>
      <div className="row spread mb-4">
        <div>
          <h2>{provider.displayName}</h2>
          <span className="muted small mono">{provider.provider}</span>
        </div>
        <StatusBadge status={provider.automated ? 'COMPLETED' : 'DRAFT'} kind="run" />
      </div>

      <div className="pill-list mb-4">
        {capabilities.map((capability) => (
          <span className="pill" key={capability}>
            {capability}
          </span>
        ))}
      </div>

      {provider.notes.length > 0 ? (
        <ul className="limitations">
          {provider.notes.map((note) => (
            <li key={note}>{note}</li>
          ))}
        </ul>
      ) : (
        <p className="muted small">No additional notes.</p>
      )}
    </Card>
  );
}

/**
 * Server-side validation form. The user enters the *name* of the environment
 * variable holding the credential, never the credential itself — that is the
 * contract the backend enforces and this form makes visible.
 */
function ValidateForm({ providers }: { providers: ProviderSummary[] }) {
  const automated = providers.filter((provider) => provider.automated);
  const [provider, setProvider] = useState(automated[0]?.provider ?? providers[0]?.provider ?? '');
  const [keyVariable, setKeyVariable] = useState('OPENAI_API_KEY');
  const [model, setModel] = useState('');
  const [busy, setBusy] = useState(false);
  const [result, setResult] = useState<ValidateResponse | null>(null);
  const [failure, setFailure] = useState<unknown>(null);

  async function validate() {
    setBusy(true);
    setResult(null);
    setFailure(null);
    try {
      const response = await validateProvider({
        provider,
        configuration: {
          ...(keyVariable.trim() ? { apiKeyEnvVar: keyVariable.trim() } : {}),
          ...(model.trim() ? { model: model.trim() } : {}),
        },
      });
      setResult(response);
    } catch (cause) {
      setFailure(cause);
    } finally {
      setBusy(false);
    }
  }

  if (automated.length === 0) {
    return (
      <EmptyState
        title="No automated providers to check"
        description="The manual provider needs no credentials."
      />
    );
  }

  return (
    <>
      <Notice tone="info">
        Enter configuration <em>references</em> only. The API resolves the actual
        secret from the server environment at run time and returns a masked copy
        — it never echoes a credential back to the browser.
      </Notice>

      <div className="grid grid-2">
        <Field label="Provider" htmlFor="validate-provider">
          <select
            id="validate-provider"
            value={provider}
            onChange={(e) => setProvider(e.target.value)}
          >
            {automated.map((entry) => (
              <option key={entry.provider} value={entry.provider}>
                {entry.displayName}
              </option>
            ))}
          </select>
        </Field>

        <Field
          label="Credential environment variable"
          htmlFor="validate-key"
          hint="Name only — the value stays on the server."
        >
          <input
            id="validate-key"
            type="text"
            className="mono"
            value={keyVariable}
            onChange={(e) => setKeyVariable(e.target.value)}
            placeholder="OPENAI_API_KEY"
          />
        </Field>

        <Field label="Model identifier" htmlFor="validate-model" hint="Optional">
          <input
            id="validate-model"
            type="text"
            className="mono"
            value={model}
            onChange={(e) => setModel(e.target.value)}
            placeholder="provider/model-id"
          />
        </Field>
      </div>

      <div className="row" style={{ gap: '8px' }}>
        <Button variant="primary" onClick={validate} busy={busy}>
          {busy ? 'Validating…' : 'Validate configuration'}
        </Button>
      </div>

      {failure ? (
        <div className="mt-4">
          <ErrorState error={failure} onRetry={validate} />
        </div>
      ) : null}

      {result ? (
        <div className="mt-4">
          <Notice tone={result.valid ? 'ok' : 'bad'}>
            <strong>
              {result.valid
                ? 'Configuration is valid.'
                : 'Configuration has problems.'}
            </strong>
            {result.problems.length > 0 ? (
              <ul className="limitations">
                {result.problems.map((problem) => (
                  <li key={problem}>{problem}</li>
                ))}
              </ul>
            ) : null}
          </Notice>

          {Object.keys(result.maskedConfiguration).length > 0 ? (
            <div className="table-wrap">
              <table>
                <thead>
                  <tr>
                    <th>Setting</th>
                    <th>Value (masked)</th>
                  </tr>
                </thead>
                <tbody>
                  {Object.entries(result.maskedConfiguration).map(([key, value]) => (
                    <tr key={key}>
                      <td className="mono">{key}</td>
                      <td className="mono muted">{value}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          ) : null}
        </div>
      ) : null}
    </>
  );
}
