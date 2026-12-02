# PulseOps documentation

<div class="hero"><h1>PulseOps documentation</h1><p>See what your applications are doing, notice when they stop behaving like themselves, and find out why — on your own servers, with nothing to pay for.</p><svg viewBox="0 0 600 90" preserveAspectRatio="none" aria-hidden="true"><path d="M0 52 H210 l14 -30 20 60 16 -44 10 14 H360 l12 -24 16 46 12 -30 8 8 H600" fill="none" stroke="#7FA2FF" stroke-width="2.5" stroke-linecap="round" stroke-linejoin="round"/></svg></div>

PulseOps collects traces, logs, metrics and database calls from the applications you run, learns how each service normally behaves, and opens an incident with ranked, evidence-backed explanations when something changes. These pages explain every screen, every API and every setting, and walk through the jobs you will actually do with it.

## Start here

:::cards
- [What is PulseOps?](get-started/introduction.md) — What it does, how it works and what it does not do.
- [Quickstart](get-started/quickstart.md) — Run PulseOps with Docker on your own machine in about ten minutes.
- [Connect your first service](get-started/first-service.md) — Create an application, get a key and see your first data arrive.
- [Explore with demo data](get-started/demo-data.md) — Three applications, seven services and three live problems, with one command.
:::

## Learn the product

:::cards
- [Core concepts](get-started/concepts.md) — Organizations, applications, services, keys, signals and health.
- [Incidents](product/incidents.md) — How related problems are grouped, worked on and resolved.
- [Root cause analysis](product/root-cause-analysis.md) — How PulseOps ranks likely causes and what the confidence means.
- [Alerts](product/alerts.md) — Rules, channels and the notifications they send.
- [Service levels](product/service-levels.md) — Objectives, error budgets and burn-rate alerts.
- [Replay](product/replay.md) — Run detection again over a past period of stored data.
- [Errors](product/errors.md) — Every exception grouped into issues you resolve, ignore and assign.
:::

## Connect and operate

:::cards
- [Java and Spring Boot](send-data/java.md) — Attach the OpenTelemetry Java agent; no code changes.
- [Any language](send-data/opentelemetry-sdks.md) — Node.js, Python, Go and .NET through OpenTelemetry.
- [Install for your team](self-hosting/install.md) — Docker Compose, HTTPS, email, backups and upgrades.
- [API reference](reference/api-overview.md) — Every endpoint, parameter, response and error code.
:::

## How these pages are organised

| Section | Read it when you want to… |
|---|---|
| **Get started** | Understand PulseOps and get it running with real data |
| **Using PulseOps** | Learn a screen: what it shows, how to read it, what to do with it |
| **Administration** | Manage applications, keys, people, retention and your account |
| **Sending data** | Instrument an application, announce deployments, understand what is collected |
| **Workflows** | Do a whole job from start to finish: onboarding, an incident, a release, a leaked key |
| **Self-hosting** | Install, configure, secure, back up and troubleshoot your own PulseOps |
| **Reference** | Look up an exact endpoint, permission, formula, limit or error code |

> [!TIP]
> Press <kbd>Ctrl</kbd> <kbd>K</kbd> (or <kbd>/</kbd>) anywhere in these pages to search. The same shortcut opens quick search inside the PulseOps app.
