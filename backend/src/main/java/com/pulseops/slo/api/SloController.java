package com.pulseops.slo.api;

import java.util.UUID;

import com.pulseops.common.tenancy.OrgAccess;
import com.pulseops.common.tenancy.Permissions;
import com.pulseops.common.tenancy.RequiresPermission;
import com.pulseops.slo.service.SloService;
import com.pulseops.slo.service.SloService.RecommendedAlertsInput;
import com.pulseops.slo.service.SloService.SloDetail;
import com.pulseops.slo.service.SloService.SloInput;
import com.pulseops.slo.service.SloService.SloList;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Service level objectives and error budgets (ADR-035). */
@RestController
@RequestMapping("/api/v1/organizations/{orgId}/slos")
public class SloController {

    private final SloService slos;

    public SloController(SloService slos) {
        this.slos = slos;
    }

    @GetMapping
    @RequiresPermission(Permissions.TELEMETRY_READ)
    public SloList list(@PathVariable UUID orgId, OrgAccess access,
                        @RequestParam(required = false) UUID projectId,
                        @RequestParam(required = false) UUID serviceId) {
        return slos.list(access, projectId, serviceId);
    }

    @GetMapping("/{sloId}")
    @RequiresPermission(Permissions.TELEMETRY_READ)
    public SloDetail get(@PathVariable UUID orgId, @PathVariable UUID sloId, OrgAccess access) {
        return slos.get(access, sloId);
    }

    @PostMapping
    @RequiresPermission(Permissions.PROJECT_MANAGE)
    @ResponseStatus(HttpStatus.CREATED)
    public SloDetail create(@PathVariable UUID orgId, OrgAccess access, @RequestBody SloInput input) {
        return slos.create(access, input);
    }

    @PutMapping("/{sloId}")
    @RequiresPermission(Permissions.PROJECT_MANAGE)
    public SloDetail update(@PathVariable UUID orgId, @PathVariable UUID sloId, OrgAccess access,
                            @RequestBody SloInput input) {
        return slos.update(access, sloId, input);
    }

    @DeleteMapping("/{sloId}")
    @RequiresPermission(Permissions.PROJECT_MANAGE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable UUID orgId, @PathVariable UUID sloId, OrgAccess access) {
        slos.delete(access, sloId);
    }

    /** Creating alert rules needs alert.manage, which only owners and admins hold, like project.manage. */
    @PostMapping("/{sloId}/recommended-alerts")
    @RequiresPermission(Permissions.ALERT_MANAGE)
    @ResponseStatus(HttpStatus.CREATED)
    public SloDetail recommendedAlerts(@PathVariable UUID orgId, @PathVariable UUID sloId, OrgAccess access,
                                       @RequestBody(required = false) RecommendedAlertsInput input) {
        return slos.addRecommendedAlerts(access, sloId, input);
    }
}
