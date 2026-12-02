import { api, type Session } from './client';
import type {
  AlertEventPage,
  AlertRule,
  AlertRuleInput,
  Analysis,
  Anomaly,
  AnomalyPage,
  AppService,
  AuditEntry,
  ConnectionPool,
  Delivery,
  DetectionStatus,
  EndpointRanking,
  EvaluatorStatus,
  IncidentAnalytics,
  IncidentComment,
  IncidentDetail,
  IncidentPage,
  LogHistogram,
  LogPage,
  NotificationChannel,
  Reliability,
  RetentionType,
  SloDetail,
  ErrorIssueDetail,
  ErrorIssueList,
  ErrorIssueUpdate,
  ReplayDetail,
  ReplayInput,
  ReplayList,
  ReplayRun,
  SloInput,
  SloList,
  TraceDetail,
  TracePage,
  Credential,
  DatabaseSummary,
  DbCallList,
  DbOperationList,
  DbSeries,
  EndpointList,
  OrganizationOverview,
  RuntimeMetrics,
  ServiceSummary,
  TimeSeries,
  Environment,
  Instructions,
  IntegrationStatus,
  IntegrationType,
  IssuedCredential,
  Member,
  OrgAccess,
  Organization,
  Page,
  Project,
  Role,
  Technology,
  User,
  Deployment,
  DeploymentInput,
  DeploymentList,
  DependencyMap,
} from './types';

const pub = { auth: false } as const;

export const authApi = {
  login: (email: string, password: string) => api.post<Session>('/auth/login', { email, password }, pub),
  register: (fullName: string, email: string, password: string) =>
    api.post<{ status: 'active' | 'verification_pending' }>('/auth/register', { fullName, email, password }, pub),
  verifyEmail: (token: string) => api.post<void>('/auth/verify-email', { token }, pub),
  resendVerification: (email: string) => api.post<void>('/auth/resend-verification', { email }, pub),
  forgotPassword: (email: string) => api.post<void>('/auth/forgot-password', { email }, pub),
  resetPassword: (token: string, newPassword: string) =>
    api.post<void>('/auth/reset-password', { token, newPassword }, pub),
};

export const userApi = {
  me: () => api.get<User>('/users/me'),
  update: (fullName: string) => api.patch<User>('/users/me', { fullName }),
  changePassword: (currentPassword: string, newPassword: string) =>
    api.post<void>('/users/me/password', { currentPassword, newPassword }),
  revokeAllSessions: () => api.post<void>('/users/me/sessions/revoke-all'),
};

const org = (orgId: string) => `/organizations/${orgId}`;

export const orgApi = {
  list: () => api.get<Organization[]>('/organizations'),
  create: (name: string, description?: string) => api.post<Organization>('/organizations', { name, description }),
  get: (orgId: string) => api.get<Organization>(org(orgId)),
  access: (orgId: string) => api.get<OrgAccess>(`${org(orgId)}/access`),
  members: (orgId: string) => api.get<Page<Member>>(`${org(orgId)}/members`, { query: { size: 100 } }),
  addMember: (orgId: string, email: string, role: Role) =>
    api.post<{ memberId: string }>(`${org(orgId)}/members`, { email, role }),
  changeRole: (orgId: string, memberId: string, role: Role) =>
    api.patch<void>(`${org(orgId)}/members/${memberId}`, { role }),
  removeMember: (orgId: string, memberId: string) => api.delete<void>(`${org(orgId)}/members/${memberId}`),
  leave: (orgId: string) => api.post<void>(`${org(orgId)}/leave`),
};

export interface ProjectInput {
  name: string;
  description?: string;
  environment?: Environment;
  techStack?: string;
  region?: string;
}

export const projectApi = {
  list: (orgId: string, status: 'ACTIVE' | 'ARCHIVED', q?: string) =>
    api.get<Page<Project>>(`${org(orgId)}/projects`, { query: { status, q, size: 100 } }),
  get: (orgId: string, projectId: string) => api.get<Project>(`${org(orgId)}/projects/${projectId}`),
  create: (orgId: string, input: ProjectInput) => api.post<Project>(`${org(orgId)}/projects`, input),
  update: (orgId: string, projectId: string, input: Partial<ProjectInput>) =>
    api.patch<Project>(`${org(orgId)}/projects/${projectId}`, input),
  archive: (orgId: string, projectId: string) => api.post<Project>(`${org(orgId)}/projects/${projectId}/archive`),
  restore: (orgId: string, projectId: string) => api.post<Project>(`${org(orgId)}/projects/${projectId}/restore`),
  remove: (orgId: string, projectId: string, confirmName: string) =>
    api.delete<void>(`${org(orgId)}/projects/${projectId}`, { confirmName }),
};

