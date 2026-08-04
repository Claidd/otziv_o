package com.hunt.otziv.manager_control.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hunt.otziv.manager_control.dto.ManagerControlManagerResponse;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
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
public class ManagerControlReadModelStore {

    private static final int SCHEMA_VERSION = 1;
    public static final long ABSENT_SOURCE_REVISION = -1L;

    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper objectMapper;

    /**
     * Captures the source revision before a snapshot is calculated. This is a
     * consistent (non-locking) read in the surrounding business transaction:
     * later concurrent mutations advance the database revision and make the
     * delayed writer fail closed without holding long-lived cross-table locks.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Map<Long, Long> captureSourceRevisions(LocalDate date, Collection<Long> managerIds) {
        List<Long> normalizedIds = normalizedIds(managerIds);
        if (date == null || normalizedIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, Long> revisions = new LinkedHashMap<>();
        normalizedIds.forEach(managerId -> revisions.put(managerId, ABSENT_SOURCE_REVISION));
        jdbc.queryForList("""
                SELECT manager_id, source_revision
                FROM manager_control_read_models
                WHERE control_date = :controlDate
                  AND manager_id IN (:managerIds)
                ORDER BY manager_id
                """, new MapSqlParameterSource()
                .addValue("controlDate", date)
                .addValue("managerIds", normalizedIds)).forEach(row -> revisions.put(
                        ((Number) row.get("manager_id")).longValue(),
                        ((Number) row.get("source_revision")).longValue()
                ));
        return Map.copyOf(revisions);
    }

    /**
     * Publishes only snapshots calculated from the same source revision. The
     * Existing revisions deliberately use conditional UPDATE rather than
     * UPSERT. A build that observed no row uses INSERT IGNORE, so a concurrent
     * dirty insert wins and can never be overwritten by the delayed writer.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public SaveResult saveIfUnchanged(
            LocalDate date,
            Collection<ManagerControlManagerResponse> responses,
            Map<Long, Long> expectedRevisions
    ) {
        if (date == null || responses == null || responses.isEmpty()
                || expectedRevisions == null || expectedRevisions.isEmpty()) {
            return new SaveResult(0, 0);
        }
        int attempted = 0;
        int written = 0;
        Set<Long> seen = new java.util.HashSet<>();
        for (ManagerControlManagerResponse response : responses) {
            if (response == null || response.managerId() == null || response.managerId() <= 0
                    || !seen.add(response.managerId())) {
                continue;
            }
            Long expectedRevision = expectedRevisions.get(response.managerId());
            if (expectedRevision == null || expectedRevision < ABSENT_SOURCE_REVISION) {
                continue;
            }
            attempted++;
            MapSqlParameterSource parameters = new MapSqlParameterSource()
                    .addValue("managerId", response.managerId())
                    .addValue("controlDate", date)
                    .addValue("sourceRevision", expectedRevision)
                    .addValue("schemaVersion", SCHEMA_VERSION)
                    .addValue("payload", serialize(response));
            if (expectedRevision == ABSENT_SOURCE_REVISION) {
                written += jdbc.update("""
                        INSERT IGNORE INTO manager_control_read_models (
                            manager_id, control_date, source_revision, schema_version, payload,
                            generated_at, created_at, updated_at
                        ) VALUES (
                            :managerId, :controlDate, 0, :schemaVersion, :payload,
                            CURRENT_TIMESTAMP(6), CURRENT_TIMESTAMP(6), CURRENT_TIMESTAMP(6)
                        )
                        """, parameters);
            } else {
                written += jdbc.update("""
                        UPDATE manager_control_read_models
                        SET schema_version = :schemaVersion,
                            payload = :payload,
                            generated_at = CURRENT_TIMESTAMP(6),
                            updated_at = CURRENT_TIMESTAMP(6)
                        WHERE manager_id = :managerId
                          AND control_date = :controlDate
                          AND source_revision = :sourceRevision
                        """, parameters);
            }
        }
        return new SaveResult(attempted, written);
    }

    /**
     * Atomically marks the source as changed in the caller's business
     * transaction. This is intentionally independent of the read feature flag
     * so a disabled/re-enabled read model cannot expose an old snapshot.
     */
    @Transactional(propagation = Propagation.REQUIRED)
    public void markDirty(LocalDate date, Long managerId) {
        if (date == null || managerId == null || managerId <= 0) {
            return;
        }
        jdbc.update("""
                INSERT INTO manager_control_read_models (
                    manager_id, control_date, source_revision, schema_version, payload,
                    generated_at, created_at, updated_at
                ) VALUES (
                    :managerId, :controlDate, 1, 0, JSON_OBJECT(),
                    CURRENT_TIMESTAMP(6), CURRENT_TIMESTAMP(6), CURRENT_TIMESTAMP(6)
                )
                ON DUPLICATE KEY UPDATE
                    source_revision = source_revision + 1,
                    schema_version = 0,
                    payload = JSON_OBJECT(),
                    generated_at = CURRENT_TIMESTAMP(6),
                    updated_at = CURRENT_TIMESTAMP(6)
                """, new MapSqlParameterSource()
                .addValue("managerId", managerId)
                .addValue("controlDate", date));
    }

