import type { ComponentType } from 'react';
import { createBrowserRouter, Navigate, RouterProvider } from 'react-router-dom';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { CssBaseline, ThemeProvider } from '@mui/material';
import { isApiError } from './api/client';
import { AuthProvider } from './auth/AuthContext';
import { RedirectIfSignedIn, RequireAuth } from './auth/RequireAuth';
import { AppLayout } from './layout/AppLayout';
import { RootShell, RouteError, StartingUp, type RouteHandle } from './layout/RootShell';
import { LoginPage } from './pages/auth/LoginPage';
import { ForgotPasswordPage, ResetPasswordPage, VerifyEmailPage } from './pages/auth/RecoveryPages';
import { RegisterPage } from './pages/auth/RegisterPage';
import { NotFoundPage } from './pages/NotFoundPage';
import { HomeRedirect } from './pages/org/HomeRedirect';
import { theme } from './theme';

export function createQueryClient() {
  return new QueryClient({
    defaultOptions: {
      queries: {
        staleTime: 15_000,
        refetchOnWindowFocus: true,
        // Client errors (404, 403, validation) will not fix themselves: do not retry them.
        retry: (count, error) => !(isApiError(error) && error.status >= 400 && error.status < 500) && count < 2,
      },
    },
  });
}

/**
 * Each screen is its own file, downloaded the first time it is opened, so the first visit loads
 * only sign-in and the app frame instead of every chart and table.
 */
function screen<M>(load: () => Promise<M>, pick: (module: M) => ComponentType) {
  return async () => ({ Component: pick(await load()) });
}

const title = (text: string): RouteHandle => ({ title: text });

