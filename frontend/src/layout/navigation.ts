import SpaceDashboardOutlined from '@mui/icons-material/SpaceDashboardOutlined';
import DnsOutlined from '@mui/icons-material/DnsOutlined';
import ApiOutlined from '@mui/icons-material/ApiOutlined';
import StorageOutlined from '@mui/icons-material/StorageOutlined';
import SubjectOutlined from '@mui/icons-material/SubjectOutlined';
import TimelineOutlined from '@mui/icons-material/TimelineOutlined';
import BugReportOutlined from '@mui/icons-material/BugReportOutlined';
import AccountTreeOutlined from '@mui/icons-material/AccountTreeOutlined';
import ShowChartOutlined from '@mui/icons-material/ShowChartOutlined';
import ReportProblemOutlined from '@mui/icons-material/ReportProblemOutlined';
import TroubleshootOutlined from '@mui/icons-material/TroubleshootOutlined';
import NotificationsOutlined from '@mui/icons-material/NotificationsOutlined';
import BarChartOutlined from '@mui/icons-material/BarChartOutlined';
import TrackChangesOutlined from '@mui/icons-material/TrackChangesOutlined';
import HistoryOutlined from '@mui/icons-material/HistoryOutlined';
import AppsOutlined from '@mui/icons-material/AppsOutlined';
import CableOutlined from '@mui/icons-material/CableOutlined';
import GroupOutlined from '@mui/icons-material/GroupOutlined';
import SettingsOutlined from '@mui/icons-material/SettingsOutlined';
import { P } from './OrgContext';

/** The type every icon shares (taken from one icon, so the 2,000-icon index is never loaded). */
type SvgIconComponent = typeof SpaceDashboardOutlined;

export interface NavItem {
  key: string;
  label: string;
  to: string;
  icon: SvgIconComponent;
  permission?: string;
  /** Other words people use for this screen, for quick search. */
  keywords?: string[];
}

export interface NavGroup {
  label: string;
  items: NavItem[];
}

export function navGroups(orgId: string): NavGroup[] {
  const base = `/o/${orgId}`;
  return [
    {
      label: 'Observe',
      items: [
        {
          key: 'overview',
          label: 'Overview',
          to: `${base}/overview`,
          icon: SpaceDashboardOutlined,
          permission: P.telemetryRead,
          keywords: ['dashboard', 'home', 'health'],
        },
        {
          key: 'services',
          label: 'Services',
          to: `${base}/services`,
          icon: DnsOutlined,
          permission: P.telemetryRead,
          keywords: ['apps', 'microservices'],
        },
        {
          key: 'api',
          label: 'API monitoring',
          to: `${base}/api-monitoring`,
          icon: ApiOutlined,
          permission: P.telemetryRead,
          keywords: ['endpoints', 'latency', 'requests', 'http'],
        },
        {
          key: 'database',
          label: 'Database monitoring',
          to: `${base}/database-monitoring`,
          icon: StorageOutlined,
          permission: P.telemetryRead,
          keywords: ['sql', 'queries', 'db', 'connection pool'],
        },
        {
          key: 'logs',
          label: 'Logs',
          to: `${base}/logs`,
          icon: SubjectOutlined,
          permission: P.telemetryRead,
          keywords: ['errors', 'messages'],
        },
        {
          key: 'errors',
          label: 'Errors',
          to: `${base}/errors`,
          icon: BugReportOutlined,
          permission: P.telemetryRead,
          keywords: ['exceptions', 'issues', 'bugs', 'stack trace', 'sentry'],
        },
        {
          key: 'traces',
          label: 'Traces',
          to: `${base}/traces`,
          icon: TimelineOutlined,
          permission: P.telemetryRead,
          keywords: ['spans', 'requests', 'slow'],
        },
        {
          key: 'dependencies',
          label: 'Dependency map',
          to: `${base}/dependencies`,
          icon: AccountTreeOutlined,
          permission: P.telemetryRead,
          keywords: ['topology', 'graph', 'calls'],
        },
      ],
    },
    {
      label: 'Respond',
      items: [
        {
          key: 'anomalies',
          label: 'Anomalies',
          to: `${base}/anomalies`,
          icon: ShowChartOutlined,
          permission: P.incidentRead,
          keywords: ['spikes', 'detection', 'ml'],
        },
        {
          key: 'incidents',
          label: 'Incidents',
          to: `${base}/incidents`,
          icon: ReportProblemOutlined,
          permission: P.incidentRead,
          keywords: ['outage', 'problems'],
        },
        {
          key: 'rca',
          label: 'Root cause analysis',
          to: `${base}/root-cause`,
          icon: TroubleshootOutlined,
          permission: P.incidentRead,
          keywords: ['rca', 'why', 'cause'],
        },
        {
          key: 'alerts',
          label: 'Alerts',
          to: `${base}/alerts`,
          icon: NotificationsOutlined,
          permission: P.incidentRead,
          keywords: ['rules', 'notifications', 'email', 'slack', 'webhook'],
        },
      ],
    },
    {
      label: 'Insights',
      items: [
        {
          key: 'slos',
          label: 'Service levels',
          to: `${base}/slos`,
          icon: TrackChangesOutlined,
          permission: P.telemetryRead,
          keywords: ['slo', 'sla', 'error budget', 'burn rate', 'objectives', 'reliability'],
        },
        {
          key: 'analytics',
          label: 'Analytics',
          to: `${base}/analytics`,
          icon: BarChartOutlined,
          permission: P.analyticsRead,
          keywords: ['reports', 'reliability', 'traffic', 'sla'],
        },
        {
          key: 'replays',
          label: 'Replay',
          to: `${base}/replays`,
          icon: HistoryOutlined,
          permission: P.incidentRead,
          keywords: ['backfill', 'past', 'history', 're-run detection', 'what if', 'sensitivity'],
        },
      ],
    },
    {
      label: 'Set up',
      items: [
        {
          key: 'projects',
          label: 'Applications',
          to: `${base}/projects`,
          icon: AppsOutlined,
          permission: P.projectRead,
          keywords: ['projects', 'keys', 'credentials'],
        },
        {
          key: 'integrations',
          label: 'Integrations',
          to: `${base}/integrations`,
          icon: CableOutlined,
          permission: P.projectRead,
          keywords: ['connect', 'agent', 'opentelemetry', 'otlp'],
        },
        {
          key: 'team',
          label: 'Team',
          to: `${base}/team`,
          icon: GroupOutlined,
          keywords: ['members', 'users', 'roles'],
        },
        {
          key: 'settings',
          label: 'Settings',
          to: `${base}/settings`,
          icon: SettingsOutlined,
          keywords: ['retention', 'audit log', 'organization'],
        },
      ],
    },
  ];
}

/** The groups and items this person may open. */
export function visibleNav(orgId: string, can: (permission: string) => boolean): NavGroup[] {
  return navGroups(orgId)
    .map((group) => ({ ...group, items: group.items.filter((item) => !item.permission || can(item.permission)) }))
    .filter((group) => group.items.length > 0);
}
