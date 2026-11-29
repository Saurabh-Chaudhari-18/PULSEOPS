# Contributing to PulseOps

Thanks for helping. This guide covers how to set up, what a change must include, and the rules that keep tenants safe.

## Setting up

Follow [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md). On a low-memory machine run one component's build or tests at a time.

## Making a change

1. Create a branch from `main`.
2. Keep the change focused: one feature or fix per pull request.
3. Add or update tests with the code (see below). A change without tests needs a reason in the pull request.
4. Update the docs the change affects: `docs/API.md` for endpoints, `docs/DATABASE.md` for schema, `docs/DECISIONS.md` for a significant design choice (a new ADR), `docs/KNOWN_ISSUES.md` for a limitation you know about, `docs/IMPLEMENTATION_STATUS.md` for progress.
5. Run the checks locally, then open a pull request. CI runs the same checks.

| Component | Checks |
|---|---|
| Backend | `cd backend && mvn test` (with `PULSEOPS_TEST_DB_*` set, so the isolation and journey tests run) and `scripts/verify_migrations.sh` after any schema change |
| ML service | `cd ml-service && python -m pytest` |
| Frontend | `cd frontend && npm run typecheck && npm test && npm run format` |

## Rules that are not negotiable

**Tenant isolation**
- Every tenant-owned table has `organization_id`, `ENABLE` and `FORCE ROW LEVEL SECURITY`, and policies on `app.current_org_id`. Add them in the same migration that creates the table, and add an assertion to `scripts/verify_migrations.sh`.
- Every query filters by organization explicitly as well — RLS is the backstop, not the primary check.
- New endpoints under `/organizations/{orgId}` carry `@RequiresPermission`; non-members get 404.
- Add a cross-tenant check (another organization's ID returns 404) to the journey test for every new resource.

**Schema**
- New Flyway migration for every change. Never edit an applied migration; never use `ddl-auto=update`.

**Secrets and data**
- No secrets, keys or real personal data in the repository, tests or logs. Configuration comes from environment variables, documented in `docs/DEVELOPMENT.md` and `deployment/.env.example`.
- Telemetry is redacted at ingestion; don't add code paths that store request bodies, headers or credentials.

**Honesty**
- Don't record performance numbers that were not measured, and say where and how they were measured.
- Mark work as complete only when its tests ran and passed; say where they ran.

## Code style

- Java: modules under `com.pulseops.<module>` expose `api` and `service`; no controller reaches into another module's repository. Small classes, constructor injection, parameterised SQL only.
- TypeScript: Prettier (`npm run format`), strict TypeScript, TanStack Query for server state. Charts always have a table view and never draw missing data as zero; status colours always come with words.
- Python: typed functions, pure detection logic with unit tests, thin FastAPI layer.

## Commit messages

A short summary line in the imperative ("Add webhook retry backoff"), a blank line, then what changed and why. Reference the KNOWN_ISSUES number or ADR when relevant.

## Reporting security issues

Do not open a public issue. Contact the maintainers privately with the details and steps to reproduce.