export const serviceApi = {
  listForProject: (orgId: string, projectId: string) =>
    api.get<Page<AppService>>(`${org(orgId)}/projects/${projectId}/services`, { query: { size: 100 } }),
  get: (orgId: string, serviceId: string) => api.get<AppService>(`${org(orgId)}/services/${serviceId}`),
  create: (orgId: string, projectId: string, name: string, technology?: Technology, description?: string) =>
    api.post<AppService>(`${org(orgId)}/projects/${projectId}/services`, { name, technology, description }),
  archive: (orgId: string, serviceId: string) => api.post<AppService>(`${org(orgId)}/services/${serviceId}/archive`),
  restore: (orgId: string, serviceId: string) => api.post<AppService>(`${org(orgId)}/services/${serviceId}/restore`),
};

const integration = (orgId: string, serviceId: string) => `${org(orgId)}/services/${serviceId}/integration`;

export const integrationApi = {
  status: (orgId: string, serviceId: string) => api.get<IntegrationStatus>(integration(orgId, serviceId)),
  choose: (orgId: string, serviceId: string, type: IntegrationType) =>
    api.put<IntegrationStatus>(integration(orgId, serviceId), { type }),
  disable: (orgId: string, serviceId: string) =>
    api.post<IntegrationStatus>(`${integration(orgId, serviceId)}/disable`),
  enable: (orgId: string, serviceId: string) => api.post<IntegrationStatus>(`${integration(orgId, serviceId)}/enable`),
  instructions: (orgId: string, serviceId: string, type: IntegrationType) =>
    api.get<Instructions>(`${integration(orgId, serviceId)}/instructions`, { query: { type } }),
};

export const credentialApi = {
  list: (orgId: string, projectId: string) => api.get<Credential[]>(`${org(orgId)}/projects/${projectId}/credentials`),
  issue: (orgId: string, projectId: string, name: string, serviceId?: string, expiresInDays?: number) =>
    api.post<IssuedCredential>(`${org(orgId)}/projects/${projectId}/credentials`, { name, serviceId, expiresInDays }),
  revoke: (orgId: string, credentialId: string) =>
    api.post<Credential>(`${org(orgId)}/credentials/${credentialId}/revoke`),
  rotate: (orgId: string, credentialId: string, graceHours: number) =>
    api.post<IssuedCredential>(`${org(orgId)}/credentials/${credentialId}/rotate`, { graceHours }),
};

export interface Range {
  from: string;
  to: string;
}

const svcMon = (orgId: string, serviceId: string) => `${org(orgId)}/services/${serviceId}/monitoring`;

export const monitoringApi = {
  overview: (orgId: string, range: Range, projectId?: string) =>
    api.get<OrganizationOverview>(`${org(orgId)}/monitoring/overview`, { query: { ...range, projectId } }),
  summary: (orgId: string, serviceId: string, range: Range) =>
    api.get<ServiceSummary>(`${svcMon(orgId, serviceId)}/summary`, { query: { ...range } }),
  timeseries: (orgId: string, serviceId: string, range: Range, endpoint?: { method: string; route: string }) =>
    api.get<TimeSeries>(`${svcMon(orgId, serviceId)}/timeseries`, {
      query: { ...range, method: endpoint?.method, route: endpoint?.route },
    }),
  endpoints: (orgId: string, serviceId: string, range: Range, sort: string, search?: string) =>
    api.get<EndpointList>(`${svcMon(orgId, serviceId)}/endpoints`, { query: { ...range, sort, search, limit: 100 } }),
  runtime: (orgId: string, serviceId: string, range: Range) =>
    api.get<RuntimeMetrics>(`${svcMon(orgId, serviceId)}/runtime`, { query: { ...range } }),
};

export const databaseApi = {
  summary: (orgId: string, serviceId: string, range: Range) =>
    api.get<DatabaseSummary>(`${svcMon(orgId, serviceId)}/database/summary`, { query: { ...range } }),
  operations: (orgId: string, serviceId: string, range: Range, sort: string, search?: string) =>
    api.get<DbOperationList>(`${svcMon(orgId, serviceId)}/database/operations`, {
      query: { ...range, sort, search, limit: 100 },
    }),
  timeseries: (orgId: string, serviceId: string, range: Range, operation?: string) =>
    api.get<DbSeries>(`${svcMon(orgId, serviceId)}/database/timeseries`, { query: { ...range, operation } }),
  calls: (orgId: string, serviceId: string, range: Range, errorsOnly: boolean) =>
    api.get<DbCallList>(`${svcMon(orgId, serviceId)}/database/calls`, { query: { ...range, errorsOnly, limit: 50 } }),
  pool: (orgId: string, serviceId: string, range: Range) =>
    api.get<ConnectionPool>(`${svcMon(orgId, serviceId)}/database/pool`, { query: { ...range } }),
};

