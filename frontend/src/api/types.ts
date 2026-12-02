export interface Page<T> {
  content: T[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
}

export interface User {
  id: string;
  email: string;
  fullName: string;
  status: string;
  emailVerifiedAt: string | null;
  lastLoginAt: string | null;
  createdAt: string;
}

export type Role = 'OWNER' | 'ADMIN' | 'MEMBER' | 'VIEWER';

export interface Organization {
  id: string;
  name: string;
  slug: string;
  description: string | null;
  status: string;
  myRole: Role;
  createdAt: string;
}

export interface OrgAccess {
  organizationId: string;
  role: Role;
  permissions: string[];
}

export interface Member {
  memberId: string;
  userId: string;
  email: string;
  fullName: string;
  roleId: string;
  role: Role;
  status: 'INVITED' | 'ACTIVE' | 'REMOVED';
  joinedAt: string | null;
}

export type Environment = 'DEVELOPMENT' | 'TESTING' | 'STAGING' | 'PRODUCTION' | 'OTHER';

export interface Project {
  id: string;
  name: string;
  description: string | null;
  techStack: string | null;
  environment: Environment | null;
  region: string | null;
  applicationType: string | null;
  status: 'ACTIVE' | 'ARCHIVED';
  serviceCount: number;
  connectedServiceCount: number;
  createdAt: string;
  updatedAt: string;
}

export type Technology =
  | 'JAVA_SPRING_BOOT'
  | 'PYTHON'
  | 'NODEJS'
  | 'DOTNET'
  | 'GO'
  | 'CUSTOM_REST'
  | 'OPENTELEMETRY'
  | 'OTHER';

export type IntegrationType = 'JAVA_AGENT' | 'REST_API' | 'OTLP';

export type ConnectionStatus = 'NOT_CONNECTED' | 'WAITING_FOR_DATA' | 'CONNECTED' | 'CONNECTION_ERROR' | 'DISABLED';

export interface ServiceConnection {
  integrationType: IntegrationType | null;
  status: ConnectionStatus;
  firstTelemetryAt: string | null;
  lastTelemetryAt: string | null;
  lastError: string | null;
}

export interface AppService {
  id: string;
  projectId: string;
  projectName: string;
  name: string;
  description: string | null;
  technology: Technology | null;
  status: 'ACTIVE' | 'ARCHIVED';
  connection: ServiceConnection | null;
  createdAt: string;
}

export interface IntegrationStatus {
  serviceId: string;
  integrationType: IntegrationType | null;
  status: ConnectionStatus;
  firstTelemetryAt: string | null;
  lastTelemetryAt: string | null;
  lastError: string | null;
  receivingNow: boolean;
  usableKeys: number;
  nextStep: string;
}

export interface InstructionStep {
  title: string;
  description: string;
  snippet: string | null;
}

export interface Instructions {
  type: IntegrationType;
  available: boolean;
  unavailableReason: string | null;
  endpoint: string | null;
  steps: InstructionStep[];
}

export interface Credential {
  id: string;
  projectId: string;
  serviceId: string | null;
  name: string;
  keyPrefix: string;
  status: 'ACTIVE' | 'REVOKED' | 'EXPIRED';
  expiresAt: string | null;
  revokedAt: string | null;
  lastUsedAt: string | null;
  rotatedFromId: string | null;
  createdAt: string;
}

export interface IssuedCredential {
  credential: Credential;
  key: string;
  notice: string;
}

// ---------------------------------------------------------------- monitoring

export type HealthStatus = 'HEALTHY' | 'WARNING' | 'CRITICAL' | 'NO_DATA';

export interface HealthAssessment {
  status: HealthStatus;
  reasons: string[];
}

export interface Window {
  from: string;
  to: string;
  stepSeconds: number;
}

export interface ServiceOverview {
  serviceId: string;
  serviceName: string;
  projectId: string;
  projectName: string;
  connectionStatus: ConnectionStatus;
  lastTelemetryAt: string | null;
  requests: number;
  requestsPerSecond: number | null;
  errorRate: number | null;
  p95Ms: number | null;
  health: HealthAssessment;
}

export interface DatabaseTotals {
  calls: number;
  errors: number;
  errorRate: number | null;
  slowCalls: number;
  p95Ms: number | null;
  health: HealthAssessment;
}

export interface OrganizationOverview {
  window: Window;
  services: number;
  connectedServices: number;
  requests: number;
  requestsPerSecond: number | null;
  errorRate: number | null;
  p95Ms: number | null;
  servicesByHealth: Partial<Record<HealthStatus, number>>;
  database: DatabaseTotals;
  attention: ServiceOverview[];
  allServices: ServiceOverview[];
}

export interface ServiceSummary {
  serviceId: string;
  serviceName: string;
  connectionStatus: ConnectionStatus;
  lastTelemetryAt: string | null;
  window: Window;
  requests: number;
  requestsPerSecond: number | null;
  serverErrors: number;
  clientErrors: number;
  errorRate: number | null;
  avgMs: number | null;
  p50Ms: number | null;
  p95Ms: number | null;
  p99Ms: number | null;
  maxMs: number | null;
  statusClasses: Record<string, number>;
  health: HealthAssessment;
}

export interface SeriesPoint {
  time: string;
  requests: number;
  requestsPerSecond: number | null;
  serverErrors: number;
  clientErrors: number;
  errorRate: number | null;
  avgMs: number | null;
  p50Ms: number | null;
  p95Ms: number | null;
  p99Ms: number | null;
}

export interface TimeSeries {
  serviceId: string;
  method: string | null;
  route: string | null;
  window: Window;
  points: SeriesPoint[];
}

export interface EndpointView {
  method: string;
  route: string;
  requests: number;
  requestsPerSecond: number | null;
  serverErrors: number;
  clientErrors: number;
  errorRate: number | null;
  avgMs: number | null;
  p50Ms: number | null;
  p95Ms: number | null;
  p99Ms: number | null;
  maxMs: number | null;
  lastSeen: string | null;
}

export interface EndpointList {
  serviceId: string;
  window: Window;
  sort: string;
  totalEndpoints: number;
  endpoints: EndpointView[];
}

export interface RuntimePoint {
  time: string;
  cpuUtilization: number | null;
  heapUsedBytes: number | null;
  heapLimitBytes: number | null;
  threads: number | null;
  loadedClasses: number | null;
}

export interface RuntimeMetrics {
  serviceId: string;
  window: Window;
  available: boolean;
  metricNames: string[];
  points: RuntimePoint[];
}

export interface DbBreakdown {
  dbSystem: string;
  operationType: string;
  calls: number;
  errors: number;
  totalMs: number;
  shareOfTime: number | null;
}

export interface DatabaseSummary {
  serviceId: string;
  window: Window;
  slowThresholdMs: number;
  calls: number;
  callsPerSecond: number | null;
  errors: number;
  errorRate: number | null;
  slowCalls: number;
  totalMs: number;
  avgMs: number | null;
  p50Ms: number | null;
  p95Ms: number | null;
  p99Ms: number | null;
  maxMs: number | null;
  breakdown: DbBreakdown[];
  health: HealthAssessment;
}

export interface DbOperation {
  dbSystem: string | null;
  operationType: string | null;
  operation: string;
  table: string | null;
  calls: number;
  callsPerSecond: number | null;
  errors: number;
  errorRate: number | null;
  slowCalls: number;
  totalMs: number;
  shareOfTime: number | null;
  avgMs: number | null;
  p50Ms: number | null;
  p95Ms: number | null;
  p99Ms: number | null;
  maxMs: number | null;
  lastSeen: string | null;
  slowestTraceId: string | null;
}

export interface DbOperationList {
  serviceId: string;
  window: Window;
  sort: string;
  slowThresholdMs: number;
  totalOperations: number;
  operations: DbOperation[];
}

export interface DbSeriesPoint {
  time: string;
  calls: number;
  callsPerSecond: number | null;
  errors: number;
  slowCalls: number;
  avgMs: number | null;
  p50Ms: number | null;
  p95Ms: number | null;
  p99Ms: number | null;
}

export interface DbSeries {
  serviceId: string;
  operation: string | null;
  window: Window;
  slowThresholdMs: number;
  points: DbSeriesPoint[];
}

export interface DbCall {
  occurredAt: string;
  dbSystem: string | null;
  operationType: string | null;
  operation: string;
  table: string | null;
  durationMs: number;
  error: boolean;
  errorMessage: string | null;
  traceId: string | null;
  spanId: string | null;
}

export interface DbCallList {
  serviceId: string;
  window: Window;
  minDurationMs: number;
  errorsOnly: boolean;
  calls: DbCall[];
}

export interface PoolPoint {
  time: string;
  used: number | null;
  idle: number | null;
  max: number | null;
  pending: number | null;
  peakUsed: number | null;
}

export interface ConnectionPool {
  serviceId: string;
  window: Window;
  available: boolean;
  pools: string[];
  points: PoolPoint[];
}

// ------------------------------------------------------------------ logs and traces

export interface LogEntry {
  id: string;
  serviceId: string;
  serviceName: string;
  occurredAt: string;
  level: string;
  message: string;
  logger: string | null;
  traceId: string | null;
  spanId: string | null;
  attributes: Record<string, unknown> | null;
}

export interface LogPage {
  window: Window;
  logs: LogEntry[];
  nextCursor: string | null;
}

export interface LogBucket {
  time: string;
  total: number;
  byLevel: Record<string, number>;
}

export interface LogHistogram {
  window: Window;
  buckets: LogBucket[];
}

export interface TraceSummary {
  traceId: string;
  startTime: string;
  durationMs: number;
  spans: number;
  errorSpans: number;
  services: number;
  rootName: string | null;
  entryName: string | null;
  rootServiceId: string | null;
  rootServiceName: string | null;
  complete: boolean;
}

export interface TracePage {
  window: Window;
  sort: string;
  traces: TraceSummary[];
  nextCursor: string | null;
}

export interface SpanView {
  spanId: string;
  parentSpanId: string | null;
  serviceId: string;
  serviceName: string;
  name: string;
  kind: string;
  startTime: string;
  offsetMs: number;
  durationMs: number;
  status: string;
  statusMessage: string | null;
  depth: number;
  orphan: boolean;
  attributes: Record<string, unknown> | null;
}

export interface TraceDetail {
  traceId: string;
  startTime: string;
  durationMs: number;
  spanCount: number;
  errorSpans: number;
  services: string[];
  complete: boolean;
  truncated: boolean;
  spans: SpanView[];
  logs: LogEntry[];
}

// ------------------------------------------------------------------------ anomalies

export type Severity = 'critical' | 'high' | 'medium' | 'low';

export interface Anomaly {
  id: string;
  serviceId: string;
  serviceName: string;
  projectId: string;
  metric: string;
  scope: string;
  type: string;
  severity: Severity;
  observed: number;
  expected: number | null;
  score: number;
  reason: string | null;
  detectedAt: string;
  lastSeenAt: string | null;
  windowStart: string;
  windowEnd: string;
  occurrences: number;
  status: 'open' | 'linked' | 'dismissed' | 'resolved';
  resolvedAt: string | null;
}

export interface AnomalyPage {
  window: Window;
  anomalies: Anomaly[];
  nextCursor: string | null;
}

export interface DetectionStatus {
  enabled: boolean;
  lastRunAt: string | null;
  lastSuccessAt: string | null;
  lastError: string | null;
  servicesEvaluated: number;
  seriesEvaluated: number;
  seriesSkipped: number;
  skipReasons: Record<string, number>;
  anomaliesFound: number;
  incidentsCreated: number;
  /** Series that moved away from the last hours but match the same time yesterday or last week. */
  seriesUsualForTimeOfDay?: number;
}

// ------------------------------------------------------------------------ incidents

export type IncidentStatus = 'open' | 'investigating' | 'acknowledged' | 'resolved' | 'closed';

export interface IncidentSummary {
  id: string;
  projectId: string;
  projectName: string;
  serviceId: string | null;
  serviceName: string | null;
  title: string;
  summary: string | null;
  severity: Severity;
  status: IncidentStatus;
  source: 'automatic' | 'manual';
  detectedAt: string;
  acknowledgedAt: string | null;
  resolvedAt: string | null;
  closedAt: string | null;
  assignedTo: string | null;
  assigneeName: string | null;
  createdBy: string | null;
  resolutionNotes: string | null;
  updatedAt: string;
  anomalyCount: number;
}

export interface IncidentPage {
  from: string;
  to: string;
  incidents: IncidentSummary[];
  nextCursor: string | null;
}

export interface LinkedAnomaly {
  id: string;
  serviceId: string;
  serviceName: string;
  metric: string;
  scope: string;
  type: string;
  severity: Severity;
  observed: number;
  expected: number | null;
  score: number;
  reason: string | null;
  detectedAt: string;
  lastSeenAt: string | null;
  windowStart: string;
  windowEnd: string;
  status: string;
  occurrences: number;
}

export interface TimelineEvent {
  id: string;
  type: string;
  actorId: string | null;
  actorName: string | null;
  oldValue: string | null;
  newValue: string | null;
  details: Record<string, unknown> | null;
  at: string;
}

export interface IncidentComment {
  id: string;
  authorId: string;
  authorName: string;
  body: string;
  createdAt: string;
  updatedAt: string;
}

export interface Evidence {
  from: string;
  to: string;
  logs: LogEntry[];
  slowestTraces: TraceSummary[];
  errorTraces: TraceSummary[];
  slowestQueries: DbOperation[];
}

export interface IncidentDetail {
  incident: IncidentSummary;
  affectedServices: string[];
  anomalies: LinkedAnomaly[];
  timeline: TimelineEvent[];
  comments: IncidentComment[];
  evidence: Evidence;
}

export interface Hypothesis {
  code: string;
  title: string;
  summary: string;
  confidence: number;
  confidenceLabel: 'likely' | 'possible' | 'weak';
  serviceName: string | null;
  observations: string[];
  against: string[];
  steps: string[];
  traceIds: string[];
  operation: string | null;
  logMessage: string | null;
  dependency: string | null;
  /** Recent-deployment hypotheses: the version that went live, the one before, and its commit. */
  version: string | null;
  previousVersion: string | null;
  commitSha: string | null;
}

export interface SimilarIncident {
  incidentId: string | null;
  title: string;
  severity: string | null;
  status: string | null;
  resolvedAt: string | null;
  similarity: number;
  sharedTerms: string[];
  resolutionNotes: string | null;
}

export interface Analysis {
  incidentId: string;
  analyzedAt: string | null;
  period: { from: string; to: string } | null;
  baseline: { from: string; to: string } | null;
  hypotheses: Hypothesis[];
  similarIncidents: SimilarIncident[];
  note: string;
}

// --------------------------------------------------------------------------- alerts

export type AlertMetric =
  | 'error_rate'
  | 'availability'
  | 'p95_latency'
  | 'p99_latency'
  | 'avg_latency'
  | 'request_rate'
  | 'db_duration'
  | 'service_unavailable'
  | 'incident_opened'
  | 'slo_burn_rate';

export interface ChannelRef {
  id: string;
  name: string;
  type: string;
}

export interface AlertRule {
  id: string;
  name: string;
  description: string | null;
  metric: AlertMetric;
  metricLabel: string;
  unit: string;
  operator: 'gt' | 'gte' | 'lt' | 'lte' | null;
  threshold: number | null;
  windowSeconds: number;
  severity: Severity;
  enabled: boolean;
  minRequests: number;
  notifyOnResolve: boolean;
  projectId: string | null;
  projectName: string | null;
  serviceId: string | null;
  serviceName: string | null;
  firing: number;
  channels: ChannelRef[];
  lastEvaluatedAt: string | null;
  createdAt: string;
  updatedAt: string;
  sloId: string | null;
  sloName: string | null;
}

export interface AlertRuleInput {
  name: string;
  description?: string;
  metric: AlertMetric;
  operator?: string;
  threshold?: number;
  windowSeconds: number;
  severity: Severity;
  enabled: boolean;
  minRequests: number;
  notifyOnResolve: boolean;
  projectId?: string;
  serviceId?: string;
  channelIds: string[];
  sloId?: string;
}

export interface NotificationChannel {
  id: string;
  name: string;
  type: 'email' | 'webhook' | 'slack';
  target: string;
  enabled: boolean;
  lastDeliveryAt: string | null;
  lastDeliveryStatus: 'sent' | 'failed' | null;
  rules: number;
  createdAt: string;
}

export interface Delivery {
  id: string;
  alertEventId: string | null;
  channelId: string | null;
  channelName: string | null;
  channelType: string;
  destination: string;
  kind: 'firing' | 'resolved' | 'test';
  status: 'pending' | 'sent' | 'failed';
  attempts: number;
  error: string | null;
  sentAt: string | null;
  createdAt: string;
}

export interface AlertEvent {
  id: string;
  ruleId: string;
  ruleName: string;
  metric: string;
  serviceId: string | null;
  serviceName: string | null;
  incidentId: string | null;
  incidentTitle: string | null;
  state: 'firing' | 'resolved';
  severity: Severity;
  observedValue: number | null;
  threshold: number | null;
  message: string;
  startedAt: string;
  lastValueAt: string | null;
  resolvedAt: string | null;
  notifications: Delivery[];
}

export interface AlertEventPage {
  from: string;
  to: string;
  events: AlertEvent[];
  nextCursor: string | null;
}

export interface EvaluatorStatus {
  enabled: boolean;
  lastRunAt: string | null;
  lastSuccessAt: string | null;
  lastError: string | null;
  rulesEvaluated: number;
  alertsOpened: number;
  alertsResolved: number;
  notificationsSent: number;
}

// ------------------------------------------------------------------------ analytics

export interface ServiceEndpoint {
  serviceId: string;
  serviceName: string;
  endpoint: EndpointView;
}

export interface EndpointRanking {
  window: Window;
  sort: string;
  totalEndpoints: number;
  endpoints: ServiceEndpoint[];
}

export interface Durations {
  averageSeconds: number | null;
  medianSeconds: number | null;
  count: number;
}

export interface IncidentAnalytics {
  from: string;
  to: string;
  stepSeconds: number;
  opened: number;
  automatic: number;
  resolved: number;
  activeNow: number;
  bySeverity: { critical: number; high: number; medium: number; low: number };
  timeToAcknowledge: Durations;
  timeToResolve: Durations;
  series: { time: string; opened: number; resolved: number }[];
  services: { serviceId: string; serviceName: string; incidents: number }[];
  anomalies: { metric: string; total: number; serious: number }[];
  causes: { code: string; title: string; incidents: number }[];
  alerts: {
    ruleId: string;
    ruleName: string;
    severity: string;
    fired: number;
    averageDurationSeconds: number | null;
  }[];
}

export interface Reliability {
  from: string;
  to: string;
  services: {
    serviceId: string;
    serviceName: string;
    projectName: string;
    requests: number;
    availability: number | null;
    errorRate: number | null;
    p95Ms: number | null;
    incidents: number;
    anomalies: number;
  }[];
}

// ------------------------------------------------------------------------- settings

export interface RetentionType {
  dataType: string;
  label: string;
  retentionDays: number;
  defaultDays: number;
  custom: boolean;
  rows: number | null;
  rowsCapped: boolean;
  oldest: string | null;
}

export interface AuditEntry {
  id: string;
  actorId: string | null;
  actorEmail: string | null;
  action: string;
  resourceType: string;
  resourceId: string | null;
  ipAddress: string | null;
  detailsJson: string | null;
  createdAt: string;
}

// ------------------------------------------------------------------------- deployments

export type DeploymentSource = 'detected' | 'api' | 'manual';

export interface Deployment {
  id: string;
  serviceId: string;
  serviceName: string;
  projectId: string;
  version: string;
  previousVersion: string | null;
  environment: string | null;
  source: DeploymentSource;
  description: string | null;
  commitSha: string | null;
  deployedAt: string;
  lastSeenAt: string | null;
  createdAt: string;
}

export interface DeploymentList {
  from: string;
  to: string;
  deployments: Deployment[];
}

export interface DeploymentInput {
  version: string;
  environment?: string;
  description?: string;
  commitSha?: string;
  deployedAt?: string;
}

// ------------------------------------------------------------------------- dependency map

export type DependencyNodeType = 'SERVICE' | 'DATABASE' | 'EXTERNAL' | 'MESSAGING';

export interface DependencyNode {
  id: string;
  type: DependencyNodeType;
  name: string;
  serviceId: string | null;
  projectId: string | null;
  detail: string | null;
}

export interface DependencyEdge {
  source: string;
  target: string;
  calls: number;
  callsPerMinute: number;
  errors: number;
  errorRate: number | null;
  p95Ms: number | null;
  avgMs: number | null;
}

export interface DependencyMap {
  from: string;
  to: string;
  nodes: DependencyNode[];
  edges: DependencyEdge[];
}

// --------------------------------------------------------------------------- service level objectives

export type SloStatus = 'healthy' | 'at_risk' | 'breached' | 'no_data';
export type SloObjective = 'availability' | 'latency';

export interface SloHealth {
  status: SloStatus;
  windowStart: string;
  windowEnd: string;
  dataSince: string | null;
  validRequests: number;
  badRequests: number;
  /** Share of good requests, 0–1. */
  sli: number | null;
  /** Share of the error budget left: 1 untouched, 0 spent, below 0 overspent. */
  budgetRemaining: number | null;
  badRequestsLeft: number;
  burnRate1h: number | null;
  burnRate6h: number | null;
  burnRate24h: number | null;
  hoursToExhaustion: number | null;
}

export interface Slo {
  id: string;
  name: string;
  description: string | null;
  projectId: string;
  projectName: string;
  serviceId: string;
  serviceName: string;
  objective: SloObjective;
  objectiveText: string;
  targetPercent: number;
  latencyThresholdMs: number | null;
  windowDays: number;
  httpMethod: string | null;
  routeTemplate: string | null;
  alertRules: number;
  createdAt: string;
  updatedAt: string;
  health: SloHealth;
}

export interface SloList {
  slos: Slo[];
  latencyThresholds: number[];
  windows: number[];
}

export interface SloPoint {
  t: string;
  validRequests: number;
  badRequests: number;
  sli: number | null;
  budgetRemaining: number | null;
}

export interface SloRuleRef {
  id: string;
  name: string;
  burnRate: number;
  windowSeconds: number;
  severity: Severity;
  enabled: boolean;
  firing: number;
}

export interface SloDetail {
  slo: Slo;
  stepSeconds: number;
  series: SloPoint[];
  alertRules: SloRuleRef[];
}

export interface SloInput {
  name: string;
  description?: string;
  serviceId: string;
  objective: SloObjective;
  targetPercent: number;
  latencyThresholdMs?: number;
  windowDays: number;
  httpMethod?: string;
  routeTemplate?: string;
}

// --------------------------------------------------------------------------- error tracking

export type IssueStatus = 'unresolved' | 'resolved' | 'ignored';

export interface ErrorIssue {
  id: string;
  serviceId: string;
  serviceName: string;
  projectId: string;
  projectName: string;
  kind: 'exception' | 'log';
  exceptionType: string | null;
  title: string;
  culprit: string | null;
  status: IssueStatus;
  /** All occurrences ever counted. */
  occurrences: number;
  /** Occurrences in the requested period. */
  events: number;
  firstSeenAt: string;
  lastSeenAt: string;
  firstVersion: string | null;
  lastVersion: string | null;
  resolvedAt: string | null;
  regressedAt: string | null;
  regressions: number;
  isNew: boolean;
  assigneeId: string | null;
  assigneeName: string | null;
  /** Occurrences in 24 equal parts of the period, oldest first. */
  trend: number[];
}

export interface ErrorIssueList {
  from: string;
  to: string;
  totals: { unresolved: number; newIssues: number; regressed: number; events: number };
  issues: ErrorIssue[];
  total: number;
  page: number;
  size: number;
}

export interface ErrorOccurrence {
  time: string;
  level: string;
  message: string;
  logger: string | null;
  traceId: string | null;
  spanId: string | null;
}

export interface ErrorIssueDetail {
  issue: ErrorIssue;
  fingerprint: string;
  sampleMessage: string | null;
  sampleStackTrace: string | null;
  sampleTraceId: string | null;
  resolvedBy: string | null;
  resolvedByName: string | null;
  from: string;
  to: string;
  series: { t: string; occurrences: number }[];
  occurrences: ErrorOccurrence[];
}

export interface ErrorIssueUpdate {
  status?: IssueStatus;
  assigneeId?: string;
  unassign?: boolean;
}

// Replay: detection over a past period (ADR-038)

export type ReplayStatus = 'queued' | 'running' | 'done' | 'failed' | 'cancelled';
export type Sensitivity = 'low' | 'medium' | 'high';

export interface ReplaySummary {
  services: number;
  minutes: number;
  seriesEvaluated: number;
  seriesSkipped: number;
  skipReasons: Record<string, number>;
  anomaliesFound: number;
  incidentsFound: number;
  evaluationMinutes: number;
  historyMinutes: number;
  durationMs: number | null;
}

export interface ReplayRun {
  id: string;
  from: string;
  to: string;
  projectId: string | null;
  projectName: string | null;
  serviceId: string | null;
  serviceName: string | null;
  sensitivity: Sensitivity;
  status: ReplayStatus;
  cancelRequested: boolean;
  minutesDone: number;
  minutesTotal: number;
  /** 0–1. */
  progress: number;
  summary: ReplaySummary | null;
  error: string | null;
  createdAt: string;
  startedAt: string | null;
  finishedAt: string | null;
  createdByName: string | null;
}

export interface ReplayList {
  replays: ReplayRun[];
  limits: { minMinutes: number; maxHours: number; keep: number };
}

export interface ReplayAnomaly {
  id: string;
  incidentId: string | null;
  serviceId: string;
  serviceName: string;
  metric: string;
  scope: string;
  anomalyType: string;
  severity: Severity;
  observedValue: number | null;
  expectedValue: number | null;
  score: number;
  reason: string | null;
  detectedAt: string;
  lastSeenAt: string;
  windowStart: string;
  windowEnd: string;
  /** Null when it was still unusual at the end of the period. */
  endedAt: string | null;
  occurrences: number;
}

export interface ReplayIncident {
  id: string;
  projectId: string;
  projectName: string;
  title: string;
  summary: string | null;
  severity: Severity;
  startedAt: string;
  endedAt: string | null;
  services: string[];
  period: { from: string; to: string } | null;
  baseline: { from: string; to: string } | null;
  hypotheses: Hypothesis[];
  analysisError: string | null;
  anomalies: ReplayAnomaly[];
}

export interface ReplayDetail {
  replay: ReplayRun;
  incidents: ReplayIncident[];
  otherAnomalies: ReplayAnomaly[];
  note: string;
}

export interface ReplayInput {
  from: string;
  to: string;
  projectId?: string;
  serviceId?: string;
  sensitivity?: Sensitivity;
}
