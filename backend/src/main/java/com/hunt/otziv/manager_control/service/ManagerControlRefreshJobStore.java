package com.hunt.otziv.manager_control.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Slf4j
public class ManagerControlRefreshJobStore {

    private static final String RESOURCE_TYPE = "manager_control_refresh";
    private static final String COORDINATION_RESOURCE_TYPE = "manager_control_refresh_coordination";
    private static final String COORDINATION_RESOURCE_ID = "scope";
    private static final String SUMMARY_RESOURCE_ID = "summary";
    private static final String SCOPE_PREFIX = "manager-control-refresh:v1:user:";

    private final NamedParameterJdbcTemplate jdbc;

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public RefreshJob createOrFind(long actorId, long authEpoch, Long managerId) {
        String scope = scope(actorId, authEpoch);
        String target = resourceId(managerId);
        String submissionLockName = submissionLockName(scope);
        acquireSubmissionLock(submissionLockName);
        try {
            return createOrFindLocked(scope, target, managerId);
        } finally {
            releaseSubmissionLock(submissionLockName);
        }
    }

    private RefreshJob createOrFindLocked(String scope, String target, Long managerId) {
        lockSubmissionScope(scope);

        List<RefreshJob> activeJobs = activeJobs(scope);
        Optional<RefreshJob> activeSummary = activeJobs.stream()
                .filter(job -> job.managerId() == null)
                .findFirst();
        if (managerId == null) {
            if (activeSummary.isPresent()) {
                return activeSummary.get();
            }
            if (!activeJobs.isEmpty()) {
                throw new ActiveRefreshConflictException();
            }
        } else {
            if (activeSummary.isPresent()) {
                return activeSummary.get();
            }
            Optional<RefreshJob> activeDetail = activeJobs.stream()
                    .filter(job -> managerId.equals(job.managerId()))
                    .findFirst();
            if (activeDetail.isPresent()) {
                return activeDetail.get();
            }
        }

        String jobId = UUID.randomUUID().toString();
        byte[] idempotencyKeyHash = sha256("refresh-job|" + jobId);
        byte[] requestHash = sha256("refresh|" + target + "|" + LocalDate.now());

        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("scope", scope)
                .addValue("idempotencyKeyHash", idempotencyKeyHash)
                .addValue("requestHash", requestHash)
                .addValue("resourceType", RESOURCE_TYPE)
                .addValue("resourceId", target)
                .addValue("jobId", jobId);
        jdbc.update("""
                INSERT INTO command_idempotency (
                    command_scope, idempotency_key_hash, request_hash, status,
                    resource_type, resource_id, external_reference,
                    expires_at, created_at, updated_at
                ) VALUES (
                    :scope, :idempotencyKeyHash, :requestHash, 'PENDING',
                    :resourceType, :resourceId, :jobId,
                    TIMESTAMPADD(DAY, 2, CURRENT_TIMESTAMP(6)),
                    CURRENT_TIMESTAMP(6), CURRENT_TIMESTAMP(6)
                )
                """, params);

        return jdbc.query("""
                        SELECT command_idempotency_id, command_scope, status,
                               resource_id, external_reference, processing_started_at,
                               completed_at, last_error, created_at
                        FROM command_idempotency
                        WHERE command_scope = :scope
                          AND idempotency_key_hash = :idempotencyKeyHash
                          AND resource_type = :resourceType
                        LIMIT 1
                        """, params, (rs, rowNum) -> mapJob(
                        rs.getLong("command_idempotency_id"),
                        rs.getString("command_scope"),
                        rs.getString("status"),
                        rs.getString("resource_id"),
                        rs.getString("external_reference"),
                        rs.getTimestamp("processing_started_at"),
                        rs.getTimestamp("completed_at"),
                        rs.getString("last_error"),
                        rs.getTimestamp("created_at"),
                        true
                )).stream()
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("Refresh job was not persisted"));
    }

    private void lockSubmissionScope(String scope) {
        byte[] coordinationHash = sha256("manager-control-refresh-coordination-v1");
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("scope", scope)
                .addValue("coordinationHash", coordinationHash)
                .addValue("requestHash", coordinationHash)
                .addValue("resourceType", COORDINATION_RESOURCE_TYPE)
                .addValue("resourceId", COORDINATION_RESOURCE_ID);
        jdbc.update("""
                INSERT IGNORE INTO command_idempotency (
                    command_scope, idempotency_key_hash, request_hash, status,
                    resource_type, resource_id, response_status,
                    expires_at, completed_at, created_at, updated_at
                ) VALUES (
                    :scope, :coordinationHash, :requestHash, 'SUCCEEDED',
                    :resourceType, :resourceId, 204,
                    TIMESTAMPADD(DAY, 3650, CURRENT_TIMESTAMP(6)), CURRENT_TIMESTAMP(6),
                    CURRENT_TIMESTAMP(6), CURRENT_TIMESTAMP(6)
                )
                """, params);
        Long rowId = jdbc.query("""
                        SELECT command_idempotency_id
                        FROM command_idempotency
                        WHERE command_scope = :scope
                          AND idempotency_key_hash = :coordinationHash
                          AND resource_type = :resourceType
                        FOR UPDATE
                        """, params, (rs, rowNum) -> rs.getLong("command_idempotency_id"))
                .stream()
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("Refresh coordination row was not persisted"));
        if (rowId <= 0) {
            throw new IllegalStateException("Invalid refresh coordination row");
        }
    }

    private String submissionLockName(String scope) {
        return "mc-refresh:" + HexFormat.of()
                .formatHex(sha256(scope))
                .substring(0, 48);
    }

    private void acquireSubmissionLock(String lockName) {
        Long acquired = jdbc.queryForObject(
                "SELECT GET_LOCK(:lockName, 2)",
                new MapSqlParameterSource("lockName", lockName),
                Long.class
        );
        if (!Long.valueOf(1L).equals(acquired)) {
            throw new IllegalStateException("Refresh submission lock is unavailable");
        }
    }

    private void releaseSubmissionLock(String lockName) {
        Long released = jdbc.queryForObject(
                "SELECT RELEASE_LOCK(:lockName)",
                new MapSqlParameterSource("lockName", lockName),
                Long.class
        );
        if (!Long.valueOf(1L).equals(released)) {
            log.error("MANAGER_CONTROL_REFRESH_SUBMISSION_LOCK_RELEASE_FAILED");
            throw new IllegalStateException("Refresh submission lock was not released");
        }
    }

    private List<RefreshJob> activeJobs(String scope) {
        return jdbc.query("""
                        SELECT command_idempotency_id, command_scope, status,
                               resource_id, external_reference, processing_started_at,
                               completed_at, last_error, created_at
                        FROM command_idempotency
                        WHERE command_scope = :scope
                          AND resource_type = :resourceType
                          AND expires_at > CURRENT_TIMESTAMP(6)
                          AND status IN ('PENDING', 'IN_PROGRESS')
                        ORDER BY created_at, command_idempotency_id
                        FOR UPDATE
                        """, new MapSqlParameterSource()
                        .addValue("scope", scope)
                        .addValue("resourceType", RESOURCE_TYPE), (rs, rowNum) -> mapJob(
                        rs.getLong("command_idempotency_id"),
                        rs.getString("command_scope"),
                        rs.getString("status"),
                        rs.getString("resource_id"),
                        rs.getString("external_reference"),
                        rs.getTimestamp("processing_started_at"),
                        rs.getTimestamp("completed_at"),
                        rs.getString("last_error"),
                        rs.getTimestamp("created_at"),
                        false
                ));
    }

    public Optional<RefreshJob> findVisible(String jobId, long actorId, boolean administrator) {
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("jobId", jobId)
                .addValue("resourceType", RESOURCE_TYPE)
                .addValue("actorScope", SCOPE_PREFIX + actorId + ":epoch:%");
        String accessPredicate = administrator
                ? ""
                : " AND command_scope LIKE :actorScope ";
        return jdbc.query("""
                        SELECT command_idempotency_id, command_scope, status,
                               resource_id, external_reference, processing_started_at,
                               completed_at, last_error, created_at
                        FROM command_idempotency
                        WHERE external_reference = :jobId
                          AND resource_type = :resourceType
                        """ + accessPredicate + " LIMIT 1", params, (rs, rowNum) -> mapJob(
                        rs.getLong("command_idempotency_id"),
                        rs.getString("command_scope"),
                        rs.getString("status"),
                        rs.getString("resource_id"),
                        rs.getString("external_reference"),
                        rs.getTimestamp("processing_started_at"),
                        rs.getTimestamp("completed_at"),
                        rs.getString("last_error"),
                        rs.getTimestamp("created_at"),
                        false
                )).stream().findFirst();
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Optional<ClaimedRefreshJob> claim(long rowId, String processingOwner, Duration leaseDuration) {
        String token = UUID.randomUUID().toString();
        long leaseSeconds = boundedLeaseSeconds(leaseDuration);
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("rowId", rowId)
                .addValue("token", token)
                .addValue("owner", asciiToken(processingOwner, 128))
                .addValue("leaseSeconds", leaseSeconds)
                .addValue("resourceType", RESOURCE_TYPE);
        int claimed = jdbc.update("""
                UPDATE command_idempotency
                SET status = 'IN_PROGRESS',
                    processing_token = :token,
                    processing_owner = :owner,
                    processing_started_at = CURRENT_TIMESTAMP(6),
                    processing_lease_until = TIMESTAMPADD(SECOND, :leaseSeconds, CURRENT_TIMESTAMP(6)),
                    completed_at = NULL,
                    response_status = NULL,
                    response_body = NULL,
                    last_error = NULL,
                    updated_at = CURRENT_TIMESTAMP(6)
                WHERE command_idempotency_id = :rowId
                  AND resource_type = :resourceType
                  AND expires_at > CURRENT_TIMESTAMP(6)
                  AND (
                      status = 'PENDING'
                      OR (status = 'IN_PROGRESS' AND processing_lease_until <= CURRENT_TIMESTAMP(6))
                  )
                """, params);
        if (claimed != 1) {
            return Optional.empty();
        }
        return jdbc.query("""
                        SELECT command_idempotency_id, command_scope, resource_id,
                               external_reference, processing_token
                        FROM command_idempotency
                        WHERE command_idempotency_id = :rowId
                          AND processing_token = :token
                          AND status = 'IN_PROGRESS'
                        """, params, (rs, rowNum) -> {
                    ScopeParts scope = parseScope(rs.getString("command_scope"));
                    return new ClaimedRefreshJob(
                            rs.getLong("command_idempotency_id"),
                            rs.getString("external_reference"),
                            scope.actorId(),
                            scope.authEpoch(),
                            parseManagerId(rs.getString("resource_id")),
                            rs.getString("processing_token")
                    );
                }).stream().findFirst();
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean markSucceeded(ClaimedRefreshJob job) {
        return terminalUpdate(job, "SUCCEEDED", 204, null) == 1;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean markFailed(ClaimedRefreshJob job, String failureCode) {
        return terminalUpdate(job, "FAILED", 409, failureCode) == 1;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean releaseClaim(ClaimedRefreshJob job) {
        int released = jdbc.update("""
                UPDATE command_idempotency
                SET status = 'PENDING', response_status = NULL,
                    response_body = NULL, last_error = NULL,
                    completed_at = NULL,
                    processing_token = NULL, processing_owner = NULL,
                    processing_started_at = NULL, processing_lease_until = NULL,
                    updated_at = CURRENT_TIMESTAMP(6)
                WHERE command_idempotency_id = :rowId
                  AND resource_type = :resourceType
                  AND status = 'IN_PROGRESS'
                  AND processing_token = :token
                """, new MapSqlParameterSource()
                .addValue("rowId", job.rowId())
                .addValue("token", job.processingToken())
                .addValue("resourceType", RESOURCE_TYPE));
        return released == 1;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean renewLease(ClaimedRefreshJob job, Duration leaseDuration) {
        long leaseSeconds = boundedLeaseSeconds(leaseDuration);
        int renewed = jdbc.update("""
                UPDATE command_idempotency
                SET processing_lease_until = TIMESTAMPADD(SECOND, :leaseSeconds, CURRENT_TIMESTAMP(6)),
                    updated_at = CURRENT_TIMESTAMP(6)
                WHERE command_idempotency_id = :rowId
                  AND resource_type = :resourceType
                  AND status = 'IN_PROGRESS'
                  AND processing_token = :token
                  AND processing_lease_until > CURRENT_TIMESTAMP(6)
                """, new MapSqlParameterSource()
                .addValue("leaseSeconds", leaseSeconds)
                .addValue("rowId", job.rowId())
                .addValue("token", job.processingToken())
                .addValue("resourceType", RESOURCE_TYPE));
        return renewed == 1;
    }

    public List<Long> recoverableIds(int requestedLimit) {
        int limit = Math.max(1, Math.min(requestedLimit, 25));
        return jdbc.queryForList("""
                SELECT command_idempotency_id
                FROM command_idempotency
                WHERE resource_type = :resourceType
                  AND expires_at > CURRENT_TIMESTAMP(6)
                  AND (
                      status = 'PENDING'
                      OR (status = 'IN_PROGRESS' AND processing_lease_until <= CURRENT_TIMESTAMP(6))
                  )
                ORDER BY created_at, command_idempotency_id
                LIMIT :limit
                """, new MapSqlParameterSource()
                .addValue("resourceType", RESOURCE_TYPE)
                .addValue("limit", limit), Long.class);
    }

    @Transactional(readOnly = true, propagation = Propagation.REQUIRES_NEW)
    public QueueHealth queueHealth() {
        return jdbc.queryForObject("""
                SELECT
                    COALESCE(SUM(CASE WHEN status = 'PENDING' THEN 1 ELSE 0 END), 0) AS pending_count,
                    COALESCE(SUM(CASE WHEN status = 'IN_PROGRESS' THEN 1 ELSE 0 END), 0) AS in_progress_count,
                    COALESCE(MAX(CASE
                        WHEN status IN ('PENDING', 'IN_PROGRESS')
                        THEN TIMESTAMPDIFF(SECOND, created_at, CURRENT_TIMESTAMP(6))
                        ELSE 0 END), 0) AS oldest_active_age_seconds,
                    COALESCE(TIMESTAMPDIFF(
                        SECOND,
                        MAX(CASE WHEN status = 'SUCCEEDED' THEN completed_at ELSE NULL END),
                        CURRENT_TIMESTAMP(6)
                    ), -1) AS last_success_age_seconds
                FROM command_idempotency
                WHERE resource_type = :resourceType
                  AND expires_at > CURRENT_TIMESTAMP(6)
                """, new MapSqlParameterSource("resourceType", RESOURCE_TYPE), (rs, rowNum) -> new QueueHealth(
                rs.getLong("pending_count"),
                rs.getLong("in_progress_count"),
                rs.getLong("oldest_active_age_seconds"),
                rs.getLong("last_success_age_seconds")
        ));
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public int purgeExpired(int requestedLimit) {
        int limit = Math.max(1, Math.min(requestedLimit, 1_000));
        return jdbc.update("""
                DELETE FROM command_idempotency
                WHERE resource_type = :resourceType
                  AND expires_at <= CURRENT_TIMESTAMP(6)
                ORDER BY command_idempotency_id
                LIMIT :limit
                """, new MapSqlParameterSource()
                .addValue("resourceType", RESOURCE_TYPE)
                .addValue("limit", limit));
    }

    public Optional<ActorSecurity> actorSecurity(long actorId) {
        List<ActorSecurityRow> rows = jdbc.query("""
                SELECT u.id, u.username, u.active, u.auth_epoch, r.name AS role_name
                FROM users u
                LEFT JOIN users_roles ur ON ur.user_id = u.id
                LEFT JOIN roles r ON r.id = ur.role_id
                WHERE u.id = :actorId
                ORDER BY r.name
                """, new MapSqlParameterSource("actorId", actorId), (rs, rowNum) -> new ActorSecurityRow(
                rs.getLong("id"),
                rs.getString("username"),
                rs.getBoolean("active"),
                rs.getLong("auth_epoch"),
                rs.getString("role_name")
        ));
        if (rows.isEmpty()) {
            return Optional.empty();
        }
        ActorSecurityRow first = rows.getFirst();
        Set<String> roles = new LinkedHashSet<>();
        rows.stream()
                .map(ActorSecurityRow::role)
                .filter(role -> role != null && !role.isBlank())
                .map(String::trim)
                .forEach(roles::add);
        return Optional.of(new ActorSecurity(
                first.actorId(),
                first.username(),
                first.active(),
                first.authEpoch(),
                Set.copyOf(roles)
        ));
    }

    private int terminalUpdate(
            ClaimedRefreshJob job,
            String status,
            int responseStatus,
            String failureCode
    ) {
        return jdbc.update("""
                UPDATE command_idempotency
                SET status = :status,
                    response_status = :responseStatus,
                    response_body = NULL,
                    last_error = :failureCode,
                    completed_at = CURRENT_TIMESTAMP(6),
                    processing_token = NULL,
                    processing_owner = NULL,
                    processing_started_at = NULL,
                    processing_lease_until = NULL,
                    updated_at = CURRENT_TIMESTAMP(6)
                WHERE command_idempotency_id = :rowId
                  AND processing_token = :token
                  AND status = 'IN_PROGRESS'
                  AND resource_type = :resourceType
                """, new MapSqlParameterSource()
                .addValue("status", status)
                .addValue("responseStatus", responseStatus)
                .addValue("failureCode", failureCode == null ? null : asciiToken(failureCode, 80))
                .addValue("rowId", job.rowId())
                .addValue("token", job.processingToken())
                .addValue("resourceType", RESOURCE_TYPE));
    }

    private RefreshJob mapJob(
            long rowId,
            String commandScope,
            String status,
            String target,
            String jobId,
            Timestamp startedAt,
            Timestamp completedAt,
            String failureCode,
            Timestamp requestedAt,
            boolean newlyCreated
    ) {
        ScopeParts scope = parseScope(commandScope);
        return new RefreshJob(
                rowId,
                jobId,
                status,
                scope.actorId(),
                scope.authEpoch(),
                parseManagerId(target),
                toLocalDateTime(requestedAt),
                toLocalDateTime(startedAt),
                toLocalDateTime(completedAt),
                failureCode == null ? null : asciiToken(failureCode, 80),
                newlyCreated
        );
    }

    private String scope(long actorId, long authEpoch) {
        if (actorId <= 0 || authEpoch < 0) {
            throw new IllegalArgumentException("Invalid refresh actor scope");
        }
        return SCOPE_PREFIX + actorId + ":epoch:" + authEpoch;
    }

    private ScopeParts parseScope(String value) {
        if (value == null || !value.startsWith(SCOPE_PREFIX)) {
            throw new IllegalStateException("Invalid refresh job scope");
        }
        String[] parts = value.substring(SCOPE_PREFIX.length()).split(":epoch:", -1);
        if (parts.length != 2) {
            throw new IllegalStateException("Invalid refresh job scope");
        }
        try {
            return new ScopeParts(Long.parseLong(parts[0]), Long.parseLong(parts[1]));
        } catch (NumberFormatException exception) {
            throw new IllegalStateException("Invalid refresh job scope", exception);
        }
    }

    private String resourceId(Long managerId) {
        if (managerId == null) {
            return SUMMARY_RESOURCE_ID;
        }
        if (managerId <= 0) {
            throw new IllegalArgumentException("Invalid manager id");
        }
        return String.valueOf(managerId);
    }

    private Long parseManagerId(String resourceId) {
        if (SUMMARY_RESOURCE_ID.equals(resourceId)) {
            return null;
        }
        try {
            long managerId = Long.parseLong(resourceId);
            if (managerId <= 0) {
                throw new NumberFormatException("non-positive");
            }
            return managerId;
        } catch (NumberFormatException exception) {
            throw new IllegalStateException("Invalid refresh job target", exception);
        }
    }

    private byte[] sha256(String value) {
        try {
            return MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    private long boundedLeaseSeconds(Duration duration) {
        long seconds = duration == null ? 900 : duration.getSeconds();
        return Math.max(60, Math.min(seconds, 3600));
    }

    private String asciiToken(String value, int limit) {
        String normalized = value == null ? "unknown" : value.trim()
                .toUpperCase(Locale.ROOT)
                .replaceAll("[^A-Z0-9._:-]", "_");
        if (normalized.isBlank()) {
            normalized = "unknown";
        }
        return normalized.substring(0, Math.min(limit, normalized.length()));
    }

    private LocalDateTime toLocalDateTime(Timestamp value) {
        return value == null ? null : value.toLocalDateTime();
    }

    public record RefreshJob(
            long rowId,
            String jobId,
            String status,
            long actorId,
            long authEpoch,
            Long managerId,
            LocalDateTime requestedAt,
            LocalDateTime startedAt,
            LocalDateTime completedAt,
            String failureCode,
            boolean newlyCreated
    ) {
    }

    public record ClaimedRefreshJob(
            long rowId,
            String jobId,
            long actorId,
            long authEpoch,
            Long managerId,
            String processingToken
    ) {
    }

    public record ActorSecurity(
            long actorId,
            String username,
            boolean active,
            long authEpoch,
            Set<String> roles
    ) {
    }

    public record QueueHealth(
            long pending,
            long inProgress,
            long oldestActiveAgeSeconds,
            long lastSuccessAgeSeconds
    ) {
    }

    public static final class ActiveRefreshConflictException extends RuntimeException {

        public ActiveRefreshConflictException() {
            super("A detail refresh is already active");
        }
    }

    private record ActorSecurityRow(
            long actorId,
            String username,
            boolean active,
            long authEpoch,
            String role
    ) {
    }

    private record ScopeParts(long actorId, long authEpoch) {
    }
}
