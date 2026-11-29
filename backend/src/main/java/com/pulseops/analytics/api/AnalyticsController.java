package com.pulseops.analytics.api;

import java.time.Clock;
import java.util.UUID;

import com.pulseops.analytics.service.AnalyticsService;
import com.pulseops.analytics.service.AnalyticsService.IncidentAnalytics;
import com.pulseops.analytics.service.AnalyticsService.Reliability;
import com.pulseops.common.tenancy.OrgAccess;
import com.pulseops.common.tenancy.Permissions;
import com.pulseops.common.tenancy.RequiresPermission;
import com.pulseops.monitoring.service.ApiMonitoringService;
import com.pulseops.monitoring.service.MonitoringViews.EndpointRanking;
import com.pulseops.monitoring.service.MonitoringViews.TimeSeries;
import com.pulseops.monitoring.service.TimeWindow;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Organization-wide trends and statistics (Phase 16). */
@RestController
@RequestMapping("/api/v1/organizations/{orgId}/analytics")
public class AnalyticsController {

    private final AnalyticsService analytics;
    private final ApiMonitoringService api;
    private final Clock clock;

    public AnalyticsController(AnalyticsService analytics, ApiMonitoringService api, Clock clock) {
        this.analytics = analytics;
        this.api = api;
        this.clock = clock;
    }

    @GetMapping("/traffic")
    @RequiresPermission(Permissions.ANALYTICS_READ)
    public TimeSeries traffic(@PathVariable UUID orgId, OrgAccess access, @RequestParam(required = false) String from,
                              @RequestParam(required = false) String to, @RequestParam(required = false) Integer step,
                              @RequestParam(required = false) UUID projectId) {
        return api.organizationSeries(access, TimeWindow.parse(from, to, step, clock), projectId);
    }

    @GetMapping("/endpoints")
    @RequiresPermission(Permissions.ANALYTICS_READ)
    public EndpointRanking endpoints(@PathVariable UUID orgId, OrgAccess access,
                                     @RequestParam(required = false) String from,
                                     @RequestParam(required = false) String to,
                                     @RequestParam(required = false) UUID projectId,
                                     @RequestParam(required = false) String sort,
                                     @RequestParam(required = false) Integer limit) {
        return api.topEndpoints(access, TimeWindow.parse(from, to, null, clock), projectId, sort, limit);
    }

    @GetMapping("/incidents")
    @RequiresPermission(Permissions.ANALYTICS_READ)
    public IncidentAnalytics incidents(@PathVariable UUID orgId, OrgAccess access,
                                       @RequestParam(required = false) String from,
                                       @RequestParam(required = false) String to,
                                       @RequestParam(required = false) Integer step) {
        return analytics.incidents(access, TimeWindow.parse(from, to, step, clock));
    }

    @GetMapping("/reliability")
    @RequiresPermission(Permissions.ANALYTICS_READ)
    public Reliability reliability(@PathVariable UUID orgId, OrgAccess access,
                                   @RequestParam(required = false) String from,
                                   @RequestParam(required = false) String to,
                                   @RequestParam(required = false) UUID projectId) {
        return analytics.reliability(access, TimeWindow.parse(from, to, null, clock), projectId);
    }
}
