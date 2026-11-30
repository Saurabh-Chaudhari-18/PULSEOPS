package com.pulseops.deployment.api;

import java.util.UUID;

import com.pulseops.common.tenancy.OrgAccess;
import com.pulseops.common.tenancy.Permissions;
import com.pulseops.common.tenancy.RequiresPermission;
import com.pulseops.deployment.service.DeploymentService;
import com.pulseops.deployment.service.DeploymentService.DeploymentInput;
import com.pulseops.deployment.service.DeploymentService.DeploymentList;
import com.pulseops.deployment.service.DeploymentService.DeploymentView;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Deployment history for the web app (ADR-031). Pipelines announce deployments via ingestion. */
@RestController
@RequestMapping("/api/v1/organizations/{orgId}")
public class DeploymentController {

    private final DeploymentService deployments;

    public DeploymentController(DeploymentService deployments) {
        this.deployments = deployments;
    }

    @GetMapping("/deployments")
    @RequiresPermission(Permissions.TELEMETRY_READ)
    public DeploymentList list(@PathVariable UUID orgId, OrgAccess access,
                               @RequestParam(required = false) String from,
                               @RequestParam(required = false) String to,
                               @RequestParam(required = false) UUID serviceId,
                               @RequestParam(required = false) UUID projectId,
                               @RequestParam(required = false) Integer limit) {
        return deployments.list(access, from, to, serviceId, projectId, limit);
    }

    @PostMapping("/services/{serviceId}/deployments")
    @RequiresPermission(Permissions.PROJECT_MANAGE)
    @ResponseStatus(HttpStatus.CREATED)
    public DeploymentView record(@PathVariable UUID orgId, @PathVariable UUID serviceId, OrgAccess access,
                                 @RequestBody DeploymentInput input) {
        return deployments.record(access, serviceId, input);
    }

    @DeleteMapping("/deployments/{deploymentId}")
    @RequiresPermission(Permissions.PROJECT_MANAGE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable UUID orgId, @PathVariable UUID deploymentId, OrgAccess access) {
        deployments.delete(access, deploymentId);
    }
}