export interface LogFilter {
  serviceId?: string;
  minLevel?: string;
  q?: string;
  traceId?: string;
}

export const exploreApi = {
  logs: (orgId: string, range: Range, f: LogFilter, cursor?: string) =>
    api.get<LogPage>(`${org(orgId)}/logs`, { query: { ...range, ...f, cursor, limit: 100 } }),
  histogram: (orgId: string, range: Range, f: LogFilter) =>
    api.get<LogHistogram>(`${org(orgId)}/logs/histogram`, { query: { ...range, ...f } }),
  traces: (
    orgId: string,
    range: Range,
    f: { serviceId?: string; minDurationMs?: number; errorsOnly?: boolean; name?: string; sort?: string },
    cursor?: string,
  ) => api.get<TracePage>(`${org(orgId)}/traces`, { query: { ...range, ...f, cursor, limit: 50 } }),
  trace: (orgId: string, traceId: string) => api.get<TraceDetail>(`${org(orgId)}/traces/${traceId}`),
};

export const anomalyApi = {
  list: (
    orgId: string,
    range: Range,
    f: { status?: string; serviceId?: string; minSeverity?: string },
    cursor?: string,
  ) => api.get<AnomalyPage>(`${org(orgId)}/anomalies`, { query: { ...range, ...f, cursor, limit: 100 } }),
  status: (orgId: string) => api.get<DetectionStatus>(`${org(orgId)}/anomalies/detection-status`),
  dismiss: (orgId: string, id: string) => api.post<Anomaly>(`${org(orgId)}/anomalies/${id}/dismiss`),
};

export interface IncidentUpdate {
  status?: string;
  severity?: string;
  assigneeId?: string;
  unassign?: boolean;
  title?: string;
  summary?: string;
  resolutionNotes?: string;
}

export const incidentApi = {
  list: (
    orgId: string,
    range: Range,
    f: { status?: string; minSeverity?: string; projectId?: string; serviceId?: string },
    cursor?: string,
  ) => api.get<IncidentPage>(`${org(orgId)}/incidents`, { query: { ...range, ...f, cursor, limit: 50 } }),
  get: (orgId: string, id: string) => api.get<IncidentDetail>(`${org(orgId)}/incidents/${id}`),
  create: (
    orgId: string,
    input: { projectId: string; serviceId?: string; title: string; summary?: string; severity: string },
  ) => api.post<IncidentDetail>(`${org(orgId)}/incidents`, input),
  update: (orgId: string, id: string, input: IncidentUpdate) =>
    api.patch<IncidentDetail>(`${org(orgId)}/incidents/${id}`, input),
  comment: (orgId: string, id: string, body: string) =>
    api.post<IncidentComment>(`${org(orgId)}/incidents/${id}/comments`, { body }),
  deleteComment: (orgId: string, id: string, commentId: string) =>
    api.delete<void>(`${org(orgId)}/incidents/${id}/comments/${commentId}`),
  analysis: (orgId: string, id: string) => api.get<Analysis>(`${org(orgId)}/incidents/${id}/analysis`),
  analyze: (orgId: string, id: string) => api.post<Analysis>(`${org(orgId)}/incidents/${id}/analysis`),
};

const alerts = (orgId: string) => `${org(orgId)}/alerts`;

export const alertApi = {
  rules: (orgId: string) => api.get<AlertRule[]>(`${alerts(orgId)}/rules`),
  createRule: (orgId: string, input: AlertRuleInput) => api.post<AlertRule>(`${alerts(orgId)}/rules`, input),
  updateRule: (orgId: string, id: string, input: AlertRuleInput) =>
    api.put<AlertRule>(`${alerts(orgId)}/rules/${id}`, input),
  deleteRule: (orgId: string, id: string) => api.delete<void>(`${alerts(orgId)}/rules/${id}`),
  channels: (orgId: string) => api.get<NotificationChannel[]>(`${alerts(orgId)}/channels`),
  createChannel: (orgId: string, input: { name: string; type: string; target: string }) =>
    api.post<NotificationChannel>(`${alerts(orgId)}/channels`, input),
  updateChannel: (orgId: string, id: string, input: { name?: string; target?: string; enabled?: boolean }) =>
    api.patch<NotificationChannel>(`${alerts(orgId)}/channels/${id}`, input),
  deleteChannel: (orgId: string, id: string) => api.delete<void>(`${alerts(orgId)}/channels/${id}`),
  testChannel: (orgId: string, id: string) => api.post<Delivery>(`${alerts(orgId)}/channels/${id}/test`),
  events: (orgId: string, range: Range, state: string, cursor?: string) =>
    api.get<AlertEventPage>(`${alerts(orgId)}/events`, { query: { ...range, state, cursor, limit: 50 } }),
  status: (orgId: string) => api.get<EvaluatorStatus>(`${alerts(orgId)}/status`),
};

