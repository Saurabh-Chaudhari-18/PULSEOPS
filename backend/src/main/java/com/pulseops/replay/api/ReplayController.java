package com.pulseops.replay.api;

import java.util.UUID;

import com.pulseops.common.tenancy.OrgAccess;
import com.pulseops.common.tenancy.Permissions;
import com.pulseops.common.tenancy.RequiresPermission;
import com.pulseops.replay.service.ReplayService;
import com.pulseops.replay.service.ReplayService.ReplayDetail;
import com.pulseops.replay.service.ReplayService.ReplayInput;
import com.pulseops.replay.service.ReplayService.ReplayList;
import com.pulseops.replay.service.ReplayService.RunView;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Replay: anomaly detection over a past period of stored telemetry (ADR-038). Reading needs
 * incident.read; starting, cancelling and deleting a replay need incident.manage, like the other
 * actions that run analysis.
 */
@RestController
@RequestMapping("/api/v1/organizations/{orgId}/replays")
public class ReplayController {

    private final ReplayService replays;

    public ReplayController(ReplayService replays) {
        this.replays = replays;
    }

    @GetMapping
    @RequiresPermission(Permissions.INCIDENT_READ)
    public ReplayList list(@PathVariable UUID orgId, OrgAccess access) {
        return replays.list(access);
    }

    @GetMapping("/{replayId}")
    @RequiresPermission(Permissions.INCIDENT_READ)
    public ReplayDetail get(@PathVariable UUID orgId, @PathVariable UUID replayId, OrgAccess access) {
        return replays.get(access, replayId);
    }

    /** Starts in the background: the answer is the queued replay; poll it for progress. */
    @PostMapping
    @RequiresPermission(Permissions.INCIDENT_MANAGE)
    @ResponseStatus(HttpStatus.ACCEPTED)
    public RunView create(@PathVariable UUID orgId, OrgAccess access, @RequestBody ReplayInput input) {
        return replays.create(access, input);
    }

    @PostMapping("/{replayId}/cancel")
    @RequiresPermission(Permissions.INCIDENT_MANAGE)
    public RunView cancel(@PathVariable UUID orgId, @PathVariable UUID replayId, OrgAccess access) {
        return replays.cancel(access, replayId);
    }

    @DeleteMapping("/{replayId}")
    @RequiresPermission(Permissions.INCIDENT_MANAGE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable UUID orgId, @PathVariable UUID replayId, OrgAccess access) {
        replays.delete(access, replayId);
    }
}
