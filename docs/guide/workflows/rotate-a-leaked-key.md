# Rotate a leaked key

An integration key ended up somewhere it shouldn't: committed to a repository, pasted in a chat, printed in a build log. Anyone holding it can **send data** into the key's service or application. It can't read anything, sign in, or touch other applications. Still, act now: false data can trigger alerts and incidents, and fill your storage.

You need the **owner** or **admin** role.

## 1. Find the key

Open the application (**Set up → Applications**, then the application) and look under **Integration keys**. Keys are shown by name and prefix: a leaked `po_dzgs…` is the key whose prefix is `po_dzgs`.

If you don't know which application it belongs to, check each application's keys list for the prefix.

## 2. Create the replacement first

Create a new key with the same scope: **Create key**, the same **Can send data for**, and a name that says what it's for (*order-service production, Dec 2026*). Copy it into your secret store.

> [!IMPORTANT]
> Don't use **Rotate** for a leaked key. Rotation keeps the old key working for 24 hours so deployments can catch up, and that leaves the leaked key usable for a day.

## 3. Revoke the leaked key

Select **Revoke** on the leaked key. It stops working on the next request.

From this moment, services still using it get `401 CREDENTIAL_REVOKED` and their data is lost until they have the new key. Choosing the order is a trade-off:

| Situation | Order |
|---|---|
| Leaked publicly (a public repository, a public log) | **Revoke first**, then deploy the new key. A few minutes of missing data is cheaper than accepting forged data. |
| Leaked privately (an internal chat, a colleague's screen) | Deploy the new key, then revoke. Or rotate with a short grace period through the API (`graceHours`, 0–72). |

## 4. Deploy the new key

Update the secret wherever the old one was used (environment variables, the Collector, the CI pipeline) and restart or redeploy. Each service's **Connection** tab shows **Data is arriving** again within seconds.

## 5. Clean up the leak

- Remove the key from where it leaked. In a Git repository, deleting the file isn't enough: the key stays in history. Since the key is revoked, it's harmless, but repository scanners will keep flagging it until the history is rewritten.
- Check where else it may have been copied: CI logs, issue trackers, chat exports.

## 6. Check for misuse

- The **Audit log** (filter `credential.`) shows when the key was created, rotated and revoked, and by whom. Key events show the name and prefix, never the key itself.
- The key's **Last used** time tells you whether it was in use until you revoked it.
- If you suspect forged data was sent, look for odd services, endpoints or log lines in the period. Dismiss any anomalies it caused, so they don't skew analytics.

## Prevent the next one

- One key per service and environment, so a leak affects as little as possible.
- Keys with an expiry (30 or 90 days) for pipelines and short-lived uses.
- Keep keys in environment variables or a secret manager; never in source, never in a command shown in logs. The Java agent reads `OTEL_EXPORTER_OTLP_HEADERS` from the environment.
- PulseOps itself scrubs keys (`po_…`) from any telemetry it receives, so a key printed into your application's logs is not stored in PulseOps. It's still exposed wherever else those logs go.