export const analyticsApi = {
  traffic: (orgId: string, range: Range, projectId?: string) =>
    api.get<TimeSeries>(`${org(orgId)}/analytics/traffic`, { query: { ...range, projectId } }),
  endpoints: (orgId: string, range: Range, sort: string, projectId?: string) =>
    api.get<EndpointRanking>(`${org(orgId)}/analytics/endpoints`, { query: { ...range, sort, projectId, limit: 10 } }),
  incidents: (orgId: string, range: Range) =>
    api.get<IncidentAnalytics>(`${org(orgId)}/analytics/incidents`, { query: { ...range } }),
  reliability: (orgId: string, range: Range, projectId?: string) =>
    api.get<Reliability>(`${org(orgId)}/analytics/reliability`, { query: { ...range, projectId } }),
};

export const settingsApi = {
  updateOrganization: (orgId: string, name: string, description?: string) =>
    api.patch<Organization>(org(orgId), { name, description }),
  retention: (orgId: string) => api.get<RetentionType[]>(`${org(orgId)}/retention`, { query: { usage: true } }),
  setRetention: (orgId: string, dataType: string, retentionDays: number) =>
    api.put<RetentionType[]>(`${org(orgId)}/retention/${dataType}`, { retentionDays }),
  resetRetention: (orgId: string, dataType: string) =>
    api.delete<RetentionType[]>(`${org(orgId)}/retention/${dataType}`),
  audit: (orgId: string, page: number, action?: string) =>
    api.get<Page<AuditEntry>>(`${org(orgId)}/audit-logs`, { query: { page, size: 50, action } }),
};

export const catalogApi = {
  services: (orgId: string) => api.get<Page<AppService>>(`${org(orgId)}/services`, { query: { size: 100 } }),
};

// ------------------------------------------------------------------------- deployments, dependency map

export interface DeploymentQuery {
  serviceId?: string;
  projectId?: string;
  from?: string;
  to?: string;
  limit?: number;
}

export const deploymentApi = {
  list: (orgId: string, q: DeploymentQuery) =>
    api.get<DeploymentList>(`${org(orgId)}/deployments`, { query: { ...q } }),
  record: (orgId: string, serviceId: string, input: DeploymentInput) =>
    api.post<Deployment>(`${org(orgId)}/services/${serviceId}/deployments`, input),
  remove: (orgId: string, id: string) => api.delete<void>(`${org(orgId)}/deployments/${id}`),
};

export const topologyApi = {
  map: (orgId: string, range: Range, projectId?: string, serviceId?: string) =>
    api.get<DependencyMap>(`${org(orgId)}/dependencies`, { query: { ...range, projectId, serviceId } }),
};

export const sloApi = {
  list: (orgId: string, serviceId?: string) => api.get<SloList>(`${org(orgId)}/slos`, { query: { serviceId } }),
  get: (orgId: string, id: string) => api.get<SloDetail>(`${org(orgId)}/slos/${id}`),
  create: (orgId: string, input: SloInput) => api.post<SloDetail>(`${org(orgId)}/slos`, input),
  update: (orgId: string, id: string, input: SloInput) => api.put<SloDetail>(`${org(orgId)}/slos/${id}`, input),
  remove: (orgId: string, id: string) => api.delete<void>(`${org(orgId)}/slos/${id}`),
  recommendedAlerts: (orgId: string, id: string, channelIds: string[]) =>
    api.post<SloDetail>(`${org(orgId)}/slos/${id}/recommended-alerts`, { channelIds }),
};

export interface ErrorQuery {
  from: string;
  to: string;
  status: string;
  serviceId?: string;
  q?: string;
  sort?: string;
  page?: number;
}

export const errorApi = {
  list: (orgId: string, query: ErrorQuery) =>
    api.get<ErrorIssueList>(`${org(orgId)}/errors`, { query: { ...query, size: 50 } }),
  get: (orgId: string, id: string) => api.get<ErrorIssueDetail>(`${org(orgId)}/errors/${id}`),
  update: (orgId: string, id: string, update: ErrorIssueUpdate) =>
    api.patch<ErrorIssueDetail>(`${org(orgId)}/errors/${id}`, update),
};

export const replayApi = {
  list: (orgId: string) => api.get<ReplayList>(`${org(orgId)}/replays`),
  get: (orgId: string, id: string) => api.get<ReplayDetail>(`${org(orgId)}/replays/${id}`),
  create: (orgId: string, input: ReplayInput) => api.post<ReplayRun>(`${org(orgId)}/replays`, input),
  cancel: (orgId: string, id: string) => api.post<ReplayRun>(`${org(orgId)}/replays/${id}/cancel`),
  remove: (orgId: string, id: string) => api.delete<void>(`${org(orgId)}/replays/${id}`),
};
