package com.pulseops.retention.api;

import java.util.List;
import java.util.UUID;

import com.pulseops.common.tenancy.OrgAccess;
import com.pulseops.common.tenancy.Permissions;
import com.pulseops.common.tenancy.RequiresPermission;
import com.pulseops.retention.service.RetentionService;
import com.pulseops.retention.service.RetentionService.Status;
import com.pulseops.retention.service.RetentionService.TypeView;

import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** How long each kind of data is kept (Phase 17). */
@RestController
@RequestMapping("/api/v1/organizations/{orgId}/retention")
public class RetentionController {

    public record RetentionRequest(Integer retentionDays) {
    }

    private final RetentionService retention;

    public RetentionController(RetentionService retention) {
        this.retention = retention;
    }

    /** Periods per data type; {@code usage=true} adds stored rows (capped at one million) and the oldest record. */
    @GetMapping
    @RequiresPermission(Permissions.TELEMETRY_READ)
    public List<TypeView> list(@PathVariable UUID orgId, OrgAccess access,
                               @RequestParam(required = false, defaultValue = "false") boolean usage) {
        return retention.list(access, usage);
    }

    @PutMapping("/{dataType}")
    @RequiresPermission(Permissions.ORG_MANAGE)
    public List<TypeView> set(@PathVariable UUID orgId, @PathVariable String dataType, OrgAccess access,
                              @RequestBody RetentionRequest request) {
        return retention.set(access, dataType, request.retentionDays());
    }

    @DeleteMapping("/{dataType}")
    @RequiresPermission(Permissions.ORG_MANAGE)
    public List<TypeView> reset(@PathVariable UUID orgId, @PathVariable String dataType, OrgAccess access) {
        return retention.reset(access, dataType);
    }

    @GetMapping("/status")
    @RequiresPermission(Permissions.TELEMETRY_READ)
    public Status status(@PathVariable UUID orgId, OrgAccess access) {
        return retention.statusFor(access.organizationId());
    }
}
