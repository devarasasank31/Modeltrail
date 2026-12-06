/**
 * One function per REST endpoint, so call sites stay declarative and the URL
 * surface lives in exactly one file that mirrors the Java controllers.
 */

import { downloadFile, request, requestPage } from './client';
import type {
  ComparisonResult,
  DashboardStats,
  DiffResponse,
  ExperimentRequest,
  ExperimentResponse,
  ExperimentSummary,
  HealthReport,
  LogPage,
  LogStreamType,
  ProviderSummary,
  RawTestOutput,
  Report,
  RunDetail,
  ValidateRequest,
  ValidateResponse,
} from './types';

/**
 * Every read endpoint takes an optional `AbortSignal` so hooks can cancel
 * in-flight requests when a component unmounts or its inputs change.
 */
export type Signal = AbortSignal;

// ---- health ---------------------------------------------------------------

export const getHealth = (signal?: Signal) =>
  request<HealthReport>('/api/health', { signal });

// ---- dashboard ------------------------------------------------------------

export const getDashboardStats = (signal?: Signal) =>
  request<DashboardStats>('/api/dashboard/stats', { signal });

// ---- experiments ----------------------------------------------------------

export interface ExperimentListParams {
  search?: string;
  status?: string;
  page?: number;
  size?: number;
}

export function listExperiments(params: ExperimentListParams = {}, signal?: Signal) {
  return requestPage<ExperimentSummary>('/api/experiments', {
    signal,
    query: {
      search: params.search,
      status: params.status,
      page: params.page ?? 0,
      size: params.size ?? 20,
    },
  });
}

export const getExperiment = (id: number, signal?: Signal) =>
  request<ExperimentResponse>(`/api/experiments/${id}`, { signal });

export const createExperiment = (body: ExperimentRequest) =>
  request<ExperimentResponse>('/api/experiments', { method: 'POST', body });

export const updateExperiment = (id: number, body: ExperimentRequest) =>
  request<ExperimentResponse>(`/api/experiments/${id}`, { method: 'PUT', body });

export const deleteExperiment = (id: number) =>
  request<void>(`/api/experiments/${id}`, { method: 'DELETE' });

export const duplicateExperiment = (id: number, name?: string) =>
  request<ExperimentResponse>(`/api/experiments/${id}/duplicate`, {
    method: 'POST',
    query: { name },
  });

// ---- runs -----------------------------------------------------------------

export const launchRuns = (experimentId: number) =>
  request<RunDetail[]>(`/api/experiments/${experimentId}/runs`, { method: 'POST' });

export const listRuns = (experimentId: number, signal?: Signal) =>
  request<RunDetail[]>(`/api/experiments/${experimentId}/runs`, { signal });

export const getRun = (id: number, signal?: Signal) =>
  request<RunDetail>(`/api/runs/${id}`, { signal });

export const cancelRun = (id: number) =>
  request<RunDetail>(`/api/runs/${id}/cancel`, { method: 'POST' });

export const retryRun = (id: number) =>
  request<RunDetail>(`/api/runs/${id}/retry`, { method: 'POST' });

export const completeRunManually = (id: number, notes?: string) =>
  request<RunDetail>(`/api/runs/${id}/complete`, {
    method: 'POST',
    body: notes ? { notes } : {},
  });

export interface LogParams {
  stream?: LogStreamType;
  search?: string;
  page?: number;
  size?: number;
}

export function getRunLogs(id: number, params: LogParams = {}, signal?: Signal) {
  return request<LogPage>(`/api/runs/${id}/logs`, {
    signal,
    query: {
      stream: params.stream,
      search: params.search,
      page: params.page ?? 0,
      size: params.size ?? 200,
    },
  });
}

export const getRunDiff = (id: number, signal?: Signal) =>
  request<DiffResponse>(`/api/runs/${id}/diff`, { signal });

export const getRawTestOutput = (id: number, signal?: Signal) =>
  request<RawTestOutput>(`/api/runs/${id}/logs/raw-test-output`, { signal });

// ---- comparison -----------------------------------------------------------

export function getComparison(
  experimentId: number,
  runIds?: number[],
  signal?: Signal,
) {
  return request<ComparisonResult>(`/api/experiments/${experimentId}/comparison`, {
    signal,
    // Spring binds a comma-separated value to `List<Long> run`.
    query: runIds?.length ? { run: runIds.join(',') } : undefined,
  });
}

// ---- reports --------------------------------------------------------------

export const getReport = (experimentId: number, signal?: Signal) =>
  request<Report>(`/api/experiments/${experimentId}/report`, { signal });

export const downloadReportMarkdown = (experimentId: number, fallbackName: string) =>
  downloadFile(`/api/experiments/${experimentId}/report/markdown`, fallbackName);

export const downloadReportJson = (experimentId: number, fallbackName: string) =>
  downloadFile(`/api/experiments/${experimentId}/report/json`, fallbackName);

// ---- providers ------------------------------------------------------------

export const listProviders = (signal?: Signal) =>
  request<ProviderSummary[]>('/api/providers', { signal });

export const validateProvider = (body: ValidateRequest) =>
  request<ValidateResponse>('/api/providers/validate', { method: 'POST', body });
