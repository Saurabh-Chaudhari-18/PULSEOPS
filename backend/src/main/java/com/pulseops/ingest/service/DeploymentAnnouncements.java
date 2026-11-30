package com.pulseops.ingest.service;

import java.io.IOException;
import java.util.UUID;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.pulseops.common.error.ApiException;
import com.pulseops.common.tenancy.TenantContext;
import com.pulseops.credential.service.CredentialAuthenticator;
import com.pulseops.credential.service.CredentialAuthenticator.AuthenticatedKey;
import com.pulseops.deployment.service.DeploymentService;
import com.pulseops.deployment.service.DeploymentService.DeploymentInput;
import com.pulseops.deployment.service.DeploymentService.DeploymentView;
import com.pulseops.ingest.api.IngestRequests;

import org.springframework.stereotype.Service;

/**
 * Deployment announcements from CI/CD pipelines (ADR-031): authenticated, rate-limited and
 * attributed to a service exactly like telemetry, then stored synchronously (they are rare
 * and the pipeline wants to know they were recorded).
 */
@Service
public class DeploymentAnnouncements {

    private final CredentialAuthenticator authenticator;
    private final IngestTargetResolver targets;
    private final IngestRateLimiter rateLimiter;
    private final DeploymentService deployments;
    private final ObjectMapper objectMapper;

    public DeploymentAnnouncements(CredentialAuthenticator authenticator, IngestTargetResolver targets,
                                   IngestRateLimiter rateLimiter, DeploymentService deployments,
                                   ObjectMapper objectMapper) {
        this.authenticator = authenticator;
        this.targets = targets;
        this.rateLimiter = rateLimiter;
        this.deployments = deployments;
        this.objectMapper = objectMapper;
    }

    public DeploymentView announce(String rawKey, byte[] body) {
        AuthenticatedKey key = authenticator.authenticate(rawKey);
        rateLimiter.check(key.credentialId());
        IngestRequests.DeploymentAnnouncement request = parse(body);
        return TenantContext.callInOrganization(key.organizationId(), () -> {
            UUID serviceId = targets.resolve(key, request.service(), true);
            DeploymentView view = deployments.announce(key.organizationId(), serviceId, new DeploymentInput(
                    request.version(), request.environment(), request.description(), request.commitSha(),
                    request.deployedAt()));
            authenticator.markUsed(key);
            return view;
        });
    }

    private IngestRequests.DeploymentAnnouncement parse(byte[] body) {
        try {
            IngestRequests.DeploymentAnnouncement request =
                    objectMapper.readValue(body, IngestRequests.DeploymentAnnouncement.class);
            if (request == null) {
                throw ApiException.badRequest("MALFORMED_JSON", "Body must be a JSON object");
            }
            return request;
        } catch (IOException e) {
            throw ApiException.badRequest("MALFORMED_JSON", "Body is not valid JSON for a deployment announcement");
        }
    }
}
