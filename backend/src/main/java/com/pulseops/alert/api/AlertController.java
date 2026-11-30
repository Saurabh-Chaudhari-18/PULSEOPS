package com.pulseops.alert.api;

import java.time.Clock;
import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;

import com.pulseops.alert.service.AlertEvaluator;
import com.pulseops.alert.service.AlertService;
import com.pulseops.alert.service.AlertService.ChannelRequest;
import com.pulseops.alert.service.AlertService.ChannelView;
import com.pulseops.alert.service.AlertService.EventPage;
import com.pulseops.alert.service.AlertService.NotificationView;
import com.pulseops.alert.service.AlertService.RuleRequest;
import com.pulseops.alert.service.AlertService.RuleView;
import com.pulseops.common.ratelimit.SensitiveActionLimits;
import com.pulseops.common.tenancy.OrgAccess;
import com.pulseops.common.tenancy.Permissions;
import com.pulseops.common.tenancy.RequiresPermission;
import com.pulseops.monitoring.service.TimeWindow;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Alert rules, notification channels and alert history (Phase 15). */
@RestController
@RequestMapping("/api/v1/organizations/{orgId}/alerts")
public class AlertController {

    private final AlertService alerts;
    private final AlertEvaluator evaluator;
    private final Clock clock;
    private final SensitiveActionLimits limits;

    public AlertController(AlertService alerts, AlertEvaluator evaluator, Clock clock, SensitiveActionLimits limits) {
        this.alerts = alerts;
        this.evaluator = evaluator;
        this.clock = clock;
        this.limits = limits;
    }

    @GetMapping("/rules")
    @RequiresPermission(Permissions.INCIDENT_READ)
    public List<RuleView> rules(@PathVariable UUID orgId, OrgAccess access) {
        return alerts.rules(access);
    }

    @PostMapping("/rules")
    @ResponseStatus(HttpStatus.CREATED)
    @RequiresPermission(Permissions.ALERT_MANAGE)
    public RuleView createRule(@PathVariable UUID orgId, OrgAccess access, @Valid @RequestBody RuleRequest request) {
        return alerts.createRule(access, request);
    }

    @GetMapping("/rules/{ruleId}")
    @RequiresPermission(Permissions.INCIDENT_READ)
    public RuleView rule(@PathVariable UUID orgId, @PathVariable UUID ruleId, OrgAccess access) {
        return alerts.rule(access, ruleId);
    }

    @PutMapping("/rules/{ruleId}")
    @RequiresPermission(Permissions.ALERT_MANAGE)
    public RuleView updateRule(@PathVariable UUID orgId, @PathVariable UUID ruleId, OrgAccess access,
                               @Valid @RequestBody RuleRequest request) {
        return alerts.updateRule(access, ruleId, request);
    }

    @DeleteMapping("/rules/{ruleId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @RequiresPermission(Permissions.ALERT_MANAGE)
    public void deleteRule(@PathVariable UUID orgId, @PathVariable UUID ruleId, OrgAccess access) {
        alerts.deleteRule(access, ruleId);
    }

    @GetMapping("/channels")
    @RequiresPermission(Permissions.INCIDENT_READ)
    public List<ChannelView> channels(@PathVariable UUID orgId, OrgAccess access) {
        return alerts.channels(access);
    }

    @PostMapping("/channels")
    @ResponseStatus(HttpStatus.CREATED)
    @RequiresPermission(Permissions.ALERT_MANAGE)
    public ChannelView createChannel(@PathVariable UUID orgId, OrgAccess access,
                                     @Valid @RequestBody ChannelRequest request) {
        return alerts.createChannel(access, request);
    }

    @PatchMapping("/channels/{channelId}")
    @RequiresPermission(Permissions.ALERT_MANAGE)
    public ChannelView updateChannel(@PathVariable UUID orgId, @PathVariable UUID channelId, OrgAccess access,
                                     @Valid @RequestBody ChannelRequest request) {
        return alerts.updateChannel(access, channelId, request);
    }

    @DeleteMapping("/channels/{channelId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @RequiresPermission(Permissions.ALERT_MANAGE)
    public void deleteChannel(@PathVariable UUID orgId, @PathVariable UUID channelId, OrgAccess access) {
        alerts.deleteChannel(access, channelId);
    }

    /** Sends a test message now; the response says whether it was delivered and, if not, why. */
    @PostMapping("/channels/{channelId}/test")
    @RequiresPermission(Permissions.ALERT_MANAGE)
    public NotificationView test(@PathVariable UUID orgId, @PathVariable UUID channelId, OrgAccess access) {
        limits.testNotification(access.organizationId());
        return alerts.testChannel(access, channelId);
    }

    @GetMapping("/events")
    @RequiresPermission(Permissions.INCIDENT_READ)
    public EventPage events(@PathVariable UUID orgId, OrgAccess access,
                            @RequestParam(required = false) String from,
                            @RequestParam(required = false) String to,
                            @RequestParam(required = false) String state,
                            @RequestParam(required = false) UUID ruleId,
                            @RequestParam(required = false) UUID serviceId,
                            @RequestParam(required = false) String cursor,
                            @RequestParam(required = false) Integer limit) {
        return alerts.events(access, TimeWindow.parse(from, to, null, clock), state, ruleId, serviceId, cursor, limit);
    }

    @GetMapping("/notifications")
    @RequiresPermission(Permissions.INCIDENT_READ)
    public List<NotificationView> notifications(@PathVariable UUID orgId, OrgAccess access,
                                                @RequestParam(required = false) Integer limit) {
        return alerts.notifications(access, limit);
    }

    /** Health of the evaluator (no tenant data). */
    @GetMapping("/status")
    @RequiresPermission(Permissions.INCIDENT_READ)
    public AlertEvaluator.Status status(@PathVariable UUID orgId, OrgAccess access) {
        return evaluator.statusFor(access.organizationId());
    }
}
