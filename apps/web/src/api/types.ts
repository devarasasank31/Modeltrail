/**
 * TypeScript mirror of the ModelTrial API response model.
 *
 * These shapes are copied field-for-field from the Java records in
 * `services/api` so that a server-side rename surfaces as a compile error here
 * rather than as `undefined` in the UI. Enums are string unions for the same
 * reason: an unknown value from a newer server fails loudly in development.
 */

// ---- enums ----------------------------------------------------------------

export type ExperimentStatus =
  | 'DRAFT'
  | 'RUNNING'
  | 'COMPLETED'
  | 'FAILED'
  | 'ARCHIVED';

export type RunStatus =
  | 'PENDING'
  | 'QUEUED'
  | 'PREPARING'
  | 'RUNNING'
  | 'VALIDATING'
  | 'COMPLETED'
  | 'FAILED'
  | 'TIMED_OUT'
  | 'CANCELLED';

export type ChangeType = 'ADDED' | 'REMOVED' | 'MODIFIED' | 'RENAMED';

export type LogStreamType =
  | 'SYSTEM'
  | 'STDOUT'
  | 'STDERR'
  | 'VALIDATION_OUT'
  | 'VALIDATION_ERR';

export type MetricAvailability = 'AVAILABLE' | 'UNAVAILABLE' | 'NOT_APPLICABLE';

export type ParserStatus = 'PARSED' | 'UNPARSED' | 'NOT_CONFIGURED' | 'NOT_RUN';

// ---- envelope -------------------------------------------------------------

export interface PageMeta {
  page: number;
  size: number;
  total: number;
  hasMore: boolean;
}

export interface FieldError {
  field: string;
  message: string;
}

export interface ApiErrorPayload {
  code: string;
  message: string;
  path: string;
  fieldErrors?: FieldError[];
}

export interface ResponseMeta {
  timestamp: string;
  page?: PageMeta;
}

export interface Envelope<T> {
  success: boolean;
  data?: T;
  meta?: ResponseMeta;
  error?: ApiErrorPayload;
}

// ---- health ---------------------------------------------------------------

export interface HealthReport {
  status: string;
  version?: string;
  uptimeMs?: number;
  database?: string;
  checks?: Array<{ name: string; status: string; detail?: string }>;
}

// ---- experiments ----------------------------------------------------------

export interface ModelConfigurationRequest {
  provider: string;
  modelIdentifier: string;
  displayName?: string;
  executionTimeoutMs?: number | null;
  configurationReference?: string | null;
}

export interface ExperimentRequest {
  name: string;
  description?: string | null;
  taskTitle: string;
  taskDescription?: string | null;
  repositoryPath: string;
  baseBranch?: string | null;
  baseCommit?: string | null;
  testCommand?: string | null;
  buildCommand?: string | null;
  lintCommand?: string | null;
  customValidationCommand?: string | null;
  maxExecutionTimeMs?: number | null;
  maxOutputBytes?: number | null;
  executionConsent: boolean;
  modelConfigurations: ModelConfigurationRequest[];
}

export interface ModelConfigurationResponse {
  id: number;
  provider: string;
  modelIdentifier: string;
  displayName: string;
  executionTimeoutMs?: number | null;
  configurationReference?: string | null;
}

export interface RunSummary {
  id: number;
  modelConfigurationId: number;
  displayName: string;
  provider: string;
  modelIdentifier: string;
  status: RunStatus;
  attempt: number;
  startedAt?: string | null;
  completedAt?: string | null;
  durationMs?: number | null;
  statusDetail?: string | null;
  errorMessage?: string | null;
}

export interface ExperimentResponse {
  id: number;
  name: string;
  description?: string | null;
  taskTitle: string;
  taskDescription?: string | null;
  repositoryPath: string;
  baseBranch: string;
  baseCommit?: string | null;
  status: ExperimentStatus;
  executionConsent: boolean;
  testCommand?: string | null;
  buildCommand?: string | null;
  lintCommand?: string | null;
  customValidationCommand?: string | null;
  maxExecutionTimeMs: number;
  maxOutputBytes: number;
  createdAt: string;
  updatedAt: string;
  modelConfigurations: ModelConfigurationResponse[];
  runs: RunSummary[];
  runCount: number;
}

export interface ExperimentSummary {
  id: number;
  name: string;
  taskTitle?: string | null;
  status: ExperimentStatus;
  repositoryPath: string;
  modelCount: number;
  runCount: number;
  completedRunCount: number;
  createdAt: string;
  updatedAt: string;
}

// ---- runs -----------------------------------------------------------------

export interface TestDetail {
  totalTests?: number | null;
  passedTests?: number | null;
  failedTests?: number | null;
  skippedTests?: number | null;
  durationMs?: number | null;
  exitCode?: number | null;
  parserStatus: ParserStatus;
  parserName?: string | null;
  rawOutputAvailable: boolean;
  rawOutputTruncated: boolean;
  passRate?: number | null;
}

export interface BuildDetail {
  success?: boolean | null;
  durationMs?: number | null;
  exitCode?: number | null;
  command?: string | null;
  lintSuccess?: boolean | null;
  lintDurationMs?: number | null;
  lintExitCode?: number | null;
  lintFindings?: number | null;
  outputAvailable: boolean;
}

export interface ChangeDetail {
  filePath: string;
  changeType: ChangeType;
  additions: number;
  deletions: number;
  category: string;
}

export interface MetricDetail {
  metricName: string;
  metricValue?: number | null;
  availability: MetricAvailability;
  evidenceSource?: string | null;
  unavailableReason?: string | null;
}

