# Backups and upgrades

All PulseOps state lives in PostgreSQL: accounts, settings, keys, telemetry, incidents. The other three containers can be rebuilt at any time. So a backup is one database dump, and an upgrade is "back up, pull, rebuild".

## Back up

Take a backup **nightly** and **before every upgrade**.

**Linux and macOS**

```bash
cd deployment
docker compose exec -T postgres pg_dump -U pulseops_app -Fc pulseops > pulseops_$(date +%F).dump
```

**Windows PowerShell**

PowerShell re-encodes bytes sent through `>` and corrupts the dump, so write it inside the container and copy it out:

```powershell
cd deployment
docker compose exec postgres pg_dump -U pulseops_app -Fc -f /tmp/pulseops.dump pulseops
docker compose cp postgres:/tmp/pulseops.dump ".\pulseops_$(Get-Date -Format yyyy-MM-dd).dump"
```

`-Fc` makes a compressed custom-format dump, which `pg_restore` can restore selectively.

### Automate it

On Linux, a cron entry for 02:30 every night, keeping 14 days:

```bash
30 2 * * * cd /opt/PULSEOPS/deployment && docker compose exec -T postgres pg_dump -U pulseops_app -Fc pulseops > /backups/pulseops_$(date +\%F).dump && find /backups -name 'pulseops_*.dump' -mtime +14 -delete
```

On Windows, put the PowerShell lines in a script and schedule it with Task Scheduler.

> [!WARNING]
> Dumps contain everything, including webhook and Slack URLs in clear text, member email addresses and telemetry. Store them **encrypted** and somewhere other than the PulseOps machine. Integration keys and passwords are safe: only their hashes are stored.

## Restore

Restore into a fresh installation with the **same** `.env` (its database passwords must match):

**Linux and macOS**

```bash
docker compose up -d postgres
docker compose exec -T postgres pg_restore -U pulseops_app -d pulseops --clean --if-exists < pulseops_2026-12-01.dump
docker compose up -d
```

**Windows PowerShell**

```powershell
docker compose up -d postgres
docker compose cp .\pulseops_2026-12-01.dump postgres:/tmp/pulseops.dump
docker compose exec postgres pg_restore -U pulseops_app -d pulseops --clean --if-exists /tmp/pulseops.dump
docker compose up -d
```

> [!TIP]
> A backup you've never restored is a hope, not a backup. Restore one into a test installation once, and again after major upgrades.

## Upgrade

```bash
cd deployment
docker compose exec -T postgres pg_dump -U pulseops_app -Fc pulseops > before-upgrade.dump   # see the Windows form above
git pull
docker compose up -d --build
docker compose logs -f backend
```

On start, the backend applies any new database migrations (Flyway) before serving requests; watch the log for `Started PulseOpsApplication`. Read the [Release notes](../reference/release-notes.md) first for anything that needs your attention.

Migrations only move forward. To go back after a failed upgrade:

1. `docker compose down`
2. Check out the previous version: `git checkout <previous-tag-or-commit>`
3. Restore `before-upgrade.dump` as above.
4. `docker compose up -d --build`

## Keep base images patched

The images build on public base images (PostgreSQL, Java, Python, nginx) that receive security updates. Rebuild regularly, for example monthly:

```bash
docker compose build --pull
docker compose up -d
```

## Moving to a new machine

1. Back up on the old machine.
2. On the new machine, clone the repository and copy `deployment/.env` (and `smtp.env`) over. Don't run `init-env` there: the secrets must stay the same.
3. Restore, then `docker compose up -d --build`.
4. Point DNS or your proxy at the new machine.

Sessions survive the move because the JWT secret is the same.
