package com.pulseops.errors.api;

import java.util.UUID;

import com.pulseops.common.tenancy.OrgAccess;
import com.pulseops.common.tenancy.Permissions;
import com.pulseops.common.tenancy.RequiresPermission;
import com.pulseops.errors.service.ErrorIssueService;
import com.pulseops.errors.service.ErrorIssueService.IssueDetail;
import com.pulseops.errors.service.ErrorIssueService.IssueList;
import com.pulseops.errors.service.ErrorIssueService.IssueUpdate;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Error tracking: issues grouped from error log lines (ADR-036). */
@RestController
@RequestMapping("/api/v1/organizations/{orgId}/errors")
public class ErrorIssueController {

    private final ErrorIssueService issues;

    public ErrorIssueController(ErrorIssueService issues) {
        this.issues = issues;
    }

    @GetMapping
    @RequiresPermission(Permissions.TELEMETRY_READ)
    public IssueList list(@PathVariable UUID orgId, OrgAccess access,
                          @RequestParam(required = false) String from,
                          @RequestParam(required = false) String to,
                          @RequestParam(required = false) UUID serviceId,
                          @RequestParam(required = false) UUID projectId,
                          @RequestParam(required = false) String status,
                          @RequestParam(required = false) String q,
                          @RequestParam(required = false) String sort,
                          @RequestParam(required = false) Integer page,
                          @RequestParam(required = false) Integer size) {
        return issues.list(access, from, to, serviceId, projectId, status, q, sort, page, size);
    }

    @GetMapping("/{issueId}")
    @RequiresPermission(Permissions.TELEMETRY_READ)
    public IssueDetail get(@PathVariable UUID orgId, @PathVariable UUID issueId, OrgAccess access,
                           @RequestParam(required = false) String from,
                           @RequestParam(required = false) String to) {
        return issues.get(access, issueId, from, to);
    }

    /** Triage — resolve, ignore, reopen, assign — is incident work, open to members as well. */
    @PatchMapping("/{issueId}")
    @RequiresPermission(Permissions.INCIDENT_MANAGE)
    public IssueDetail update(@PathVariable UUID orgId, @PathVariable UUID issueId, OrgAccess access,
                              @RequestBody IssueUpdate update) {
        return issues.update(access, issueId, update);
    }
}