export interface RunDetail {
  id: number;
  experimentId: number;
  experimentName: string;
  modelConfigurationId: number;
  provider: string;
  modelIdentifier: string;
  displayName: string;
  status: RunStatus;
  attempt: number;
  statusDetail?: string | null;
  errorMessage?: string | null;
  baselineCommit?: string | null;
  resultCommit?: string | null;
  worktreePath?: string | null;
  queuedAt?: string | null;
  startedAt?: string | null;
  completedAt?: string | null;
  durationMs?: number | null;
  exitCode?: number | null;
  cancelRequested: boolean;
  tests?: TestDetail | null;
  build?: BuildDetail | null;
  changes: ChangeDetail[];
  metrics: MetricDetail[];
}

export interface LogLine {
  id?: number | null;
  seq: number;
  stream: string;
  message: string;
  timestamp: string;
}

export interface LogPage {
  lines: LogLine[];
  total: number;
  page: number;
  size: number;
}

export interface DiffResponse {
  runId: number;
  baselineCommit?: string | null;
  unifiedDiff: string;
  changes: ChangeDetail[];
  available: boolean;
  reason?: string | null;
}

export interface RawTestOutput {
  available: boolean;
  reason?: string;
  truncated?: boolean;
  parserStatus?: string;
  output?: string;
}

// ---- comparison -----------------------------------------------------------

export interface MetricValue {
  value?: number | null;
  availability: string;
  display: string;
  evidenceSource?: string | null;
}

export interface MetricRow {
  metric: string;
  label: string;
  unit?: string | null;
  direction: string;
  comparable: boolean;
  exclusionReason?: string | null;
  values: Record<string, MetricValue>;
  winners: number[];
}

export interface ModelComparison {
  runId: number;
  modelConfigurationId: number;
  provider: string;
  modelIdentifier: string;
  displayName: string;
  status: RunStatus;
  attempt: number;
  durationMs?: number | null;
  exitCode?: number | null;
  errorMessage?: string | null;
  score?: number | null;
  scoreNotes: string[];
  rank?: number | null;
}

export interface Winner {
  declared: boolean;
  runId?: number | null;
  displayName?: string | null;
  reason: string;
  marginPercent: number;
}

export interface ComparisonResult {
  experimentId: number;
  experimentName: string;
  taskTitle?: string | null;
  baselineCommit?: string | null;
  models: ModelComparison[];
  metrics: MetricRow[];
  verdict: Winner;
  limitations: string[];
}

// ---- dashboard ------------------------------------------------------------

export interface ModelFrequency {
  provider: string;
  modelIdentifier: string;
  displayName: string;
  runCount: number;
}

export interface RecentExperiment {
  id: number;
  name: string;
  taskTitle?: string | null;
  status: ExperimentStatus;
  modelCount: number;
  runCount: number;
  createdAt: string;
  updatedAt: string;
}

export interface LatestResult {
  experimentId: number;
  experimentName: string;
  runId: number;
  displayName: string;
  status: RunStatus;
  testPassRate?: number | null;
  durationMs?: number | null;
  completedAt?: string | null;
}

export interface DashboardStats {
  totalExperiments: number;
  completedExperiments: number;
  runningExperiments: number;
  totalRuns: number;
  successfulRuns: number;
  failedRuns: number;
  averageTestPassRate?: number | null;
  testPassRateSampleSize: number;
  averageDurationMs?: number | null;
  durationSampleSize: number;
  topModels: ModelFrequency[];
  recentExperiments: RecentExperiment[];
  latestResults: LatestResult[];
}

// ---- providers ------------------------------------------------------------

export interface ProviderSummary {
  provider: string;
  displayName: string;
  automated: boolean;
  producesCodeChanges: boolean;
  reportsTokenUsage: boolean;
  reportsCost: boolean;
  supportsLiveOutput: boolean;
  notes: string[];
}

export interface ValidateRequest {
  provider: string;
  configuration: Record<string, string>;
}

export interface ValidateResponse {
  provider: string;
  valid: boolean;
  problems: string[];
  maskedConfiguration: Record<string, string>;
}

// ---- reports --------------------------------------------------------------

export interface TestReport {
  total?: number | null;
  passed?: number | null;
  failed?: number | null;
  skipped?: number | null;
  durationMs?: number | null;
  parserStatus?: string | null;
  parserName?: string | null;
  passRate?: number | null;
}

export interface BuildReport {
  success?: boolean | null;
  durationMs?: number | null;
  exitCode?: number | null;
  lintSuccess?: boolean | null;
  lintFindings?: number | null;
}

export interface ChangeReport {
  path: string;
  changeType: string;
  additions: number;
  deletions: number;
  category: string;
}

export interface MetricReport {
  name: string;
  value?: number | null;
  availability: string;
  evidenceSource?: string | null;
  unavailableReason?: string | null;
  display: string;
}

export interface RunReport {
  runId: number;
  provider: string;
  modelIdentifier: string;
  displayName: string;
  status: RunStatus;
  attempt: number;
  baselineCommit?: string | null;
  resultCommit?: string | null;
  startedAt?: string | null;
  completedAt?: string | null;
  durationMs?: number | null;
  exitCode?: number | null;
  errorMessage?: string | null;
  tests?: TestReport | null;
  build?: BuildReport | null;
  changes: ChangeReport[];
  metrics: Record<string, MetricReport>;
}

export interface ReportExperimentSummary {
  id: number;
  name: string;
  description?: string | null;
  taskTitle: string;
  taskDescription?: string | null;
  repositoryName: string;
  baseBranch: string;
  baseCommit?: string | null;
  status: string;
  createdAt: string;
  models: string[];
  testCommand?: string | null;
  buildCommand?: string | null;
  lintCommand?: string | null;
}

export interface Report {
  generatedAt: string;
  experiment: ReportExperimentSummary;
  runs: RunReport[];
  comparison: ComparisonResult;
  limitations: string[];
}
