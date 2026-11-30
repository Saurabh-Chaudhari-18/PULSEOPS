package com.pulseops.deployment.service;

/** SQL for deployments. Every statement filters by organization as well as relying on RLS. */
final class DeploymentSql {

    private DeploymentSql() {
    }

    /** service id (text): serialises version tracking for one service until the transaction ends. */
    static final String LOCK_SERVICE = "SELECT pg_advisory_xact_lock(hashtextextended(?, 31))";

    /** org, service: the service's newest deployment. */
    static final String LATEST_OF_SERVICE = """
            SELECT id, version, deployed_at, last_seen_at
            FROM deployments
            WHERE organization_id = ? AND service_id = ?
            ORDER BY deployed_at DESC, created_at DESC
            LIMIT 1
            """;

    /** org, service, version: the newest deployment of this version. */
    static final String LATEST_OF_VERSION = """
            SELECT id, version, deployed_at, last_seen_at
            FROM deployments
            WHERE organization_id = ? AND service_id = ? AND version = ?
            ORDER BY deployed_at DESC, created_at DESC
            LIMIT 1
            """;

    /** seen, environment, commit, id, org, seen: records that the version is still running. */
    static final String TOUCH = """
            UPDATE deployments
            SET last_seen_at = greatest(coalesce(last_seen_at, ?), ?),
                environment = coalesce(environment, ?),
                commit_sha = coalesce(commit_sha, ?)
            WHERE id = ? AND organization_id = ?
            """;

    static final String INSERT = """
            INSERT INTO deployments (organization_id, project_id, service_id, version, environment, source,
                                     description, commit_sha, deployed_at, last_seen_at, created_by)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            RETURNING id
            """;

    /** org, service: the service's project and name, if it exists and is not deleted. */
    static final String SERVICE = """
            SELECT project_id, name FROM services
            WHERE id = ? AND organization_id = ? AND deleted_at IS NULL
            """;

    private static final String VIEW_COLUMNS = """
            SELECT d.id, d.service_id, s.name AS service_name, d.project_id, d.version,
                   (SELECT p.version FROM deployments p
                    WHERE p.organization_id = d.organization_id AND p.service_id = d.service_id
                      AND (p.deployed_at, p.created_at) < (d.deployed_at, d.created_at)
                    ORDER BY p.deployed_at DESC, p.created_at DESC
                    LIMIT 1) AS previous_version,
                   d.environment, d.source, d.description, d.commit_sha, d.deployed_at, d.last_seen_at, d.created_at
            FROM deployments d
            JOIN services s ON s.id = d.service_id AND s.organization_id = d.organization_id
            """;

    /** org, service, service, project, project, from, to, limit. */
    static final String LIST = VIEW_COLUMNS + """
            WHERE d.organization_id = ?
              AND (?::uuid IS NULL OR d.service_id = ?)
              AND (?::uuid IS NULL OR d.project_id = ?)
              AND d.deployed_at >= ? AND d.deployed_at < ?
              AND s.deleted_at IS NULL
            ORDER BY d.deployed_at DESC, d.created_at DESC
            LIMIT ?
            """;

    /** org, id. */
    static final String ONE = VIEW_COLUMNS + """
            WHERE d.organization_id = ? AND d.id = ?
            """;

    /** id, org. */
    static final String DELETE = "DELETE FROM deployments WHERE id = ? AND organization_id = ?";
}
