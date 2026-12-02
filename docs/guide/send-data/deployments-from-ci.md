# Deployments from CI/CD

When your pipeline tells PulseOps that a version went live, the deployment appears as a marker on the service's charts, in the **Deployments** panel of its **Performance** tab, and as evidence in [root-cause analysis](../product/root-cause-analysis.md) if something breaks soon after. It takes one HTTP call at the end of your deploy job.

> [!TIP]
> If your services report `service.version` through OpenTelemetry, PulseOps already detects new versions by itself. Announcing from the pipeline is still worth it: the marker appears the moment the deploy finishes, and it carries the commit and a description.

## The call

```http
POST /api/v1/ingest/v1/deployments
X-PulseOps-Key: po_your_key_here
Content-Type: application/json

{
  "service": "order-service",
  "version": "1.4.3",
  "environment": "production",
  "commitSha": "a1b2c3d4e5f6",
  "description": "Faster checkout"
}
```

| Field | Required | Rules |
|---|---|---|
| `service` | With a project-wide key | The service's name, exactly as in PulseOps (case doesn't matter) |
| `version` | Yes | 1–128 characters |
| `environment` | No | Up to 64 characters |
| `commitSha` | No | 7–64 hexadecimal characters |
| `description` | No | Up to 1,000 characters |
| `deployedAt` | No | ISO 8601 time within the last 30 days; defaults to now |

The answer is **201 Created** with the stored deployment, including the `previousVersion` it replaced. The body may be at most 16 KiB. Errors and their codes are the same as for [REST telemetry](rest-api.md#errors).

## Which key

Use a key that can send for the service. Two good options:

- **A service-scoped key per service.** The pipeline for `order-service` holds only `order-service`'s key and can't touch anything else.
- **A project-wide key** for a pipeline that deploys several services of one application. Then `service` is required.

Store it as a secret in your CI system, never in the repository.

## GitHub Actions

Add the key as a repository secret named `PULSEOPS_INGEST_KEY` and the address as a variable `PULSEOPS_URL`, then append a step after your deploy:

```yaml
- name: Announce deployment to PulseOps
  if: success()
  env:
    PULSEOPS_INGEST_KEY: ${{ secrets.PULSEOPS_INGEST_KEY }}
    PULSEOPS_URL: ${{ vars.PULSEOPS_URL }}
  run: |
    curl -sf -X POST "$PULSEOPS_URL/api/v1/ingest/v1/deployments" \
      -H "X-PulseOps-Key: $PULSEOPS_INGEST_KEY" -H "Content-Type: application/json" \
      -d "$(jq -n --arg v "${GITHUB_REF_NAME}" --arg c "${GITHUB_SHA}" \
             --arg d "$(git log -1 --pretty=%s)" \
             '{service:"order-service", version:$v, environment:"production", commitSha:$c, description:$d}')"
```

`jq` builds the JSON, so a commit message with quotes in it can't break the request.

## GitLab CI

```yaml
announce:
  stage: .post
  needs: [deploy]
  image: curlimages/curl:latest
  script:
    - >
      curl -sf -X POST "$PULSEOPS_URL/api/v1/ingest/v1/deployments"
      -H "X-PulseOps-Key: $PULSEOPS_INGEST_KEY" -H "Content-Type: application/json"
      -d "{\"service\":\"order-service\",\"version\":\"$CI_COMMIT_TAG\",\"environment\":\"production\",\"commitSha\":\"$CI_COMMIT_SHA\"}"
```

## Jenkins

```groovy
stage('Announce') {
  steps {
    withCredentials([string(credentialsId: 'pulseops-ingest-key', variable: 'KEY')]) {
      sh '''
        curl -sf -X POST "$PULSEOPS_URL/api/v1/ingest/v1/deployments" \
          -H "X-PulseOps-Key: $KEY" -H "Content-Type: application/json" \
          -d "{\\"service\\":\\"order-service\\",\\"version\\":\\"$BUILD_TAG\\",\\"commitSha\\":\\"$GIT_COMMIT\\"}"
      '''
    }
  }
}
```

## Azure DevOps or a Windows agent

```powershell
$body = @{ service = "order-service"; version = "$(Build.BuildNumber)"; environment = "production"
           commitSha = "$(Build.SourceVersion)" } | ConvertTo-Json
Invoke-RestMethod -Method Post -Uri "$env:PULSEOPS_URL/api/v1/ingest/v1/deployments" `
  -Headers @{ "X-PulseOps-Key" = $env:PULSEOPS_INGEST_KEY } -ContentType "application/json" -Body $body
```

## How announced and detected deployments meet

When you both announce a version and send it as `service.version`, you get **one** deployment, not two. The announcement creates it; when telemetry with the same version arrives within 24 hours, PulseOps marks it confirmed.

| Situation | What PulseOps records |
|---|---|
| A new version is announced | A deployment, marked *Announced by a pipeline* |
| Telemetry reports a version for the first time | A deployment, marked *Detected from telemetry* |
| Both, within 24 hours | One deployment, announced and confirmed |
| Old and new versions report side by side during a rolling update | Nothing extra |
| An old version comes back after more than an hour away | A rollback, recorded as a new deployment of that version |

A rollback within the hour, while the newer version is still reporting, is not detected. Announce rollbacks from the pipeline, or record them by hand with **Record a deployment** on the service's **Performance** tab.

## Should a failed announcement fail the deploy?

Usually not: the deploy has already happened. Use `curl -sf … || echo "PulseOps announcement failed"` if you prefer the pipeline to stay green. The commands above fail the step, which makes a wrong key or URL obvious the first time.

## Related

- [Deployments](../product/deployments.md): where markers appear and how to record one by hand.
- [Ship a release safely](../workflows/ship-a-release-safely.md): a complete release routine using deployments and alerts.
