# Install with Docker

Run PulseOps on your own machine or server with Docker Compose. It takes about ten minutes, most of it the first build.

## Requirements

| | Minimum |
|---|---|
| Docker | Docker Engine 24 or later with Compose v2.24 or later. On Windows and macOS, Docker Desktop. |
| Memory | 4 GB free (the stack is limited to about 1.8 GB; the build needs more for a few minutes) |
| Disk | About 3 GB for images, plus your data |
| Network | Internet access for the first build (base images and dependencies) |

## 1. Get the code

```bash
git clone https://github.com/Saurabh-Chaudhari-18/PULSEOPS.git
cd PULSEOPS/deployment
```

## 2. Create the settings file

A script creates `deployment/.env` with four new random secrets. It never prints them.

**Linux and macOS**

```bash
./init-env.sh
```

**Windows PowerShell**

```powershell
Set-ExecutionPolicy -Scope Process Bypass    # allow local scripts in this window only
./init-env.ps1
```

### With or without email

By default PulseOps requires people to verify their email address, so it needs a mail server and **refuses to start without one**. Choose:

- **You have SMTP** (your company's mail server, or a provider such as Amazon SES, Mailgun or Brevo): copy `smtp.env.example` to `smtp.env` and fill it in. See [Email](email.md).
- **A private install without email** (just you, or a small team on one machine): run the script with `--no-email` (Linux, macOS) or `-NoEmail` (Windows) instead. Accounts work without verification, but password-reset emails can't be sent.

> [!NOTE]
> The script refuses to overwrite an existing `.env`, so it can't replace your secrets by accident. Keep the file: once the database has been created, it only accepts the database passwords in it. New secrets need a new database (`docker compose down -v` deletes all data).

## 3. Start

```bash
docker compose up -d --build
docker compose ps
```

Wait until all four services say **healthy**. The first build takes several minutes; later starts take seconds.

## 4. Open PulseOps

Go to **<http://localhost:8088>** and select **Create an account**. Then:

1. Verify your email (unless you installed without email).
2. Create your organization. You are its owner.
3. [Connect your first service](../get-started/first-service.md), or load the [demo data](../get-started/demo-data.md) to look around.

## What's running

| Container | Purpose | Reachable from |
|---|---|---|
| `web` | The web app and the entry point for `/api` and `/otlp` | `127.0.0.1:8088` on this machine |
| `backend` | API, ingestion and jobs | Inside the Compose network only |
| `ml` | Anomaly detection | Inside the Compose network only |
| `postgres` | The database, in the `pulseops_pgdata` volume | Inside the Compose network only |

By default only this machine can reach PulseOps. To let other machines in, put HTTPS in front: [HTTPS and remote access](https.md).

## Sending data from other containers

From an application in another Compose project on the same machine, `localhost` means that container itself. Use instead:

- `http://host.docker.internal:8088` (Docker Desktop), or
- join the `pulseops_default` network and use `http://web:8080`.

## Stop, restart, remove

```bash
docker compose stop           # stop; keep everything
docker compose start          # start again
docker compose down           # remove the containers; keep the data
docker compose down -v        # remove the containers AND the database: deletes all data
```

## Next steps

- [Configuration](configuration.md): every setting
- [Backups and upgrades](backups-and-upgrades.md): set up a nightly backup before you rely on it
- [Security checklist](security.md)
