# Applications, services and keys API

Applications (called **projects** in the API), their services, connection status and integration keys. Paths are relative to `/api/v1/organizations/{orgId}` and need a bearer token.

## Projects

| Method and path | Permission | Body or query | Success and errors |
|---|---|---|---|
| `GET /projects` | `project.read` | `q` (name search), `status` (`ACTIVE` or `ARCHIVED`), `page`, `size` | A page of projects |
| `POST /projects` | `project.manage` | `{name, description?, techStack?, environment?, region?, applicationType?}` | `201`. `409 PROJECT_NAME_TAKEN` |
| `GET /projects/{projectId}` | `project.read` | | The project. `404 PROJECT_NOT_FOUND` |
| `PATCH /projects/{projectId}` | `project.manage` | Any of the create fields; an empty string clears optional text | The project |
| `POST /projects/{projectId}/archive` | `project.manage` | | The project. Archived projects accept no new services, keys or telemetry. |
| `POST /projects/{projectId}/restore` | `project.manage` | | The project |
| `DELETE /projects/{projectId}` | `project.manage` | `{confirmName}` | `204`. Its services are deleted and **all its keys revoked**. `400 CONFIRMATION_MISMATCH` |

```json
{ "id": "…", "name": "Shop", "description": null, "techStack": "Java 21, Spring Boot",
  "environment": "PRODUCTION", "region": null, "applicationType": null, "status": "ACTIVE",
  "serviceCount": 4, "connectedServiceCount": 4, "createdAt": "…", "updatedAt": "…" }
```

`environment` is `DEVELOPMENT`, `TESTING`, `STAGING`, `PRODUCTION` or `OTHER`.

## Services

| Method and path | Permission | Body or query | Success and errors |
|---|---|---|---|
| `GET /services` | `project.read` | `projectId?`, `q?`, `page`, `size` | Services of every project |
| `GET /projects/{projectId}/services` | `project.read` | `q?`, `page`, `size` | Services of one project |
| `POST /projects/{projectId}/services` | `project.manage` | `{name, description?, technology?}` | `201`. `409 SERVICE_NAME_TAKEN`, `PROJECT_ARCHIVED` |
| `GET /services/{serviceId}` | `project.read` | | The service |
| `PATCH /services/{serviceId}` | `project.manage` | `{name?, description?, technology?}` | The service |
| `POST /services/{serviceId}/archive` | `project.manage` | | The service; its ingestion stops |
| `POST /services/{serviceId}/restore` | `project.manage` | | The service |
| `DELETE /services/{serviceId}` | `project.manage` | | `204`. Keys scoped to this service are revoked. |

```json
{ "id": "…", "projectId": "…", "projectName": "Shop", "name": "order-service",
  "description": null, "technology": "JAVA_SPRING_BOOT", "status": "ACTIVE",
  "connection": { "integrationType": "JAVA_AGENT", "status": "CONNECTED",
                  "firstTelemetryAt": "…", "lastTelemetryAt": "…", "lastError": null },
  "createdAt": "…" }
```

`technology` is `JAVA_SPRING_BOOT`, `PYTHON`, `NODEJS`, `DOTNET`, `GO`, `CUSTOM_REST`, `OPENTELEMETRY` or `OTHER`.

> [!NOTE]
> Deleting a service is available through this API only; the web app offers **Archive** instead, which keeps the service's history.

## Connection status

| Method and path | Permission | Body or query | Success |
|---|---|---|---|
| `GET /services/{serviceId}/integration` | `project.read` | | `{serviceId, integrationType, status, firstTelemetryAt, lastTelemetryAt, lastError, receivingNow, usableKeys, nextStep}` |
| `PUT /services/{serviceId}/integration` | `project.manage` | `{type}`: `JAVA_AGENT`, `OTLP` or `REST_API` | The status |
| `POST /services/{serviceId}/integration/disable` | `project.manage` | | The status. The service rejects data with `403 INGESTION_DISABLED`. |
| `POST /services/{serviceId}/integration/enable` | `project.manage` | | The status |
| `GET /services/{serviceId}/integration/instructions?type=OTLP` | `project.read` | | `{type, available, endpoint, steps[{title, description, snippet}]}`: the connection guide, filled in |

`status` moves `NOT_CONNECTED` → `WAITING_FOR_DATA` (a method was chosen) → `CONNECTED` (data was **stored**). `CONNECTION_ERROR` means an authenticated sender's data was rejected before it ever connected; `lastError` says why. `DISABLED` means ingestion was turned off or the service archived. `receivingNow` is `false` when nothing arrived in the last 15 minutes.

## Integration keys

| Method and path | Permission | Body | Success and errors |
|---|---|---|---|
| `GET /projects/{projectId}/credentials` | `credential.manage` | | `{id, projectId, serviceId, name, keyPrefix, status, expiresAt, revokedAt, lastUsedAt, rotatedFromId, createdAt}`, never the key |
| `POST /projects/{projectId}/credentials` | `credential.manage` | `{name, serviceId?, expiresInDays?}` | `201 {credential, key, notice}`. **The only time the key is returned.** `400 SERVICE_NOT_IN_PROJECT`, `INVALID_EXPIRY`; `409 PROJECT_ARCHIVED` |
| `POST /credentials/{id}/rotate` | `credential.manage` | `{graceHours?}` (0–72) | `{credential, key, notice}`: a new key with the same scope. The old key stops now (0) or after the grace period. `409 CREDENTIAL_NOT_ACTIVE` |
| `POST /credentials/{id}/revoke` | `credential.manage` | | The key, now `REVOKED` |

- Omit `serviceId` for a project-wide key; senders must then name the service in each payload.
- `expiresInDays` is 1–365; omit it for a key that never expires.
- `status` is `ACTIVE`, `EXPIRED` or `REVOKED`.
- Responses that contain a key carry `Cache-Control: no-store`.

### Example: create a key for a service from a script

```bash
curl -s -X POST "$BASE/organizations/$ORG/projects/$PROJECT/credentials" \
  -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" \
  -d "{\"name\":\"order-service CI\",\"serviceId\":\"$SERVICE\",\"expiresInDays\":90}" | jq -r .key
```

Store the printed key straight into your secret manager.