    @Transactional(readOnly = true)
    public Map<Long, ReadModelSnapshot> findFresh(
            LocalDate date,
            Collection<Long> authorizedManagerIds,
            Duration maxAge
    ) {
        List<Long> managerIds = authorizedManagerIds == null
                ? List.of()
                : authorizedManagerIds.stream()
                .filter(Objects::nonNull)
                .filter(id -> id > 0)
                .distinct()
                .sorted()
                .toList();
        if (date == null || managerIds.isEmpty()) {
            return Map.of();
        }
        long maxAgeSeconds = boundedMaxAge(maxAge).toSeconds();
        Map<Long, ReadModelSnapshot> result = new LinkedHashMap<>();
        jdbc.query("""
                SELECT manager_id, payload, generated_at
                FROM manager_control_read_models
                WHERE control_date = :controlDate
                  AND manager_id IN (:managerIds)
                  AND schema_version = :schemaVersion
                  AND generated_at >= TIMESTAMPADD(SECOND, -:maxAgeSeconds, CURRENT_TIMESTAMP(6))
                ORDER BY manager_id
                """, new MapSqlParameterSource()
                .addValue("controlDate", date)
                .addValue("managerIds", managerIds)
                .addValue("schemaVersion", SCHEMA_VERSION)
                .addValue("maxAgeSeconds", maxAgeSeconds), rs -> {
            long managerId = rs.getLong("manager_id");
            ManagerControlManagerResponse response = deserialize(rs.getString("payload"), managerId);
            if (response != null && Objects.equals(response.managerId(), managerId)) {
                result.put(managerId, new ReadModelSnapshot(
                        response,
                        rs.getTimestamp("generated_at").toLocalDateTime()
                ));
            }
        });
        return Map.copyOf(result);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public int purgeOlderThan(LocalDate cutoff) {
        if (cutoff == null) {
            return 0;
        }
        return jdbc.update("""
                UPDATE manager_control_read_models
                SET source_revision = source_revision + 1,
                    schema_version = 0,
                    payload = JSON_OBJECT(),
                    generated_at = CURRENT_TIMESTAMP(6),
                    updated_at = CURRENT_TIMESTAMP(6)
                WHERE control_date < :cutoff
                  AND (schema_version <> 0 OR JSON_LENGTH(payload) <> 0)
                """, new MapSqlParameterSource("cutoff", cutoff));
    }

    private String serialize(ManagerControlManagerResponse response) {
        try {
            return objectMapper.writeValueAsString(response);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Manager control read model serialization failed", exception);
        }
    }

    private ManagerControlManagerResponse deserialize(String payload, long managerId) {
        if (payload == null || payload.isBlank() || payload.length() > 2_000_000) {
            return null;
        }
        try {
            return objectMapper.readValue(payload, ManagerControlManagerResponse.class);
        } catch (JsonProcessingException exception) {
            log.warn(
                    "MANAGER_CONTROL_READ_MODEL_INVALID managerId={} failureType={}",
                    managerId,
                    exception.getClass().getSimpleName()
            );
            return null;
        }
    }

    private Duration boundedMaxAge(Duration value) {
        if (value == null || value.isNegative() || value.isZero()) {
            return Duration.ofMinutes(15);
        }
        if (value.compareTo(Duration.ofSeconds(30)) < 0) {
            return Duration.ofSeconds(30);
        }
        return value.compareTo(Duration.ofHours(1)) > 0 ? Duration.ofHours(1) : value;
    }

    private List<Long> normalizedIds(Collection<Long> managerIds) {
        if (managerIds == null || managerIds.isEmpty()) {
            return List.of();
        }
        return managerIds.stream()
                .filter(Objects::nonNull)
                .filter(id -> id > 0)
                .distinct()
                .sorted()
                .collect(Collectors.toList());
    }

    public record SaveResult(int attempted, int written) {
        public int rejectedAsStale() {
            return Math.max(0, attempted - written);
        }
    }

    public record ReadModelSnapshot(
            ManagerControlManagerResponse response,
            LocalDateTime generatedAt
    ) {
    }
}
