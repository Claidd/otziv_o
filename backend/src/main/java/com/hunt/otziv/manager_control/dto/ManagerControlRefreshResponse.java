package com.hunt.otziv.manager_control.dto;

import java.time.LocalDateTime;

public record ManagerControlRefreshResponse(
        String jobId,
        String status,
        Long managerId,
        LocalDateTime requestedAt,
        LocalDateTime startedAt,
        LocalDateTime completedAt,
        String failureCode
) {
}