const router = createBrowserRouter([
  {
    element: <RootShell />,
    errorElement: <RouteError />,
    // Shown while the first screen's code downloads.
    hydrateFallbackElement: <StartingUp />,
    children: [
      {
        errorElement: <RouteError />,
        children: [
          {
            path: '/login',
            handle: title('Sign in'),
            element: (
              <RedirectIfSignedIn>
                <LoginPage />
              </RedirectIfSignedIn>
            ),
          },
          {
            path: '/register',
            handle: title('Create account'),
            element: (
              <RedirectIfSignedIn>
                <RegisterPage />
              </RedirectIfSignedIn>
            ),
          },
          { path: '/forgot-password', handle: title('Forgot password'), element: <ForgotPasswordPage /> },
          { path: '/reset-password', handle: title('Choose a new password'), element: <ResetPasswordPage /> },
          { path: '/verify-email', handle: title('Verify email'), element: <VerifyEmailPage /> },
          {
            element: <RequireAuth />,
            children: [
              { path: '/', element: <HomeRedirect /> },
              {
                path: '/organizations/new',
                handle: title('New organization'),
                lazy: screen(
                  () => import('./pages/org/CreateOrganizationPage'),
                  (m) => m.CreateOrganizationPage,
                ),
              },
              {
                path: '/o/:orgId',
                element: <AppLayout />,
                children: [
                  {
                    // Errors inside a screen keep the sidebar, so people can go somewhere else.
                    errorElement: <RouteError />,
                    children: [
                      { index: true, element: <Navigate to="overview" replace /> },
                      {
                        path: 'overview',
                        handle: title('Overview'),
                        lazy: screen(
                          () => import('./pages/overview/OverviewPage'),
                          (m) => m.OverviewPage,
                        ),
                      },
                      {
                        path: 'services',
                        handle: title('Services'),
                        lazy: screen(
                          () => import('./pages/monitoring/MonitoringPages'),
                          (m) => m.ServicesPage,
                        ),
                      },
                      {
                        path: 'api-monitoring',
                        handle: title('API monitoring'),
                        lazy: screen(
                          () => import('./pages/monitoring/MonitoringPages'),
                          (m) => m.ApiMonitoringPage,
                        ),
                      },
                      {
                        path: 'database-monitoring',
                        handle: title('Database monitoring'),
                        lazy: screen(
                          () => import('./pages/monitoring/MonitoringPages'),
                          (m) => m.DatabaseMonitoringPage,
                        ),
                      },
                      {
                        path: 'logs',
                        handle: title('Logs'),
                        lazy: screen(
                          () => import('./pages/logs/LogsPage'),
                          (m) => m.LogsPage,
                        ),
                      },
                      {
                        path: 'errors',
                        handle: title('Errors'),
                        lazy: screen(
                          () => import('./pages/errors/ErrorsPage'),
                          (m) => m.ErrorsPage,
                        ),
                      },
                      {
                        path: 'errors/:issueId',
                        handle: title('Error'),
                        lazy: screen(
                          () => import('./pages/errors/ErrorDetailPage'),
                          (m) => m.ErrorDetailPage,
                        ),
                      },
                      {
                        path: 'traces',
                        handle: title('Traces'),
                        lazy: screen(
                          () => import('./pages/traces/TracesPage'),
                          (m) => m.TracesPage,
                        ),
                      },
                      {
                        path: 'traces/:traceId',
                        handle: title('Trace'),
                        lazy: screen(
                          () => import('./pages/traces/TraceDetailPage'),
                          (m) => m.TraceDetailPage,
                        ),
                      },
                      {
                        path: 'dependencies',
                        handle: title('Dependency map'),
                        lazy: screen(
                          () => import('./pages/topology/DependencyMapPage'),
                          (m) => m.DependencyMapPage,
                        ),
                      },
                      {
                        path: 'slos',
                        handle: title('Service levels'),
                        lazy: screen(
                          () => import('./pages/slos/SlosPage'),
                          (m) => m.SlosPage,
                        ),
                      },
                      {
                        path: 'slos/:sloId',
                        handle: title('Service level'),
                        lazy: screen(
                          () => import('./pages/slos/SloDetailPage'),
                          (m) => m.SloDetailPage,
                        ),
                      },
                      {
                        path: 'replays',
                        handle: title('Replay'),
                        lazy: screen(
                          () => import('./pages/replays/ReplaysPage'),
                          (m) => m.ReplaysPage,
                        ),
                      },
                      {
                        path: 'replays/:replayId',
                        handle: title('Replay'),
                        lazy: screen(
                          () => import('./pages/replays/ReplayDetailPage'),
                          (m) => m.ReplayDetailPage,
                        ),
                      },
                      {
                        path: 'anomalies',
                        handle: title('Anomalies'),
                        lazy: screen(
                          () => import('./pages/anomalies/AnomaliesPage'),
                          (m) => m.AnomaliesPage,
                        ),
                      },
                      {
                        path: 'incidents',
                        handle: title('Incidents'),
                        lazy: screen(
                          () => import('./pages/incidents/IncidentsPage'),
                          (m) => m.IncidentsPage,
                        ),
                      },
                      {
                        path: 'incidents/:incidentId',
                        handle: title('Incident'),
                        lazy: screen(
                          () => import('./pages/incidents/IncidentDetailPage'),
                          (m) => m.IncidentDetailPage,
                        ),
                      },
                      {
                        path: 'root-cause',
                        handle: title('Root cause analysis'),
                        lazy: screen(
                          () => import('./pages/rca/RootCausePage'),
                          (m) => m.RootCausePage,
                        ),
                      },
                      {
                        path: 'alerts',
                        handle: title('Alerts'),
                        lazy: screen(
                          () => import('./pages/alerts/AlertsPage'),
                          (m) => m.AlertsPage,
                        ),
                      },
                      {
                        path: 'analytics',
                        handle: title('Analytics'),
                        lazy: screen(
                          () => import('./pages/analytics/AnalyticsPage'),
                          (m) => m.AnalyticsPage,
                        ),
                      },
                      {
                        path: 'integrations',
                        handle: title('Integrations'),
                        lazy: screen(
                          () => import('./pages/integrations/IntegrationsPage'),
                          (m) => m.IntegrationsPage,
                        ),
                      },
                      {
                        path: 'settings',
                        handle: title('Settings'),
                        lazy: screen(
                          () => import('./pages/settings/SettingsPage'),
                          (m) => m.SettingsPage,
                        ),
                      },
                      {
                        path: 'projects',
                        handle: title('Applications'),
                        lazy: screen(
                          () => import('./pages/projects/ProjectsPage'),
                          (m) => m.ProjectsPage,
                        ),
                      },
                      {
                        path: 'projects/:projectId',
                        handle: title('Application'),
                        lazy: screen(
                          () => import('./pages/projects/ProjectPage'),
                          (m) => m.ProjectPage,
                        ),
                      },
                      {
                        path: 'services/:serviceId',
                        handle: title('Service'),
                        lazy: screen(
                          () => import('./pages/services/ServiceShell'),
                          (m) => m.ServiceShell,
                        ),
                        children: [
                          {
                            index: true,
                            lazy: screen(
                              () => import('./pages/services/ServicePerformanceTab'),
                              (m) => m.ServicePerformanceTab,
                            ),
                          },
                          {
                            path: 'database',
                            lazy: screen(
                              () => import('./pages/services/ServiceDatabaseTab'),
                              (m) => m.ServiceDatabaseTab,
                            ),
                          },
                          {
                            path: 'connection',
                            lazy: screen(
                              () => import('./pages/services/ServiceConnectionTab'),
                              (m) => m.ServiceConnectionTab,
                            ),
                          },
                        ],
                      },
                      {
                        path: 'team',
                        handle: title('Team'),
                        lazy: screen(
                          () => import('./pages/team/TeamPage'),
                          (m) => m.TeamPage,
                        ),
                      },
                      {
                        path: 'account',
                        handle: title('Account settings'),
                        lazy: screen(
                          () => import('./pages/account/AccountPage'),
                          (m) => m.AccountPage,
                        ),
                      },
                      { path: '*', handle: title('Page not found'), element: <NotFoundPage /> },
                    ],
                  },
                ],
              },
            ],
          },
          { path: '*', handle: title('Page not found'), element: <NotFoundPage /> },
        ],
      },
    ],
  },
]);

const queryClient = createQueryClient();

export function App() {
  return (
    <ThemeProvider theme={theme}>
      <CssBaseline />
      <QueryClientProvider client={queryClient}>
        <AuthProvider>
          <RouterProvider router={router} />
        </AuthProvider>
      </QueryClientProvider>
    </ThemeProvider>
  );
}
