package com.hunt.otziv.manager_control.controller;

import com.hunt.otziv.config.metrics.PerformanceMetrics;
import com.hunt.otziv.client_chat_control.dto.ClientChatReconciliationResult;
import com.hunt.otziv.manager_control.dto.ManagerControlCloseRequest;
import com.hunt.otziv.manager_control.dto.ManagerControlCloseResponse;
import com.hunt.otziv.manager_control.dto.ManagerControlClientReplyRequest;
import com.hunt.otziv.manager_control.dto.ManagerControlClientReplySuggestionResponse;
import com.hunt.otziv.manager_control.dto.ManagerControlConcreteItemResponse;
import com.hunt.otziv.manager_control.dto.ManagerControlItemActionRequest;
import com.hunt.otziv.manager_control.dto.ManagerControlManagerDetailResponse;
import com.hunt.otziv.manager_control.dto.ManagerControlRefreshRequest;
import com.hunt.otziv.manager_control.dto.ManagerControlRefreshResponse;
import com.hunt.otziv.manager_control.dto.ManagerControlStageRequest;
import com.hunt.otziv.manager_control.dto.ManagerControlSummaryResponse;
import com.hunt.otziv.manager_control.service.ManagerControlRefreshService;
import com.hunt.otziv.manager_control.service.ManagerControlService;
import com.hunt.otziv.manager_control.service.ManagerQueueStateService;
import com.hunt.otziv.manager_control.dto.ManagerQueueStateResponse;
import com.hunt.otziv.manager_daily_summary.dto.SiteActivityRequest;
import com.hunt.otziv.manager_daily_summary.service.ManagerSiteActivityService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.security.Principal;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/admin/manager-control")
public class ApiManagerControlController {

    private final ManagerControlService managerControlService;
    private final ManagerControlRefreshService managerControlRefreshService;
    private final PerformanceMetrics performanceMetrics;
    private final ManagerQueueStateService queueStateService;
    private final ManagerSiteActivityService managerSiteActivityService;

    @GetMapping("/queue-state/me")
    @PreAuthorize("hasRole('MANAGER')")
    public ManagerQueueStateResponse myQueueState(Principal principal) {
        return queueStateService.current(principal);
    }

    @GetMapping("/today")
    @PreAuthorize("hasAnyRole('ADMIN', 'OWNER', 'MANAGER')")
    public ManagerControlSummaryResponse today(
            Principal principal,
            Authentication authentication
    ) {
        return performanceMetrics.recordEndpoint(
                "admin.manager-control.today",
                () -> managerControlService.today(principal, authentication)
        );
    }

    @PostMapping("/today/sync")
    @PreAuthorize("hasAnyRole('ADMIN', 'OWNER', 'MANAGER')")
    public ManagerControlSummaryResponse syncToday(
            Principal principal,
            Authentication authentication
    ) {
        return performanceMetrics.recordEndpoint(
                "admin.manager-control.today-sync",
                () -> managerControlService.syncToday(principal, authentication)
        );
    }

    @PostMapping("/refreshes")
    @PreAuthorize("hasAnyRole('ADMIN', 'OWNER', 'MANAGER')")
    public ResponseEntity<ManagerControlRefreshResponse> requestRefresh(
            @RequestBody(required = false) ManagerControlRefreshRequest request,
            Principal principal,
            Authentication authentication
    ) {
        ManagerControlRefreshResponse response = performanceMetrics.recordEndpoint(
                "admin.manager-control.refresh-request",
                () -> managerControlRefreshService.submit(request, principal, authentication)
        );
        return ResponseEntity.accepted().body(response);
    }

    @GetMapping("/refreshes/{jobId}")
    @PreAuthorize("hasAnyRole('ADMIN', 'OWNER', 'MANAGER')")
    public ManagerControlRefreshResponse refreshStatus(
            @PathVariable String jobId,
            Principal principal,
            Authentication authentication
    ) {
        return performanceMetrics.recordEndpoint(
                "admin.manager-control.refresh-status",
                () -> managerControlRefreshService.status(jobId, principal, authentication)
        );
    }

