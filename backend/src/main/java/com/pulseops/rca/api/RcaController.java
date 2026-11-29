package com.pulseops.rca.api;

import java.util.Map;
import java.util.UUID;

import com.pulseops.audit.service.AuditService;
import com.pulseops.common.tenancy.OrgAccess;
import com.pulseops.common.tenancy.Permissions;
import com.pulseops.common.tenancy.RequiresPermission;
import com.pulseops.rca.service.RcaService;
import com.pulseops.rca.service.RcaService.Analysis;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Root-cause hypotheses, troubleshooting steps and similar past incidents of an incident. */
@RestController
@RequestMapping("/api/v1/organizations/{orgId}/incidents/{incidentId}/analysis")
public class RcaController {

    private final RcaService rca;
    private final AuditService audit;

    public RcaController(RcaService rca, AuditService audit) {
        this.rca = rca;
        this.audit = audit;
    }

    /** The stored analysis; {@code analyzedAt} is null when none has run yet. */
    @GetMapping
    @RequiresPermission(Permissions.INCIDENT_READ)
    public Analysis get(@PathVariable UUID orgId, @PathVariable UUID incidentId, OrgAccess access) {
        return rca.get(access, incidentId);
    }

    /** Analyse again with the latest telemetry. */
    @PostMapping
    @RequiresPermission(Permissions.INCIDENT_MANAGE)
    public Analysis run(@PathVariable UUID orgId, @PathVariable UUID incidentId, OrgAccess access) {
        Analysis analysis = rca.analyze(access, incidentId, access.userId());
        audit.record(access.userId(), "incident.analysis_run", "incident", incidentId,
                Map.of("hypotheses", analysis.hypotheses().size()));
        return analysis;
    }
}
