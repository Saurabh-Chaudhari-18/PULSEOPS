package com.pulseops.topology.api;

import java.time.Clock;
import java.util.UUID;

import com.pulseops.common.tenancy.OrgAccess;
import com.pulseops.common.tenancy.Permissions;
import com.pulseops.common.tenancy.RequiresPermission;
import com.pulseops.monitoring.service.TimeWindow;
import com.pulseops.topology.service.TopologyService;
import com.pulseops.topology.service.TopologyService.DependencyMap;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The dependency map: services, what they call, and how those calls perform (ADR-033). */
@RestController
@RequestMapping("/api/v1/organizations/{orgId}/dependencies")
public class TopologyController {

    private final TopologyService topology;
    private final Clock clock;

    public TopologyController(TopologyService topology, Clock clock) {
        this.topology = topology;
        this.clock = clock;
    }

    @GetMapping
    @RequiresPermission(Permissions.TELEMETRY_READ)
    public DependencyMap map(@PathVariable UUID orgId, OrgAccess access, @RequestParam(required = false) String from,
                             @RequestParam(required = false) String to,
                             @RequestParam(required = false) UUID projectId,
                             @RequestParam(required = false) UUID serviceId) {
        return topology.map(access, TimeWindow.parse(from, to, null, clock), projectId, serviceId);
    }
}