    @PostMapping("/items/{itemId}/action")
    @PreAuthorize("hasAnyRole('ADMIN', 'OWNER', 'MANAGER')")
    public void actionItem(
            @PathVariable Long itemId,
            @RequestBody(required = false) ManagerControlItemActionRequest request,
            Principal principal,
            Authentication authentication
    ) {
        performanceMetrics.recordEndpoint(
                "admin.manager-control.item-action",
                () -> {
                    managerControlService.actionItem(itemId, request, principal, authentication);
                    return null;
                }
        );
    }

    @PostMapping("/concrete-items/{concreteItemId}/action")
    @PreAuthorize("hasAnyRole('ADMIN', 'OWNER', 'MANAGER')")
    public ManagerControlConcreteItemResponse actionConcreteItem(
            @PathVariable Long concreteItemId,
            @RequestBody(required = false) ManagerControlItemActionRequest request,
            Principal principal,
            Authentication authentication
    ) {
        return performanceMetrics.recordEndpoint(
                "admin.manager-control.concrete-item-action",
                () -> {
                    ManagerControlConcreteItemResponse response =
                            managerControlService.actionConcreteItem(concreteItemId, request, principal, authentication);
                    if (Boolean.TRUE.equals(request == null ? null : request.manualWorkerNotification())
                            && response.workerNotificationSentAt() != null) {
                        recordManagerMessageActivity(principal, "WORKER_MESSAGE_SENT");
                    }
                    return response;
                }
        );
    }

    @PostMapping("/concrete-items/{concreteItemId}/send-client-message")
    @PreAuthorize("hasAnyRole('ADMIN', 'OWNER', 'MANAGER')")
    public ManagerControlConcreteItemResponse sendClientMessage(
            @PathVariable Long concreteItemId,
            Principal principal,
            Authentication authentication
    ) {
        return performanceMetrics.recordEndpoint(
                "admin.manager-control.concrete-item-send-client-message",
                () -> {
                    ManagerControlConcreteItemResponse response =
                            managerControlService.sendClientMessage(concreteItemId, principal, authentication);
                    recordManagerMessageActivity(principal, "CLIENT_MESSAGE_SENT");
                    return response;
                }
        );
    }

    @PostMapping("/concrete-items/{concreteItemId}/reply")
    @PreAuthorize("hasAnyRole('ADMIN', 'OWNER', 'MANAGER')")
    public ManagerControlConcreteItemResponse replyToClientMessage(
            @PathVariable Long concreteItemId,
            @RequestBody(required = false) ManagerControlClientReplyRequest request,
            Principal principal,
            Authentication authentication
    ) {
        return performanceMetrics.recordEndpoint(
                "admin.manager-control.concrete-item-reply",
                () -> {
                    ManagerControlConcreteItemResponse response =
                            managerControlService.replyToClientMessage(concreteItemId, request, principal, authentication);
                    recordManagerMessageActivity(principal, "CLIENT_MESSAGE_SENT");
                    return response;
                }
        );
    }

    private void recordManagerMessageActivity(Principal principal, String activityType) {
        managerSiteActivityService.record(
                principal,
                new SiteActivityRequest(activityType, "/admin/manager-control", null)
        );
    }

    @GetMapping("/concrete-items/{concreteItemId}/reply-suggestion")
    @PreAuthorize("hasAnyRole('ADMIN', 'OWNER', 'MANAGER')")
    public ManagerControlClientReplySuggestionResponse suggestClientReply(
            @PathVariable Long concreteItemId,
            Principal principal,
            Authentication authentication
    ) {
        return performanceMetrics.recordEndpoint(
                "admin.manager-control.concrete-item-reply-suggestion",
                () -> managerControlService.suggestClientReply(concreteItemId, principal, authentication)
        );
    }

