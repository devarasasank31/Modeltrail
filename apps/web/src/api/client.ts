/**
 * Thin, typed fetch wrapper around the ModelTrial API.
 *
 * Every endpoint returns the same `{ success, data, meta, error }` envelope, so
 * unwrapping and error translation happen once here and pages never have to
 * touch response shapes. Failures become a single `ApiError` carrying the
 * server's code, message and field-level validation errors.
 */

import type { ApiErrorPayload, Envelope, FieldError, PageMeta } from './types';

/**
 * Base URL for API calls. Empty by default, which makes requests relative to
 * the page origin — in development Vite proxies `/api` to the backend, in
 * production the frontend is served from the same origin as the API or from a
 * static host pointed at one via `VITE_API_BASE_URL`.
 */
const BASE_URL: string = import.meta.env.VITE_API_BASE_URL ?? '';

export class ApiError extends Error {
  readonly code: string;
  readonly status: number;
  readonly path: string;
  readonly fieldErrors: FieldError[];

  constructor(payload: ApiErrorPayload, status: number) {
    super(payload.message);
    this.name = 'ApiError';
    this.code = payload.code;
    this.status = status;
    this.path = payload.path;
    this.fieldErrors = payload.fieldErrors ?? [];
  }

  /** Validation message for a specific form field, if the server sent one. */
  fieldError(field: string): string | undefined {
    return this.fieldErrors.find((e) => e.field === field)?.message;
  }
}

/** Raised when the server could not be reached at all (offline, proxy down). */
export class NetworkError extends Error {
  constructor(message: string) {
    super(message);
    this.name = 'NetworkError';
  }
}

export interface RequestOptions {
  method?: 'GET' | 'POST' | 'PUT' | 'PATCH' | 'DELETE';
  body?: unknown;
  signal?: AbortSignal;
  /** Query parameters; `undefined` and `null` entries are dropped. */
  query?: Record<string, string | number | boolean | undefined | null>;
  headers?: Record<string, string>;
}

function buildUrl(path: string, query?: RequestOptions['query']): string {
  const url = `${BASE_URL}${path}`;
  if (!query) return url;

  const params = new URLSearchParams();
  for (const [key, value] of Object.entries(query)) {
    if (value === undefined || value === null || value === '') continue;
    params.append(key, String(value));
  }
  const qs = params.toString();
  return qs ? `${url}?${qs}` : url;
}

async function readEnvelope<T>(response: Response): Promise<T> {
  if (response.status === 204) {
    return undefined as T;
  }

  const raw = await response.text();
  let payload: Envelope<T> | undefined;
  if (raw.length > 0) {
    try {
      payload = JSON.parse(raw) as Envelope<T>;
    } catch {
      payload = undefined;
    }
  }

  // The server always speaks the envelope; anything else means a proxy or a
  // server error page is in the way, and saying so beats a blank screen.
  if (!payload) {
    throw new ApiError(
      {
        code: 'UNEXPECTED_RESPONSE',
        message:
          response.ok
            ? `The server returned a ${response.status} response that was not a ModelTrial API envelope.`
            : `The server returned ${response.status} without a parseable body.`,
        path: response.url,
      },
      response.status,
    );
  }

  if (!response.ok || payload.success === false) {
    throw new ApiError(
      payload.error ?? {
        code: 'UNKNOWN_ERROR',
        message: `Request failed with status ${response.status}.`,
        path: response.url,
      },
      response.status,
    );
  }

  return payload.data as T;
}

/**
 * Perform an API request and return the unwrapped `data` payload.
 * Throws {@link ApiError} for any non-2xx or `success: false` response and
 * {@link NetworkError} when the request never reached the server.
 */