    @PostMapping("/concrete-items/{concreteItemId}/mark-staff-message")
    @PreAuthorize("hasAnyRole('ADMIN', 'OWNER', 'MANAGER')")
    public ManagerControlConcreteItemResponse markClientMessageMisclassified(
            @PathVariable Long concreteItemId,
            @RequestBody(required = false) ManagerControlItemActionRequest request,
            Principal principal,
            Authentication authentication
    ) {
        return performanceMetrics.recordEndpoint(
                "admin.manager-control.concrete-item-mark-staff-message",
                () -> managerControlService.markClientMessageMisclassified(
                        concreteItemId,
                        request,
                        principal,
                        authentication
                )
        );
    }

    @PostMapping("/concrete-items/{concreteItemId}/repair")
    @PreAuthorize("hasAnyRole('ADMIN', 'OWNER', 'MANAGER')")
    public ManagerControlConcreteItemResponse repairConcreteItem(
            @PathVariable Long concreteItemId,
            Principal principal,
            Authentication authentication
    ) {
        return performanceMetrics.recordEndpoint(
                "admin.manager-control.concrete-item-repair",
                () -> managerControlService.repairConcreteItem(concreteItemId, principal, authentication)
        );
    }

    @GetMapping("/managers/{managerId}/today")
    @PreAuthorize("hasAnyRole('ADMIN', 'OWNER', 'MANAGER')")
    public ManagerControlManagerDetailResponse managerDetails(
            @PathVariable Long managerId,
            Principal principal,
            Authentication authentication
    ) {
        return performanceMetrics.recordEndpoint(
                "admin.manager-control.manager-details",
                () -> managerControlService.managerDetails(managerId, principal, authentication)
        );
    }

    @PostMapping("/managers/{managerId}/today/reconcile-client-messages")
    @PreAuthorize("hasAnyRole('ADMIN', 'OWNER', 'MANAGER')")
    public ClientChatReconciliationResult reconcileClientMessages(
            @PathVariable Long managerId,
            Principal principal,
            Authentication authentication
    ) {
        return performanceMetrics.recordEndpoint(
                "admin.manager-control.client-message-reconcile",
                () -> managerControlService.reconcileClientMessages(managerId, principal, authentication)
        );
    }

    @PostMapping("/managers/{managerId}/today/sync")
    @PreAuthorize("hasAnyRole('ADMIN', 'OWNER', 'MANAGER')")
    public ManagerControlManagerDetailResponse syncManagerDetails(
            @PathVariable Long managerId,
            Principal principal,
            Authentication authentication
    ) {
        return performanceMetrics.recordEndpoint(
                "admin.manager-control.manager-details-sync",
                () -> managerControlService.syncManagerDetails(managerId, principal, authentication)
        );
    }

    @PostMapping("/controls/{controlId}/accept")
    @PreAuthorize("hasAnyRole('ADMIN', 'OWNER', 'MANAGER')")
    public ManagerControlManagerDetailResponse acceptControl(
            @PathVariable Long controlId,
            Principal principal,
            Authentication authentication
    ) {
        return performanceMetrics.recordEndpoint(
                "admin.manager-control.accept",
                () -> managerControlService.acceptControl(controlId, principal, authentication)
        );
    }

    @PostMapping("/controls/{controlId}/stage")
    @PreAuthorize("hasAnyRole('ADMIN', 'OWNER', 'MANAGER')")
    public ManagerControlManagerDetailResponse markStage(
            @PathVariable Long controlId,
            @RequestBody(required = false) ManagerControlStageRequest request,
            Principal principal,
            Authentication authentication
    ) {
        return performanceMetrics.recordEndpoint(
                "admin.manager-control.stage",
                () -> managerControlService.markStage(controlId, request, principal, authentication)
        );
    }

    @PostMapping("/controls/{controlId}/close")
    @PreAuthorize("hasAnyRole('ADMIN', 'OWNER', 'MANAGER')")
    public ManagerControlCloseResponse closeDay(
            @PathVariable Long controlId,
            @RequestBody(required = false) ManagerControlCloseRequest request,
            Principal principal,
            Authentication authentication
    ) {
        return performanceMetrics.recordEndpoint(
                "admin.manager-control.close-day",
                () -> managerControlService.closeDay(controlId, request, principal, authentication)
        );
    }
}