export async function request<T>(path: string, options: RequestOptions = {}): Promise<T> {
  const { method = 'GET', body, signal, query, headers = {} } = options;

  const init: RequestInit = {
    method,
    signal,
    headers: {
      Accept: 'application/json',
      ...(body !== undefined ? { 'Content-Type': 'application/json' } : {}),
      ...headers,
    },
  };
  if (body !== undefined) {
    init.body = JSON.stringify(body);
  }

  let response: Response;
  try {
    response = await fetch(buildUrl(path, query), init);
  } catch (cause) {
    if (cause instanceof DOMException && cause.name === 'AbortError') {
      throw cause;
    }
    throw new NetworkError(
      'Could not reach the ModelTrial API. Is the backend running on this origin?',
    );
  }

  return readEnvelope<T>(response);
}

/**
 * Fetch a list endpoint and return both the rows and the page metadata, which
 * list endpoints attach under `meta.page`.
 */
export async function requestPage<T>(
  path: string,
  options: RequestOptions = {},
): Promise<{ items: T[]; page?: PageMeta }> {
  const { method = 'GET', body, signal, query, headers = {} } = options;

  const init: RequestInit = {
    method,
    signal,
    headers: {
      Accept: 'application/json',
      ...(body !== undefined ? { 'Content-Type': 'application/json' } : {}),
      ...headers,
    },
  };
  if (body !== undefined) {
    init.body = JSON.stringify(body);
  }

  let response: Response;
  try {
    response = await fetch(buildUrl(path, query), init);
  } catch (cause) {
    if (cause instanceof DOMException && cause.name === 'AbortError') {
      throw cause;
    }
    throw new NetworkError(
      'Could not reach the ModelTrial API. Is the backend running on this origin?',
    );
  }

  if (response.status === 204) {
    return { items: [] };
  }

  const raw = await response.text();
  let payload: Envelope<T[]> | undefined;
  if (raw.length > 0) {
    try {
      payload = JSON.parse(raw) as Envelope<T[]>;
    } catch {
      payload = undefined;
    }
  }

  if (!payload) {
    throw new ApiError(
      {
        code: 'UNEXPECTED_RESPONSE',
        message: `The server returned ${response.status} without a parseable body.`,
        path: response.url,
      },
      response.status,
    );
  }

  if (!response.ok || payload.success === false) {
    throw new ApiError(
      payload.error ?? {
        code: 'UNKNOWN_ERROR',
        message: `Request failed with status ${response.status}.`,
        path: response.url,
      },
      response.status,
    );
  }

  return { items: payload.data ?? [], page: payload.meta?.page };
}

/**
 * Download a file endpoint (report exports) as a blob and hand it to the
 * browser. The server sets `Content-Disposition`, so the browser keeps the
 * filename it generated — we never build one on the client.
 */
export async function downloadFile(path: string, fallbackName: string): Promise<void> {
  let response: Response;
  try {
    response = await fetch(`${BASE_URL}${path}`);
  } catch {
    throw new NetworkError('Could not reach the ModelTrial API to download the file.');
  }

  if (!response.ok) {
    const raw = await response.text();
    let payload: Envelope<unknown> | undefined;
    try {
      payload = JSON.parse(raw) as Envelope<unknown>;
    } catch {
      payload = undefined;
    }
    throw new ApiError(
      payload?.error ?? {
        code: 'DOWNLOAD_FAILED',
        message: `Download failed with status ${response.status}.`,
        path: response.url,
      },
      response.status,
    );
  }

  const blob = await response.blob();
  const disposition = response.headers.get('Content-Disposition') ?? '';
  const match = /filename="?([^";]+)"?/i.exec(disposition);
  const filename = match?.[1] ?? fallbackName;

  const url = URL.createObjectURL(blob);
  const anchor = document.createElement('a');
  anchor.href = url;
  anchor.download = filename;
  document.body.appendChild(anchor);
  anchor.click();
  anchor.remove();
  URL.revokeObjectURL(url);
}

/** Absolute URL for an endpoint that must be opened directly (SSE stream). */
export function streamUrl(path: string, query?: RequestOptions['query']): string {
  return buildUrl(path, query);
}
