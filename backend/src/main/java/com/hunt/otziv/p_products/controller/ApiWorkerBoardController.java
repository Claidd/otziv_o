package com.hunt.otziv.p_products.controller;

import com.hunt.otziv.bad_reviews.model.BadReviewTask;
import com.hunt.otziv.bad_reviews.service.BadReviewTaskService;
import com.hunt.otziv.b_bots.dto.BotDTO;
import com.hunt.otziv.b_bots.model.Bot;
import com.hunt.otziv.b_bots.service.BotService;
import com.hunt.otziv.c_companies.model.Company;
import com.hunt.otziv.c_companies.model.Filial;
import com.hunt.otziv.c_companies.service.CompanyService;
import com.hunt.otziv.config.metrics.PerformanceMetrics;
import com.hunt.otziv.config.settings.service.AppSettingService;
import com.hunt.otziv.client_messages.service.ScheduledClientMessageService;
import com.hunt.otziv.exceptions.BotTemplateNameException;
import com.hunt.otziv.exceptions.NagulTooFastException;
import com.hunt.otziv.l_lead.service.PromoTextService;
import com.hunt.otziv.manager.dto.api.ManagerOverdueOrdersResponse;
import com.hunt.otziv.manager.dto.api.ManagerOverdueStatusResponse;
import com.hunt.otziv.metric_snapshots.service.UserMetricSnapshotService;
import com.hunt.otziv.p_products.board.service.OrderBoardQueryService;
import com.hunt.otziv.p_products.dto.OrderDTOList;
import com.hunt.otziv.p_products.model.Order;
import com.hunt.otziv.p_products.repository.OrderRepository;
import com.hunt.otziv.p_products.service.OrderDetailsService;
import com.hunt.otziv.p_products.service.OrderService;
import com.hunt.otziv.p_products.worker_access.service.WorkerCellularAccessService;
import com.hunt.otziv.p_products.worker_access.service.WorkerAssignmentMutationGuardService;
import com.hunt.otziv.p_products.worker_flow.service.WorkerPublicationGateService;
import com.hunt.otziv.p_products.worker_flow.service.WorkerPublicationSessionService;
import com.hunt.otziv.r_review.dto.ReviewDTOOne;
import com.hunt.otziv.r_review.model.Review;
import com.hunt.otziv.r_review.service.ReviewService;
import com.hunt.otziv.review_recovery.model.ReviewRecoveryTask;
import com.hunt.otziv.review_recovery.service.ReviewRecoveryTaskService;
import com.hunt.otziv.security.credentials.CredentialRevealRequest;
import com.hunt.otziv.security.credentials.CredentialRevealResponse;
import com.hunt.otziv.security.credentials.service.CredentialRevealService;
import com.hunt.otziv.u_users.model.Manager;
import com.hunt.otziv.u_users.model.User;
import com.hunt.otziv.u_users.model.Worker;
import com.hunt.otziv.u_users.service.ManagerService;
import com.hunt.otziv.u_users.service.UserService;
import com.hunt.otziv.u_users.service.WorkerService;
import com.hunt.otziv.worker_activity.service.WorkerActivityService;
import com.hunt.otziv.worker_activity.model.WorkerActivityAction;
import com.hunt.otziv.worker_activity.dto.WorkerCredentialPreparationResponse;
import com.hunt.otziv.worker_activity.model.WorkerCredentialPreparationScope;
import com.hunt.otziv.worker_activity.service.WorkerCredentialPreparationService;
import com.hunt.otziv.worker_activity.service.WorkerRiskAccessPolicy;
import com.hunt.otziv.worker_performance.dto.DailyWorkProgressResponse;
import com.hunt.otziv.worker_performance.service.StaffDailyProgressService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.security.Principal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

@RestController
@RequiredArgsConstructor
@Slf4j
@RequestMapping("/api/worker")
public class ApiWorkerBoardController {

    private static final String SECTION_NEW = "new";
    private static final String SECTION_CORRECT = "correct";
    private static final String SECTION_NAGUL = "nagul";
    private static final String SECTION_RECOVERY = "recovery";
    private static final String SECTION_PUBLISH = "publish";
    private static final String SECTION_BAD = "bad";
    private static final String SECTION_ALL = "all";
    private static final String SECTION_CURRENT = "current";
    private static final String ORDER_STATUS_NEW = "Новый";
    private static final String ORDER_STATUS_CORRECT = "Коррекция";
    private static final String ORDER_STATUS_UNPAID = "Не оплачено";
    private static final String ORDER_STATUS_PAID = "Оплачено";
    private static final Set<String> CLIENT_WAITING_ORDER_STATUSES = Set.of(ORDER_STATUS_NEW, ORDER_STATUS_CORRECT);
    private static final int OVERDUE_NOTIFICATION_DAYS = 4;
    private static final Set<String> OVERDUE_IGNORED_STATUSES = Set.of(
            "Оплачено",
            "Архив",
            "Публикация"
    );
    private static final Set<String> REVIEW_CREDENTIAL_COPY_FIELDS = Set.of("login", "password");
    private static final int REVIEW_PUBLISH_CREDENTIAL_WAIT_SECONDS = 150;
    private static final int REVIEW_NAGUL_CREDENTIAL_WAIT_SECONDS = 180;
    private static final String REVIEW_DTO_ERROR_COMPANY_TITLE = "ОШИБКА ПРИ ОБРАБОТКЕ";
    private static final String REVIEW_DTO_MISSING_ORDER_TITLE = "НЕТ ЗАКАЗА";
    private static final List<String> CURRENT_WORK_SECTIONS = List.of(
            SECTION_NEW,
            SECTION_CORRECT,
            SECTION_NAGUL,
            SECTION_RECOVERY,
            SECTION_PUBLISH,
            SECTION_BAD
    );
    private static final int MAX_PAGE_SIZE = 50;
    private static final String OWNER_CONTROL_ALL_MANAGERS = "ALL_MANAGERS";
    private static final LocalDate DATABASE_MAX_DATE = LocalDate.of(9999, 12, 31);

    private final OrderService orderService;
    private final OrderBoardQueryService orderBoardQueryService;
    private final OrderRepository orderRepository;
    private final OrderDetailsService orderDetailsService;
    private final ReviewService reviewService;
    private final PromoTextService promoTextService;
    private final BotService botService;
    private final CompanyService companyService;
    private final UserService userService;
    private final ManagerService managerService;
    private final WorkerService workerService;
    private final PerformanceMetrics performanceMetrics;
    private final BadReviewTaskService badReviewTaskService;
    private final ReviewRecoveryTaskService reviewRecoveryTaskService;
    private final UserMetricSnapshotService metricSnapshotService;
    private final AppSettingService appSettingService;
    private final WorkerPublicationGateService workerPublicationGateService;
    private final WorkerActivityService workerActivityService;
    private final WorkerCredentialPreparationService credentialPreparationService;
    private final StaffDailyProgressService staffDailyProgressService;
    private final WorkerCellularAccessService workerCellularAccessService;
    private final WorkerAssignmentMutationGuardService assignmentMutationGuardService;
    private final ScheduledClientMessageService scheduledClientMessageService;
    private final WorkerRiskAccessPolicy workerRiskAccessPolicy;
    private final CredentialRevealService credentialRevealService;

    @GetMapping("/board")
    @PreAuthorize("hasAnyRole('ADMIN', 'OWNER', 'MANAGER', 'WORKER')")
    public WorkerBoardResponse getBoard(
            @RequestParam(defaultValue = SECTION_NEW) String section,
            @RequestParam(defaultValue = "") String keyword,
            @RequestParam(defaultValue = "0") int pageNumber,
            @RequestParam(defaultValue = "10") int pageSize,
            @RequestParam(defaultValue = "desc") String sortDirection,
            @RequestParam(required = false) Long workerId,
            Principal principal,
            Authentication authentication
    ) {
        return performanceMetrics.recordEndpoint("worker.board", () -> {
            String normalizedSection = normalizeSection(section);
            String message = "";
            boolean warning = false;
            List<WorkerMetricResponse> metrics = null;
            WorkerSelection workerSelection = resolveWorkerSelection(principal, authentication, workerId);
            Worker selectedWorker = workerSelection.selectedWorker();
            WorkerRiskAccessPolicy.Status accessRestriction = workerRiskAccessPolicy.status(principal.getName());
            if (accessRestriction == null) {
                accessRestriction = WorkerRiskAccessPolicy.Status.allowed();
            }

            if (accessRestriction.restricted()) {
                int safePageNumber = Math.max(pageNumber, 0);
                int safePageSize = Math.max(1, Math.min(pageSize, MAX_PAGE_SIZE));
                return new WorkerBoardResponse(
                        normalizedSection,
                        title(normalizedSection),
                        toPageResponse(emptyPage(safePageNumber, safePageSize)),
                        emptyReviewResponsePage(safePageNumber, safePageSize),
                        List.of(),
                        List.of(),
                        List.of(),
                        buildPermissions(authentication),
                        workerSelection.options(),
                        workerId(selectedWorker),
                        workerSelection.available(),
                        accessRestriction.message(),
                        true,
                        null,
                        null,
                        null,
                        accessRestriction
                );
            }

            if (isCurrentSectionRequest(section)) {
                metrics = buildMetrics(principal, authentication, selectedWorker);
                normalizedSection = currentWorkSection(metrics);
            } else {
                WorkerFlowRedirect redirect = workerFlowRedirect(principal, authentication, normalizedSection);
                if (redirect != null) {
                    normalizedSection = redirect.section();
                    message = redirect.message();
                    warning = true;
                }
            }

            workerCellularAccessService.enforceSection(normalizedSection);

            int safePageNumber = Math.max(pageNumber, 0);
            int safePageSize = Math.max(1, Math.min(pageSize, MAX_PAGE_SIZE));
            String normalizedSortDirection = normalizeSortDirection(sortDirection);
            String trimmedKeyword = keyword == null ? "" : keyword.trim();

            Page<OrderDTOList> orders = isOrderSection(normalizedSection)
                    ? loadOrders(principal, authentication, selectedWorker, normalizedSection, trimmedKeyword, safePageNumber, safePageSize, normalizedSortDirection)
                    : emptyPage(safePageNumber, safePageSize);
            if (hasOnlyWorkerRole(authentication)) {
                orders.forEach(this::removeFinancialData);
            }

            PageResponse<WorkerReviewResponse> reviews = isReviewSection(normalizedSection)
                    ? loadReviewResponses(principal, authentication, selectedWorker, normalizedSection, trimmedKeyword, safePageNumber, safePageSize, normalizedSortDirection)
                    : emptyReviewResponsePage(safePageNumber, safePageSize);

            return new WorkerBoardResponse(
                    normalizedSection,
                    title(normalizedSection),
                    toPageResponse(orders),
                    reviews,
                    List.of(),
                    metrics != null ? metrics : buildMetrics(principal, authentication, selectedWorker),
                    promoTextService.getAllPromoTexts(),
                    buildPermissions(authentication),
                    workerSelection.options(),
                    workerId(selectedWorker),
                    workerSelection.available(),
                    message,
                    warning,
                    activeCredentialPreparation(authentication, normalizedSection),
                    workerPublicationGateService.sessionState(principal, authentication),
                    workerDailyProgress(principal, authentication, selectedWorker),
                    accessRestriction
            );
        });
    }

    @GetMapping("/overdue-orders")
    @PreAuthorize("hasAnyRole('ADMIN', 'OWNER', 'MANAGER', 'WORKER')")
    public ManagerOverdueOrdersResponse getOverdueOrders(
            Principal principal,
            Authentication authentication
    ) {
        return performanceMetrics.recordEndpoint("worker.overdue-orders", () -> {
            LocalDate today = LocalDate.now();
            LocalDate cutoff = today.minusDays(OVERDUE_NOTIFICATION_DAYS + 1L);
            List<Object[]> orderRows = loadOverdueOrderSummary(principal, authentication, cutoff);
            List<ManagerOverdueStatusResponse> statuses = new ArrayList<>();
            addPositiveStatus(statuses, overdueOrderSection(orderRows, today, ORDER_STATUS_NEW, "Новые"));
            addPositiveStatus(statuses, overdueOrderSection(orderRows, today, ORDER_STATUS_CORRECT, "Коррекция"));
            addPositiveStatus(statuses, overdueReviewSection(principal, authentication, SECTION_NAGUL, "Выгул", cutoff, today));
            addPositiveStatus(statuses, overdueReviewSection(principal, authentication, SECTION_PUBLISH, "Публикация", cutoff, today));
            addPositiveStatus(statuses, overdueRecoverySection(principal, authentication, cutoff, today));
            addPositiveStatus(statuses, overdueBadSection(principal, authentication, cutoff, today));

            long total = statuses.stream()
                    .mapToLong(ManagerOverdueStatusResponse::count)
                    .sum();

            return new ManagerOverdueOrdersResponse(
                    OVERDUE_NOTIFICATION_DAYS,
                    total,
                    statuses
            );
        });
    }

    @PostMapping("/orders/{orderId}/status")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAnyRole('ADMIN', 'OWNER', 'WORKER')")
    @Transactional
    public void updateOrderStatus(
            @PathVariable Long orderId,
            @RequestBody StatusChangeRequest request,
            HttpServletRequest servletRequest,
            Principal principal,
            Authentication authentication
    ) throws Exception {
        String status = requireStatus(request);
        servletRequest.setAttribute("status", status);
        assignmentMutationGuardService.assertOrder(orderId);
        Order order = orderService.getOrder(orderId);
        enforceWorkerWaitingReviewTransition(order, status, principal, authentication);

        if ("Опубликовано".equals(status) || "Оплачено".equals(status)) {
            requireCompleteCounter(order, status);
        }

        if (!orderService.changeStatusForOrder(orderId, status)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Статус заказа не изменен");
        }

        clearClientWaitingIfNeeded(orderId, status);

        if ("Публикация".equals(status)) {
            updateReviewPublishDates(order);
        }
    }

    @PostMapping("/orders/{orderId}/client-waiting")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAnyRole('ADMIN', 'OWNER', 'MANAGER')")
    public void updateOrderClientWaiting(
            @PathVariable Long orderId,
            @RequestBody ClientWaitingRequest request
    ) {
        if (request == null || request.waitingForClient() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Состояние ожидания клиента не указано");
        }

        assignmentMutationGuardService.assertOrder(orderId);
        Order order = orderService.getOrder(orderId);
        boolean waitingForClient = request.waitingForClient();
        if (waitingForClient && !isClientWaitingStatus(orderStatusTitle(order))) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Ожидание клиента доступно только для статусов \"" + ORDER_STATUS_NEW + "\" и \"" + ORDER_STATUS_CORRECT + "\""
            );
        }

        if (order.isWaitingForClient() != waitingForClient) {
            LocalDateTime changedAt = LocalDateTime.now();
            order.setWaitingForClientChangedAt(waitingForClient ? changedAt : null);
            if (!waitingForClient) {
                // После ответа клиента задача снова становится доступной специалисту.
                // Отсчет скорости и просрочки должен начинаться с этого момента.
                order.setStatusChangedAt(changedAt);
            }
        }
        order.setWaitingForClient(waitingForClient);
        if (waitingForClient) {
            order.setClientTextExpected(true);
        }
        orderService.save(order);
        scheduledClientMessageService.synchronizeClientTextReminderForOrder(order);
    }

    @PutMapping("/orders/{orderId}/note")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAnyRole('ADMIN', 'OWNER', 'MANAGER', 'WORKER')")
    public void updateOrderNote(
            @PathVariable Long orderId,
            @RequestBody OrderNoteUpdateRequest request
    ) {
        if (request == null || request.orderComments() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Заметка заказа не указана");
        }

        assignmentMutationGuardService.assertOrder(orderId);
        Order order = orderService.getOrder(orderId);
        order.setZametka(request.orderComments());
        orderService.save(order);
        workerActivityService.recordCurrentAuthenticationSafely(
                WorkerActivityAction.ORDER_NOTE_UPDATE,
                "order",
                orderId,
                orderId,
                null,
                "order_note",
                null
        );
    }

    @PutMapping("/orders/{orderId}/company-note")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAnyRole('ADMIN', 'OWNER', 'MANAGER', 'WORKER')")
    @Transactional
    public void updateOrderCompanyNote(
            @PathVariable Long orderId,
            @RequestBody CompanyNoteUpdateRequest request
    ) {
        if (request == null || request.companyComments() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Заметка компании не указана");
        }

        assignmentMutationGuardService.assertOrder(orderId);
        Order order = orderService.getOrder(orderId);
        Company company = order.getCompany();
        if (company == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Компания заказа не найдена");
        }

        company.setCommentsCompany(request.companyComments());
        companyService.save(company);
        workerActivityService.recordCurrentAuthenticationSafely(
                WorkerActivityAction.COMPANY_NOTE_UPDATE,
                "company",
                company.getId(),
                orderId,
                null,
                "company_note",
                null
        );
    }

    @PostMapping("/reviews/{reviewId}/change-bot")
    @PreAuthorize("hasAnyRole('ADMIN', 'OWNER', 'MANAGER', 'WORKER')")
    public BotChangeResponse changeReviewBot(
            @PathVariable Long reviewId,
            @RequestBody(required = false) WorkerActivitySourceRequest source,
            Principal principal,
            Authentication authentication
    ) {
        Review review = reviewService.getReviewById(reviewId);
        enforceReviewSourceAccess(review, source == null ? null : source.sourceSection());
        enforcePublicationSessionIfNeeded(source, principal, authentication);
        Long oldBotId = botId(review);
        reviewService.changeBot(reviewId);
        Long newBotId = botId(reviewService.getReviewById(reviewId));
        workerActivityService.recordCurrentAuthenticationSafely(
                WorkerActivityAction.REVIEW_BOT_CHANGE,
                "review",
                reviewId,
                orderId(review),
                reviewId,
                "review",
                withSource(botChangeDetails(oldBotId, newBotId), source)
        );
        recordPublicationActivityIfNeeded(source, principal, authentication);
        return new BotChangeResponse(oldBotId, newBotId);
    }

    @PostMapping("/reviews/{reviewId}/bots/{botId}/deactivate")
    @PreAuthorize("hasAnyRole('ADMIN', 'OWNER', 'MANAGER', 'WORKER')")
    public BotDeactivateResponse deactivateReviewBot(
            @PathVariable Long reviewId,
            @PathVariable Long botId,
            @RequestBody(required = false) WorkerActivitySourceRequest source,
            Principal principal,
            Authentication authentication
    ) {
        Review review = reviewService.getReviewById(reviewId);
        enforceReviewSourceAccess(review, source == null ? null : source.sourceSection());
        enforcePublicationSessionIfNeeded(source, principal, authentication);
        reviewService.deActivateAndChangeBot(reviewId, botId);
        workerActivityService.recordCurrentAuthenticationSafely(
                WorkerActivityAction.REVIEW_BOT_DEACTIVATE,
                "review",
                reviewId,
                orderId(review),
                reviewId,
                "review",
                withSource("botId=" + valueOrDash(botId) + ";", source)
        );
        recordPublicationActivityIfNeeded(source, principal, authentication);
        Review updatedReview = reviewService.getReviewById(reviewId);
        Long newBotId = botId(updatedReview);
        return new BotDeactivateResponse(
                botId,
                newBotId,
                newBotId != null && newBotId > 0 && newBotId != 1L
        );
    }

    @PostMapping("/reviews/{reviewId}/copy-click")
    @PreAuthorize("hasAnyRole('ADMIN', 'OWNER', 'MANAGER', 'WORKER')")
    public WorkerCredentialPreparationResponse logReviewCredentialCopyClick(
            @PathVariable Long reviewId,
            @RequestBody ReviewCopyClickRequest request,
            Principal principal,
            Authentication authentication
    ) {
        String field = normalizeReviewCopyField(request);
        Review review = reviewService.getReviewById(reviewId);
        if (review == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Отзыв не найден");
        }
        enforceReviewSourceAccess(review, request.sourceSection());
        enforcePublicationSessionIfNeeded(request, principal, authentication);

        Order order = review.getOrderDetails() != null ? review.getOrderDetails().getOrder() : null;
        Company company = order != null ? order.getCompany() : null;
        Bot bot = review.getBot();

        log.info(
                "Специалист {} нажал кнопку \"{}\" для отзыва ID {}, заказа ID {}, компании \"{}\", бота ID {}",
                principalName(principal),
                copyFieldLabel(field),
                review.getId(),
                order != null ? order.getId() : null,
                company != null ? safe(company.getTitle()) : "",
                bot != null ? bot.getId() : null
        );
        workerActivityService.recordCurrentAuthenticationSafely(
                "login".equals(field) ? WorkerActivityAction.REVIEW_COPY_LOGIN : WorkerActivityAction.REVIEW_COPY_PASSWORD,
                "review",
                reviewId,
                order != null ? order.getId() : null,
                reviewId,
                "copy",
                withSource(credentialCopyDetails(field, bot), request)
        );
        boolean preparationRecorded = credentialPreparationService.recordCopy(
                authentication,
                review,
                field,
                request == null ? null : request.sourcePage(),
                request == null ? null : request.sourceEntry(),
                request == null ? null : request.sourceSection()
        );
        if (credentialPreparationRequired(request) && !preparationRecorded) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Сервер не подтвердил подготовку аккаунта. Обновите приложение и повторите копирование."
            );
        }
        recordPublicationActivityIfNeeded(request, principal, authentication);
        return preparationRecorded
                ? activeCredentialPreparation(authentication, request == null ? null : request.sourceSection())
                : null;
    }

    @PostMapping("/reviews/{reviewId}/credential-reveal")
    @PreAuthorize("hasAnyRole('ADMIN', 'OWNER', 'MANAGER', 'WORKER')")
    @Transactional
    public ResponseEntity<CredentialRevealResponse> revealReviewCredential(
            @PathVariable Long reviewId,
            @RequestBody CredentialRevealRequest request,
            Principal principal,
            Authentication authentication
    ) {
        ReviewCopyClickRequest source = copyRequest(request);
        String field = normalizeReviewCopyField(source);
        Review review = reviewService.getReviewById(reviewId);
        if (review == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Отзыв не найден");
        }
        enforceReviewSourceAccess(review, source.sourceSection());
        enforcePublicationSessionIfNeeded(source, principal, authentication);

        CredentialRevealResponse response = credentialRevealService.revealReview(review, request);
        boolean preparationRecorded = credentialPreparationService.recordCopy(
                authentication,
                review,
                field,
                source.sourcePage(),
                source.sourceEntry(),
                source.sourceSection()
        );
        if (credentialPreparationRequired(source) && !preparationRecorded) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Сервер не подтвердил подготовку аккаунта. Обновите приложение и повторите копирование."
            );
        }

        Order order = review.getOrderDetails() == null ? null : review.getOrderDetails().getOrder();
        workerActivityService.recordSafely(
                authentication,
                "login".equals(field) ? WorkerActivityAction.REVIEW_COPY_LOGIN : WorkerActivityAction.REVIEW_COPY_PASSWORD,
                "review",
                reviewId,
                order == null ? null : order.getId(),
                reviewId,
                "credential_reveal",
                withSource(credentialCopyDetails(field, review.getBot()), source)
        );
        recordPublicationActivityIfNeeded(source, principal, authentication);
        WorkerCredentialPreparationResponse preparation = preparationRecorded
                ? activeCredentialPreparation(authentication, source.sourceSection())
                : null;
        return noStore(response.withCredentialPreparation(preparation));
    }

    @PostMapping("/recovery-tasks/{taskId}/credential-reveal")
    @PreAuthorize("hasAnyRole('ADMIN', 'OWNER', 'MANAGER', 'WORKER')")
    @Transactional
    public ResponseEntity<CredentialRevealResponse> revealRecoveryTaskCredential(
            @PathVariable Long taskId,
            @RequestBody CredentialRevealRequest request,
            Authentication authentication
    ) {
        workerCellularAccessService.enforceProtectedAccess(SECTION_RECOVERY);
        assignmentMutationGuardService.assertRecoveryTask(taskId);
        String field = normalizeReviewCopyField(copyRequest(request));
        ReviewRecoveryTask task = reviewRecoveryTaskService.getTask(taskId);
        CredentialRevealResponse response = credentialRevealService.revealRecoveryTask(task, request);
        workerActivityService.recordSafely(
                authentication,
                "login".equals(field) ? WorkerActivityAction.REVIEW_COPY_LOGIN : WorkerActivityAction.REVIEW_COPY_PASSWORD,
                "recovery_task",
                task.getId(),
                orderId(task),
                reviewId(task),
                SECTION_RECOVERY,
                withSource(credentialCopyDetails(field, task.getBot()), copyRequest(request))
        );
        return noStore(response);
    }

    @PostMapping("/bad-review-tasks/{taskId}/credential-reveal")
    @PreAuthorize("hasAnyRole('ADMIN', 'OWNER', 'MANAGER', 'WORKER')")
    @Transactional
    public ResponseEntity<CredentialRevealResponse> revealBadReviewTaskCredential(
            @PathVariable Long taskId,
            @RequestBody CredentialRevealRequest request,
            Authentication authentication
    ) {
        workerCellularAccessService.enforceProtectedAccess(SECTION_BAD);
        assignmentMutationGuardService.assertBadTask(taskId);
        String field = normalizeReviewCopyField(copyRequest(request));
        BadReviewTask task = badReviewTaskService.getTask(taskId);
        CredentialRevealResponse response = credentialRevealService.revealBadReviewTask(task, request);
        workerActivityService.recordSafely(
                authentication,
                "login".equals(field) ? WorkerActivityAction.REVIEW_COPY_LOGIN : WorkerActivityAction.REVIEW_COPY_PASSWORD,
                "bad_review_task",
                task.getId(),
                orderId(task),
                reviewId(task),
                SECTION_BAD,
                withSource(credentialCopyDetails(field, task.getBot()), copyRequest(request))
        );
        return noStore(response);
    }

    @PostMapping("/recovery-tasks/{taskId}/copy-click")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAnyRole('ADMIN', 'OWNER', 'MANAGER', 'WORKER')")
    public void logRecoveryTaskCredentialCopyClick(
            @PathVariable Long taskId,
            @RequestBody ReviewCopyClickRequest request,
            Principal principal,
            Authentication authentication
    ) {
        workerCellularAccessService.enforceProtectedAccess(SECTION_RECOVERY);
        assignmentMutationGuardService.assertRecoveryTask(taskId);
        String field = normalizeReviewCopyField(request);
        ReviewRecoveryTask task = reviewRecoveryTaskService.getTask(taskId);

        log.info(
                "Специалист {} нажал кнопку \"{}\" для задачи восстановления ID {}, исходного отзыва ID {}, заказа ID {}, бота ID {}",
                principalName(principal),
                copyFieldLabel(field),
                task.getId(),
                reviewId(task),
                orderId(task),
                botId(task)
        );
        workerActivityService.recordSafely(
                authentication,
                "login".equals(field) ? WorkerActivityAction.REVIEW_COPY_LOGIN : WorkerActivityAction.REVIEW_COPY_PASSWORD,
                "recovery_task",
                task.getId(),
                orderId(task),
                reviewId(task),
                SECTION_RECOVERY,
                withSource(credentialCopyDetails(field, task.getBot()), request)
        );
    }

    @PostMapping("/bad-review-tasks/{taskId}/copy-click")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAnyRole('ADMIN', 'OWNER', 'MANAGER', 'WORKER')")
    public void logBadReviewTaskCredentialCopyClick(
            @PathVariable Long taskId,
            @RequestBody ReviewCopyClickRequest request,
            Principal principal,
            Authentication authentication
    ) {
        workerCellularAccessService.enforceProtectedAccess(SECTION_BAD);
        assignmentMutationGuardService.assertBadTask(taskId);
        String field = normalizeReviewCopyField(request);
        BadReviewTask task = badReviewTaskService.getTask(taskId);

        log.info(
                "Специалист {} нажал кнопку \"{}\" для плохой задачи ID {}, исходного отзыва ID {}, заказа ID {}, бота ID {}",
                principalName(principal),
                copyFieldLabel(field),
                task.getId(),
                reviewId(task),
                orderId(task),
                botId(task)
        );
        workerActivityService.recordSafely(
                authentication,
                "login".equals(field) ? WorkerActivityAction.REVIEW_COPY_LOGIN : WorkerActivityAction.REVIEW_COPY_PASSWORD,
                "bad_review_task",
                task.getId(),
                orderId(task),
                reviewId(task),
                SECTION_BAD,
                withSource(credentialCopyDetails(field, task.getBot()), request)
        );
    }

    @PostMapping("/reviews/{reviewId}/publish")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAnyRole('ADMIN', 'OWNER', 'MANAGER', 'WORKER')")
    public void publishReview(
            @PathVariable Long reviewId,
            Principal principal,
            Authentication authentication
    ) {
        workerCellularAccessService.enforceProtectedAccess(SECTION_PUBLISH);
        workerPublicationGateService.blockForPublication(principal, authentication)
                .ifPresent(block -> {
                    throw new ResponseStatusException(HttpStatus.CONFLICT, block.message());
                });

        try {
            Review review = reviewService.getReviewById(reviewId);
            assignmentMutationGuardService.assertReview(reviewId);
            credentialPreparationService.blockUntilReady(
                    authentication,
                    WorkerCredentialPreparationScope.PUBLISH,
                    reviewId,
                    botId(review),
                    REVIEW_PUBLISH_CREDENTIAL_WAIT_SECONDS
            ).ifPresent(block -> {
                throw new ResponseStatusException(HttpStatus.CONFLICT, block.message());
            });
            if (!orderService.changeStatusAndOrderCounter(reviewId)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Отзыв не отмечен опубликованным");
            }
            workerActivityService.recordSafely(
                    authentication,
                    WorkerActivityAction.REVIEW_PUBLISH,
                    "review",
                    reviewId,
                    orderId(review),
                    reviewId,
                    SECTION_PUBLISH,
                    botDetails(review == null ? null : review.getBot())
            );
            credentialPreparationService.clear(authentication, WorkerCredentialPreparationScope.PUBLISH);
            workerPublicationGateService.recordPublicationActivity(principal, authentication);
        } catch (ResponseStatusException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Отзыв не отмечен опубликованным", exception);
        }
    }

    @PostMapping("/bad-review-tasks/{taskId}/complete")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAnyRole('ADMIN', 'OWNER', 'MANAGER', 'WORKER')")
    public void completeBadReviewTask(
            @PathVariable Long taskId,
            Authentication authentication
    ) {
        workerCellularAccessService.enforceProtectedAccess(SECTION_BAD);
        assignmentMutationGuardService.assertBadTask(taskId);
        try {
            BadReviewTask task = badReviewTaskService.completeTask(taskId);
            workerActivityService.recordSafely(
                    authentication,
                    WorkerActivityAction.BAD_TASK_COMPLETE,
                    "bad_review_task",
                    task.getId(),
                    orderId(task),
                    reviewId(task),
                    SECTION_BAD,
                    "botId=" + valueOrDash(botId(task)) + ";"
            );
        } catch (ResponseStatusException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            log.warn("Плохая задача не выполнена: taskId={}, user={}",
                    taskId, authentication == null ? null : authentication.getName(), exception);
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Плохая задача не выполнена", exception);
        }
    }

    @PutMapping("/bad-review-tasks/{taskId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAnyRole('ADMIN', 'OWNER', 'MANAGER', 'WORKER')")
    public void updateBadReviewTask(
            @PathVariable Long taskId,
            @RequestBody BadTaskUpdateRequest request,
            Authentication authentication
    ) {
        workerCellularAccessService.enforceProtectedAccess(SECTION_BAD);
        assignmentMutationGuardService.assertBadTask(taskId);
        if (request == null || request.taskText() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Текст плохой задачи не указан");
        }

        try {
            LocalDate scheduledDate = allowedBadTaskScheduledDate(taskId, request.scheduledDate(), authentication);
            badReviewTaskService.updateTask(taskId, request.taskText(), scheduledDate);
            if (workerActivityService.isPlainWorker(authentication)) {
                BadReviewTask task = badReviewTaskService.getTask(taskId);
                workerActivityService.recordSafely(
                        authentication,
                        WorkerActivityAction.BAD_TASK_UPDATE,
                        "bad_review_task",
                        taskId,
                        orderId(task),
                        reviewId(task),
                        SECTION_BAD,
                        "scheduledDateChanged=" + !Objects.equals(scheduledDate, request.scheduledDate())
                );
            }
        } catch (ResponseStatusException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Плохая задача не сохранена", exception);
        }
    }

    @PutMapping("/bad-review-tasks/{taskId}/worker")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAnyRole('ADMIN', 'OWNER', 'MANAGER')")
    public void reassignBadReviewTask(
            @PathVariable Long taskId,
            @RequestBody WorkerAssignmentRequest request,
            Principal principal,
            Authentication authentication
    ) {
        try {
            assignmentMutationGuardService.assertBadTask(taskId);
            BadReviewTask task = badReviewTaskService.getTask(taskId);
            enforceTaskAssignmentAccess(task == null ? null : task.getOrder(), null, principal, authentication);
            Worker worker = assignmentWorker(request, principal, authentication);
            badReviewTaskService.reassignTask(taskId, worker);
        } catch (ResponseStatusException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Специалист плохой задачи не изменен", exception);
        }
    }

    @PutMapping("/recovery-tasks/{taskId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAnyRole('ADMIN', 'OWNER', 'MANAGER', 'WORKER')")
    public void updateRecoveryTask(
            @PathVariable Long taskId,
            @RequestBody RecoveryTaskUpdateRequest request,
            Authentication authentication
    ) {
        workerCellularAccessService.enforceProtectedAccess(SECTION_RECOVERY);
        assignmentMutationGuardService.assertRecoveryTask(taskId);
        if (request == null || request.recoveryText() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Текст восстановления не указан");
        }

        try {
            LocalDate scheduledDate = allowedRecoveryTaskScheduledDate(taskId, request.scheduledDate(), authentication);
            reviewRecoveryTaskService.updateTask(taskId, request.recoveryText(), request.recoveryAnswer(), scheduledDate);
            if (workerActivityService.isPlainWorker(authentication)) {
                ReviewRecoveryTask task = reviewRecoveryTaskService.getTask(taskId);
                workerActivityService.recordSafely(
                        authentication,
                        WorkerActivityAction.RECOVERY_TASK_UPDATE,
                        "recovery_task",
                        taskId,
                        orderId(task),
                        reviewId(task),
                        SECTION_RECOVERY,
                        "scheduledDateChanged=" + !Objects.equals(scheduledDate, request.scheduledDate())
                );
            }
        } catch (ResponseStatusException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Задача восстановления не сохранена", exception);
        }
    }

    @PutMapping("/recovery-tasks/{taskId}/worker")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAnyRole('ADMIN', 'OWNER', 'MANAGER')")
    public void reassignRecoveryTask(
            @PathVariable Long taskId,
            @RequestBody WorkerAssignmentRequest request,
            Principal principal,
            Authentication authentication
    ) {
        try {
            assignmentMutationGuardService.assertRecoveryTask(taskId);
            ReviewRecoveryTask task = reviewRecoveryTaskService.getTask(taskId);
            enforceTaskAssignmentAccess(
                    task == null ? null : task.getOrder(),
                    task == null ? null : task.getManager(),
                    principal,
                    authentication
            );
            Worker worker = assignmentWorker(request, principal, authentication);
            reviewRecoveryTaskService.reassignTask(taskId, worker);
        } catch (ResponseStatusException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Специалист восстановления не изменен", exception);
        }
    }

    @PostMapping("/recovery-tasks/{taskId}/complete")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAnyRole('ADMIN', 'OWNER', 'MANAGER', 'WORKER')")
    public void completeRecoveryTask(
            @PathVariable Long taskId,
            Authentication authentication
    ) {
        workerCellularAccessService.enforceProtectedAccess(SECTION_RECOVERY);
        assignmentMutationGuardService.assertRecoveryTask(taskId);
        try {
            ReviewRecoveryTask task = reviewRecoveryTaskService.completeTask(taskId, currentUser(authentication));
            workerActivityService.recordSafely(
                    authentication,
                    WorkerActivityAction.RECOVERY_TASK_COMPLETE,
                    "recovery_task",
                    task.getId(),
                    orderId(task),
                    reviewId(task),
                    SECTION_RECOVERY,
                    "botId=" + valueOrDash(botId(task)) + ";"
            );
        } catch (ResponseStatusException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            log.warn("Задача восстановления не выполнена: taskId={}, user={}",
                    taskId, authentication == null ? null : authentication.getName(), exception);
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Задача восстановления не выполнена", exception);
        }
    }

    @PostMapping("/recovery-tasks/{taskId}/change-bot")
    @PreAuthorize("hasAnyRole('ADMIN', 'OWNER', 'MANAGER', 'WORKER')")
    public BotChangeResponse changeRecoveryTaskBot(@PathVariable Long taskId) {
        workerCellularAccessService.enforceProtectedAccess(SECTION_RECOVERY);
        assignmentMutationGuardService.assertRecoveryTask(taskId);
        try {
            ReviewRecoveryTask task = reviewRecoveryTaskService.changeTaskBot(taskId);
            workerActivityService.recordCurrentAuthenticationSafely(
                    WorkerActivityAction.RECOVERY_TASK_BOT_CHANGE,
                    "recovery_task",
                    taskId,
                    orderId(task),
                    reviewId(task),
                    SECTION_RECOVERY,
                    botChangeDetails(null, botId(task))
            );
            return new BotChangeResponse(null, botId(task));
        } catch (ResponseStatusException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Аккаунт восстановления не заменен", exception);
        }
    }

    @PostMapping("/recovery-tasks/{taskId}/bots/{botId}/deactivate")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAnyRole('ADMIN', 'OWNER', 'MANAGER', 'WORKER')")
    public void deactivateRecoveryTaskBot(
            @PathVariable Long taskId,
            @PathVariable Long botId
    ) {
        workerCellularAccessService.enforceProtectedAccess(SECTION_RECOVERY);
        assignmentMutationGuardService.assertRecoveryTask(taskId);
        try {
            ReviewRecoveryTask task = reviewRecoveryTaskService.getTask(taskId);
            reviewRecoveryTaskService.deactivateAndChangeTaskBot(taskId, botId);
            workerActivityService.recordCurrentAuthenticationSafely(
                    WorkerActivityAction.RECOVERY_TASK_BOT_DEACTIVATE,
                    "recovery_task",
                    taskId,
                    orderId(task),
                    reviewId(task),
                    SECTION_RECOVERY,
                    "botId=" + valueOrDash(botId) + ";"
            );
        } catch (ResponseStatusException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Аккаунт восстановления не заблокирован", exception);
        }
    }

    @PostMapping("/bad-review-tasks/{taskId}/change-bot")
    @PreAuthorize("hasAnyRole('ADMIN', 'OWNER', 'MANAGER', 'WORKER')")
    public BotChangeResponse changeBadReviewTaskBot(@PathVariable Long taskId) {
        workerCellularAccessService.enforceProtectedAccess(SECTION_BAD);
        assignmentMutationGuardService.assertBadTask(taskId);
        try {
            BadReviewTask task = badReviewTaskService.changeTaskBot(taskId);
            workerActivityService.recordCurrentAuthenticationSafely(
                    WorkerActivityAction.BAD_TASK_BOT_CHANGE,
                    "bad_review_task",
                    taskId,
                    orderId(task),
                    reviewId(task),
                    SECTION_BAD,
                    botChangeDetails(null, botId(task))
            );
            return new BotChangeResponse(null, botId(task));
        } catch (ResponseStatusException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Аккаунт плохой задачи не заменен", exception);
        }
    }

    @PostMapping("/bad-review-tasks/{taskId}/bots/{botId}/deactivate")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAnyRole('ADMIN', 'OWNER', 'MANAGER', 'WORKER')")
    public void deactivateBadReviewTaskBot(
            @PathVariable Long taskId,
            @PathVariable Long botId
    ) {
        workerCellularAccessService.enforceProtectedAccess(SECTION_BAD);
        assignmentMutationGuardService.assertBadTask(taskId);
        try {
            BadReviewTask task = badReviewTaskService.getTask(taskId);
            badReviewTaskService.deactivateAndChangeTaskBot(taskId, botId);
            workerActivityService.recordCurrentAuthenticationSafely(
                    WorkerActivityAction.BAD_TASK_BOT_DEACTIVATE,
                    "bad_review_task",
                    taskId,
                    orderId(task),
                    reviewId(task),
                    SECTION_BAD,
                    "botId=" + valueOrDash(botId) + ";"
            );
        } catch (ResponseStatusException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Аккаунт плохой задачи не заблокирован", exception);
        }
    }

    @PostMapping("/reviews/{reviewId}/nagul")
    @PreAuthorize("hasAnyRole('ADMIN', 'OWNER', 'MANAGER', 'WORKER')")
    public WorkerActionResponse nagulReview(
            @PathVariable Long reviewId,
            Principal principal,
            Authentication authentication
    ) {
        workerCellularAccessService.enforceProtectedAccess(SECTION_NAGUL);
        try {
            Review review = reviewService.getReviewById(reviewId);
            assignmentMutationGuardService.assertReview(reviewId);
            credentialPreparationService.blockUntilReady(
                    authentication,
                    WorkerCredentialPreparationScope.NAGUL,
                    reviewId,
                    botId(review),
                    REVIEW_NAGUL_CREDENTIAL_WAIT_SECONDS
            ).ifPresent(block -> {
                throw new ResponseStatusException(HttpStatus.CONFLICT, block.message());
            });
            reviewService.performNagulWithExceptions(reviewId, principal.getName());
            workerActivityService.recordCurrentAuthenticationSafely(
                    WorkerActivityAction.REVIEW_NAGUL,
                    "review",
                    reviewId,
                    orderId(review),
                    reviewId,
                    SECTION_NAGUL,
                    botDetails(review == null ? null : review.getBot())
            );
            credentialPreparationService.clear(authentication, WorkerCredentialPreparationScope.NAGUL);
            return new WorkerActionResponse(true, "Отзыв успешно выгулен");
        } catch (NagulTooFastException | BotTemplateNameException exception) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, exception.getMessage(), exception);
        } catch (ResponseStatusException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Произошла ошибка при выполнении выгула", exception);
        }
    }

    @PutMapping("/reviews/{reviewId}/text")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAnyRole('ADMIN', 'OWNER', 'MANAGER', 'WORKER')")
    public void updateReviewText(
            @PathVariable Long reviewId,
            @RequestBody ReviewTextUpdateRequest request
    ) {
        enforceReviewSourceAccess(reviewId, request == null ? null : request.sourceSection());
        if (request == null || request.text() == null || request.text().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Текст отзыва не указан");
        }

        Long orderId = requireReviewOrderId(request.orderId());
        if (!reviewService.updateReviewText(orderId, reviewId, request.text())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Отзыв не найден в этом заказе");
        }
        workerActivityService.recordCurrentAuthenticationSafely(
                WorkerActivityAction.REVIEW_TEXT_UPDATE,
                "review",
                reviewId,
                orderId,
                reviewId,
                "review_text",
                null
        );
    }

    @PutMapping("/reviews/{reviewId}/bot-name")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAnyRole('ADMIN', 'OWNER', 'MANAGER', 'WORKER')")
    @Transactional
    public void updateReviewBotName(
            @PathVariable Long reviewId,
            @RequestBody ReviewBotNameUpdateRequest request
    ) {
        workerCellularAccessService.enforceProtectedAccess(SECTION_NAGUL);
        String botName = request == null || request.botName() == null
                ? ""
                : request.botName().trim();
        if (botName.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Имя аккаунта не указано");
        }
        if (botName.length() > 255) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Имя аккаунта слишком длинное");
        }

        Review review = reviewService.getReviewById(reviewId);
        assignmentMutationGuardService.assertReview(reviewId);
        Bot bot = review == null ? null : review.getBot();
        if (bot == null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "У отзыва нет назначенного аккаунта");
        }

        bot.setFio(botName);
        botService.save(bot);
        workerActivityService.recordCurrentAuthenticationSafely(
                WorkerActivityAction.REVIEW_BOT_NAME_UPDATE,
                "review",
                reviewId,
                orderId(review),
                reviewId,
                SECTION_NAGUL,
                botDetails(bot)
        );
    }

    @PutMapping("/reviews/{reviewId}/answer")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAnyRole('ADMIN', 'OWNER', 'MANAGER', 'WORKER')")
    public void updateReviewAnswer(
            @PathVariable Long reviewId,
            @RequestBody ReviewAnswerUpdateRequest request
    ) {
        enforceReviewSourceAccess(reviewId, request == null ? null : request.sourceSection());
        if (request == null || request.answer() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Ответ на отзыв не указан");
        }

        Long orderId = requireReviewOrderId(request.orderId());
        if (!reviewService.updateReviewAnswer(orderId, reviewId, request.answer())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Отзыв не найден в этом заказе");
        }
        workerActivityService.recordCurrentAuthenticationSafely(
                WorkerActivityAction.REVIEW_ANSWER_UPDATE,
                "review",
                reviewId,
                orderId,
                reviewId,
                "review_answer",
                null
        );
    }

    @PutMapping("/reviews/{reviewId}/note")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAnyRole('ADMIN', 'OWNER', 'MANAGER', 'WORKER')")
    public void updateReviewNote(
            @PathVariable Long reviewId,
            @RequestBody ReviewNoteUpdateRequest request
    ) {
        enforceReviewSourceAccess(reviewId, request == null ? null : request.sourceSection());
        if (request == null || request.comment() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Заметка отзыва не указана");
        }

        Long orderId = requireReviewOrderId(request.orderId());
        if (!reviewService.updateReviewNote(orderId, reviewId, request.comment())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Отзыв не найден в этом заказе");
        }
        workerActivityService.recordCurrentAuthenticationSafely(
                WorkerActivityAction.REVIEW_NOTE_UPDATE,
                "review",
                reviewId,
                orderId,
                reviewId,
                "review_note",
                null
        );
    }

    @DeleteMapping("/bots/{botId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAnyRole('ADMIN', 'OWNER')")
    public void deleteBot(@PathVariable Long botId, Authentication authentication) {
        botService.deleteBot(botId, authentication);
    }

    private Page<OrderDTOList> loadOrders(
            Principal principal,
            Authentication authentication,
            Worker selectedWorker,
            String section,
            String keyword,
            int pageNumber,
            int pageSize,
            String sortDirection
    ) {
        String status = SECTION_CORRECT.equals(section) ? "Коррекция" : SECTION_NEW.equals(section) ? "Новый" : "Все";

        if (selectedWorker != null) {
            return "Все".equals(status)
                    ? orderBoardQueryService.getWorkerBoardOrderDTOAndKeywordByWorkerAll(selectedWorker, keyword, pageNumber, pageSize, sortDirection)
                    : orderBoardQueryService.getAllOrderDTOAndKeywordByWorker(selectedWorker, keyword, status, pageNumber, pageSize, sortDirection);
        }

        if (hasRole(authentication, "ADMIN")) {
            return "Все".equals(status)
                    ? orderService.getAllOrderDTOAndKeyword(keyword, pageNumber, pageSize, sortDirection)
                    : orderService.getAllOrderDTOAndKeywordAndStatus(keyword, status, pageNumber, pageSize, sortDirection);
        }

        if (hasRole(authentication, "OWNER")) {
            return "Все".equals(status)
                    ? orderService.getAllOrderDTOAndKeywordByOwnerAll(principal, keyword, pageNumber, pageSize, sortDirection)
                    : orderService.getAllOrderDTOAndKeywordByOwner(principal, keyword, status, pageNumber, pageSize, sortDirection);
        }

        if (hasRole(authentication, "MANAGER")) {
            return "Все".equals(status)
                    ? orderBoardQueryService.getWorkerBoardOrderDTOAndKeywordByManagerAll(principal, keyword, pageNumber, pageSize, sortDirection)
                    : orderService.getAllOrderDTOAndKeywordByManager(principal, keyword, status, pageNumber, pageSize, sortDirection);
        }

        return "Все".equals(status)
                ? orderBoardQueryService.getWorkerBoardOrderDTOAndKeywordByWorkerAll(principal, keyword, pageNumber, pageSize, sortDirection)
                : orderBoardQueryService.getAllOrderDTOAndKeywordByWorker(resolveWorker(principal), keyword, status, pageNumber, pageSize, sortDirection);
    }

    private PageResponse<WorkerReviewResponse> loadReviewResponses(
            Principal principal,
            Authentication authentication,
            Worker selectedWorker,
            String section,
            String keyword,
            int pageNumber,
            int pageSize,
            String sortDirection
    ) {
        if (SECTION_BAD.equals(section)) {
            Page<BadReviewTask> tasks = loadBadReviewTasks(
                    principal,
                    authentication,
                    selectedWorker,
                    keyword,
                    pageNumber,
                    pageSize,
                    sortDirection
            );
            return toBadTaskPageResponse(tasks);
        }

        if (SECTION_RECOVERY.equals(section)) {
            Page<ReviewRecoveryTask> tasks = loadRecoveryTasks(
                    principal,
                    authentication,
                    selectedWorker,
                    keyword,
                    pageNumber,
                    pageSize,
                    sortDirection
            );
            return toRecoveryTaskPageResponse(tasks);
        }

        return toReviewPageResponse(
                loadReviewPage(principal, authentication, selectedWorker, section, pageNumber, pageSize, sortDirection, keyword)
        );
    }

    private Page<ReviewRecoveryTask> loadRecoveryTasks(
            Principal principal,
            Authentication authentication,
            Worker selectedWorker,
            String keyword,
            int pageNumber,
            int pageSize,
            String sortDirection
    ) {
        return loadRecoveryTasks(
                principal,
                authentication,
                selectedWorker,
                keyword,
                pageNumber,
                pageSize,
                sortDirection,
                recoveryTaskBoardHorizon(authentication)
        );
    }

    private Page<ReviewRecoveryTask> loadRecoveryTasks(
            Principal principal,
            Authentication authentication,
            Worker selectedWorker,
            String keyword,
            int pageNumber,
            int pageSize,
            String sortDirection,
            LocalDate dueOnOrBefore
    ) {
        PageRequest pageable = PageRequest.of(pageNumber, pageSize, recoveryTaskSort(sortDirection));
        LocalDate date = Objects.requireNonNull(dueOnOrBefore, "dueOnOrBefore");

        if (selectedWorker != null) {
            return reviewRecoveryTaskService.getDueTasksToWorker(selectedWorker, date, keyword, pageable);
        }

        if (hasRole(authentication, "ADMIN")) {
            return reviewRecoveryTaskService.getDueTasksToAdmin(date, keyword, pageable);
        }
        if (hasRole(authentication, "OWNER")) {
            return reviewRecoveryTaskService.getDueTasksToOwner(resolveOwnerManagers(principal), date, keyword, pageable);
        }
        if (hasRole(authentication, "MANAGER")) {
            return reviewRecoveryTaskService.getDueTasksToManager(resolveManager(principal), date, keyword, pageable);
        }
        return reviewRecoveryTaskService.getDueTasksToWorker(resolveWorker(principal), date, keyword, pageable);
    }

    private Page<BadReviewTask> loadBadReviewTasks(
            Principal principal,
            Authentication authentication,
            Worker selectedWorker,
            String keyword,
            int pageNumber,
            int pageSize,
            String sortDirection
    ) {
        return loadBadReviewTasks(
                principal,
                authentication,
                selectedWorker,
                keyword,
                pageNumber,
                pageSize,
                sortDirection,
                LocalDate.now()
        );
    }

    private Page<BadReviewTask> loadBadReviewTasks(
            Principal principal,
            Authentication authentication,
            Worker selectedWorker,
            String keyword,
            int pageNumber,
            int pageSize,
            String sortDirection,
            LocalDate dueOnOrBefore
    ) {
        PageRequest pageable = PageRequest.of(pageNumber, pageSize, badReviewTaskSort(sortDirection));
        LocalDate date = Objects.requireNonNull(dueOnOrBefore, "dueOnOrBefore");

        if (selectedWorker != null) {
            return badReviewTaskService.getDueTasksToWorker(selectedWorker, date, keyword, pageable);
        }

        if (hasRole(authentication, "ADMIN")) {
            return badReviewTaskService.getDueTasksToAdmin(date, keyword, pageable);
        }
        if (hasRole(authentication, "OWNER")) {
            return badReviewTaskService.getDueTasksToOwner(resolveOwnerManagers(principal), date, keyword, pageable);
        }
        if (hasRole(authentication, "MANAGER")) {
            return badReviewTaskService.getDueTasksToManager(resolveManager(principal), date, keyword, pageable);
        }
        return badReviewTaskService.getDueTasksToWorker(resolveWorker(principal), date, keyword, pageable);
    }

    private Page<ReviewDTOOne> loadReviewPage(
            Principal principal,
            Authentication authentication,
            String section,
            int pageNumber,
            int pageSize
    ) {
        return loadReviewPage(principal, authentication, section, pageNumber, pageSize, "desc");
    }

    private Page<ReviewDTOOne> loadReviewPage(
            Principal principal,
            Authentication authentication,
            String section,
            int pageNumber,
            int pageSize,
            String sortDirection
    ) {
        return loadReviewPage(principal, authentication, null, section, pageNumber, pageSize, sortDirection, "");
    }

    private Page<ReviewDTOOne> loadReviewPage(
            Principal principal,
            Authentication authentication,
            Worker selectedWorker,
            String section,
            int pageNumber,
            int pageSize,
            String sortDirection,
            String keyword
    ) {
        LocalDate date = SECTION_NAGUL.equals(section) ? nagulLookaheadDate() : LocalDate.now();
        return loadReviewPage(
                principal,
                authentication,
                selectedWorker,
                section,
                pageNumber,
                pageSize,
                sortDirection,
                keyword,
                date
        );
    }

    private Page<ReviewDTOOne> loadReviewPage(
            Principal principal,
            Authentication authentication,
            Worker selectedWorker,
            String section,
            int pageNumber,
            int pageSize,
            String sortDirection,
            String keyword,
            LocalDate dueOnOrBefore
    ) {
        LocalDate date = Objects.requireNonNull(dueOnOrBefore, "dueOnOrBefore");

        if (selectedWorker != null) {
            if (SECTION_BAD.equals(section)) {
                return reviewService.getAllReviewDTOByWorkerByOrderStatus(selectedWorker, ORDER_STATUS_UNPAID, pageNumber, pageSize, sortDirection, keyword);
            }
            if (SECTION_NAGUL.equals(section)) {
                return reviewService.getAllReviewDTOByWorkerByPublishToVigul(selectedWorker, date, pageNumber, pageSize, sortDirection, keyword);
            }
            return reviewService.getAllReviewDTOByWorkerByPublish(selectedWorker, date, pageNumber, pageSize, sortDirection, keyword);
        }

        if (SECTION_BAD.equals(section)) {
            if (hasRole(authentication, "ADMIN")) {
                return reviewService.getAllReviewDTOByOrderStatusToAdmin(ORDER_STATUS_UNPAID, pageNumber, pageSize, sortDirection, keyword);
            }
            if (hasRole(authentication, "OWNER")) {
                return reviewService.getAllReviewDTOByOwnerByOrderStatus(ORDER_STATUS_UNPAID, principal, pageNumber, pageSize, sortDirection, keyword);
            }
            if (hasRole(authentication, "MANAGER")) {
                return reviewService.getAllReviewDTOByManagerByOrderStatus(ORDER_STATUS_UNPAID, principal, pageNumber, pageSize, sortDirection, keyword);
            }
            return reviewService.getAllReviewDTOByWorkerByOrderStatus(ORDER_STATUS_UNPAID, principal, pageNumber, pageSize, sortDirection, keyword);
        }

        if (SECTION_NAGUL.equals(section)) {
            if (hasRole(authentication, "ADMIN")) {
                return reviewService.getAllReviewDTOAndDateToAdminToVigul(date, pageNumber, pageSize, sortDirection, keyword);
            }
            if (hasRole(authentication, "OWNER")) {
                return reviewService.getAllReviewDTOByOwnerByPublishToVigul(date, principal, pageNumber, pageSize, sortDirection, keyword);
            }
            if (hasRole(authentication, "MANAGER")) {
                return reviewService.getAllReviewDTOByManagerByPublishToVigul(date, principal, pageNumber, pageSize, sortDirection, keyword);
            }
            return reviewService.getAllReviewDTOByWorkerByPublishToVigul(date, principal, pageNumber, pageSize, sortDirection, keyword);
        }

        if (hasRole(authentication, "ADMIN")) {
            return reviewService.getAllReviewDTOAndDateToAdmin(date, pageNumber, pageSize, sortDirection, keyword);
        }
        if (hasRole(authentication, "OWNER")) {
            return reviewService.getAllReviewDTOByOwnerByPublish(date, principal, pageNumber, pageSize, sortDirection, keyword);
        }
        if (hasRole(authentication, "MANAGER")) {
            return reviewService.getAllReviewDTOByManagerByPublish(date, principal, pageNumber, pageSize, sortDirection, keyword);
        }
        return reviewService.getAllReviewDTOByWorkerByPublish(date, principal, pageNumber, pageSize, sortDirection, keyword);
    }

    private List<BotResponse> loadBots(Principal principal, Authentication authentication) {
        List<BotDTO> bots;
        if (hasRole(authentication, "ADMIN") || hasRole(authentication, "OWNER")) {
            bots = botService.getAllBots(authentication);
        } else if (hasRole(authentication, "WORKER")) {
            bots = botService.getAllBotsByWorkerActiveIsTrue(authentication);
        } else {
            bots = List.of();
        }

        return bots.stream()
                .filter(Objects::nonNull)
                .sorted(Comparator.comparing(bot -> safe(bot.getFio()), String.CASE_INSENSITIVE_ORDER))
                .map(this::toBotResponse)
                .toList();
    }

    private List<WorkerMetricResponse> buildMetrics(Principal principal, Authentication authentication) {
        return buildMetrics(principal, authentication, null);
    }

    private List<WorkerMetricResponse> buildMetrics(
            Principal principal,
            Authentication authentication,
            Worker selectedWorker
    ) {
        List<WorkerMetricResponse> metrics = new ArrayList<>();
        // The counters describe what the user can see in every section. Orders that
        // wait for a client remain visible in "New"/"Correction", so they must be
        // included here as well. Actionable counts are still used separately for
        // the publication flow lock below.
        Map<String, Integer> orderCounts = countVisibleOrderMetrics(principal, authentication, selectedWorker);
        Map<String, Integer> reviewCounts = selectedWorker != null
                ? Map.of(
                        SECTION_PUBLISH, reviewService.countOrdersByWorkerAndStatusPublish(selectedWorker, LocalDate.now()),
                        SECTION_NAGUL, reviewService.countOrdersByWorkerAndStatusVigul(selectedWorker, nagulLookaheadDate())
                )
                : reviewService.countBoardReviewMetrics(
                        LocalDate.now(),
                        nagulLookaheadDate(),
                        ORDER_STATUS_UNPAID,
                        principal,
                        primaryBoardRole(authentication)
                );
        int badTaskCount = countBadReviewTasks(principal, authentication, selectedWorker);
        int recoveryTaskCount = countRecoveryTasks(principal, authentication, selectedWorker);

        metrics.add(orderMetric(orderCounts, "Новые", SECTION_NEW, "fiber_new", "yellow"));
        metrics.add(orderMetric(orderCounts, "Коррекция", SECTION_CORRECT, "build_circle", "pink"));
        metrics.add(reviewMetric(reviewCounts, "Выгул", SECTION_NAGUL, "directions_walk", "teal"));
        metrics.add(new WorkerMetricResponse("Восстановление", recoveryTaskCount, "restore", "yellow", SECTION_RECOVERY));
        metrics.add(reviewMetric(reviewCounts, "Публикация", SECTION_PUBLISH, "published_with_changes", "green"));
        metrics.add(new WorkerMetricResponse("Плохие", badTaskCount, "money_off", "gray", SECTION_BAD));
        metrics.add(orderMetric(orderCounts, "Все", SECTION_ALL, "dashboard", "blue"));
        syncWorkerFlowLockFromMetrics(
                principal,
                authentication,
                countOrderMetrics(principal, authentication, selectedWorker)
        );

        if (selectedWorker != null) {
            return metrics;
        }

        Map<String, Integer> deltas = metricSnapshotService.deltas(
                principal,
                UserMetricSnapshotService.PAGE_WORKER,
                metrics.stream()
                        .map(metric -> new UserMetricSnapshotService.MetricValue(
                                metric.section(),
                                metric.section(),
                                metric.value()
                        ))
                        .toList()
        );

        return metrics.stream()
                .map(metric -> metric.withDelta(deltas.getOrDefault(
                        UserMetricSnapshotService.key(metric.section(), metric.section()),
                        0
                )))
                .toList();
    }

    private void syncWorkerFlowLockFromMetrics(
            Principal principal,
            Authentication authentication,
            Map<String, Integer> orderCounts
    ) {
        int flowOrders = countStatus(orderCounts, ORDER_STATUS_NEW) + countStatus(orderCounts, ORDER_STATUS_CORRECT);
        workerPublicationGateService.syncFromMetrics(principal, authentication, flowOrders);
    }

    private int countBadReviewTasks(Principal principal, Authentication authentication) {
        return countBadReviewTasks(principal, authentication, null);
    }

    private int countBadReviewTasks(Principal principal, Authentication authentication, Worker selectedWorker) {
        LocalDate date = LocalDate.now();
        if (selectedWorker != null) {
            return badReviewTaskService.countDueTasksToWorker(selectedWorker, date);
        }
        if (hasRole(authentication, "ADMIN")) {
            return badReviewTaskService.countDueTasksToAdmin(date);
        }
        if (hasRole(authentication, "OWNER")) {
            return badReviewTaskService.countDueTasksToOwner(resolveOwnerManagers(principal), date);
        }
        if (hasRole(authentication, "MANAGER")) {
            return badReviewTaskService.countDueTasksToManager(resolveManager(principal), date);
        }
        return badReviewTaskService.countDueTasksToWorker(resolveWorker(principal), date);
    }

    private int countRecoveryTasks(Principal principal, Authentication authentication, Worker selectedWorker) {
        LocalDate date = recoveryTaskBoardHorizon(authentication);
        if (selectedWorker != null) {
            return reviewRecoveryTaskService.countDueTasksToWorker(selectedWorker, date);
        }
        if (hasRole(authentication, "ADMIN")) {
            return reviewRecoveryTaskService.countDueTasksToAdmin(date);
        }
        if (hasRole(authentication, "OWNER")) {
            return reviewRecoveryTaskService.countDueTasksToOwner(resolveOwnerManagers(principal), date);
        }
        if (hasRole(authentication, "MANAGER")) {
            return reviewRecoveryTaskService.countDueTasksToManager(resolveManager(principal), date);
        }
        return reviewRecoveryTaskService.countDueTasksToWorker(resolveWorker(principal), date);
    }

    private LocalDate recoveryTaskBoardHorizon(Authentication authentication) {
        if (hasRole(authentication, "ADMIN") || hasRole(authentication, "OWNER") || hasRole(authentication, "MANAGER")) {
            return DATABASE_MAX_DATE;
        }
        return LocalDate.now();
    }

    private WorkerMetricResponse orderMetric(
            Map<String, Integer> counts,
            String label,
            String section,
            String icon,
            String tone
    ) {
        String status = SECTION_NEW.equals(section) ? "Новый" : SECTION_CORRECT.equals(section) ? "Коррекция" : "Все";
        return new WorkerMetricResponse(label, countStatus(counts, status), icon, tone, section);
    }

    private Map<String, Integer> countOrderMetrics(Principal principal, Authentication authentication) {
        return countOrderMetrics(principal, authentication, null);
    }

    private Map<String, Integer> countOrderMetrics(
            Principal principal,
            Authentication authentication,
            Worker selectedWorker
    ) {
        if (selectedWorker != null) {
            return withPaidStatusCount(
                    orderService.countActionableOrdersByStatusToWorker(selectedWorker),
                    orderService.countOrdersByWorkerAndStatus(selectedWorker, ORDER_STATUS_PAID)
            );
        }
        if (hasRole(authentication, "ADMIN")) {
            return orderService.countActionableOrdersByStatus();
        }
        if (hasRole(authentication, "OWNER")) {
            return orderService.countActionableOrdersByStatusToOwner(resolveOwnerManagers(principal));
        }
        if (hasRole(authentication, "MANAGER")) {
            Manager manager = resolveManager(principal);
            return withPaidStatusCount(
                    orderService.countActionableOrdersByStatusToManager(manager),
                    orderService.getAllOrderDTOByStatusToManager(manager, ORDER_STATUS_PAID)
            );
        }
        Worker worker = resolveWorker(principal);
        return withPaidStatusCount(
                orderService.countActionableOrdersByStatusToWorker(worker),
                orderService.countOrdersByWorkerAndStatus(worker, ORDER_STATUS_PAID)
        );
    }

    private Map<String, Integer> countVisibleOrderMetrics(
            Principal principal,
            Authentication authentication,
            Worker selectedWorker
    ) {
        if (selectedWorker != null) {
            return withPaidStatusCount(
                    orderService.countOrdersByStatusToWorker(selectedWorker),
                    orderService.countOrdersByWorkerAndStatus(selectedWorker, ORDER_STATUS_PAID)
            );
        }
        if (hasRole(authentication, "ADMIN")) {
            return orderService.countOrdersByStatus();
        }
        if (hasRole(authentication, "OWNER")) {
            return orderService.countOrdersByStatusToOwner(resolveOwnerManagers(principal));
        }
        if (hasRole(authentication, "MANAGER")) {
            Manager manager = resolveManager(principal);
            return withPaidStatusCount(
                    orderService.countOrdersByStatusToManager(manager),
                    orderService.getAllOrderDTOByStatusToManager(manager, ORDER_STATUS_PAID)
            );
        }
        Worker worker = resolveWorker(principal);
        return withPaidStatusCount(
                orderService.countOrdersByStatusToWorker(worker),
                orderService.countOrdersByWorkerAndStatus(worker, ORDER_STATUS_PAID)
        );
    }

    private Map<String, Integer> withPaidStatusCount(Map<String, Integer> counts, int paidCount) {
        Map<String, Integer> result = new LinkedHashMap<>();
        if (counts != null) {
            result.putAll(counts);
        }
        result.put(ORDER_STATUS_PAID, Math.max(paidCount, 0));
        return result;
    }

    private int countStatus(Map<String, Integer> counts, String status) {
        if (counts == null || counts.isEmpty()) {
            return 0;
        }
        if ("Все".equals(status)) {
            long total = counts.values().stream()
                    .mapToLong(Integer::longValue)
                    .sum();
            return total > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) total;
        }
        return counts.getOrDefault(status, 0);
    }

    private WorkerMetricResponse reviewMetric(
            Map<String, Integer> counts,
            String label,
            String section,
            String icon,
            String tone
    ) {
        return new WorkerMetricResponse(
                label,
                counts == null ? 0 : counts.getOrDefault(section, 0),
                icon,
                tone,
                section
        );
    }

    private WorkerPermissionsResponse buildPermissions(Authentication authentication) {
        boolean admin = hasRole(authentication, "ADMIN");
        boolean owner = hasRole(authentication, "OWNER");
        boolean manager = hasRole(authentication, "MANAGER");
        boolean worker = hasRole(authentication, "WORKER");
        return new WorkerPermissionsResponse(
                admin || owner,
                admin || owner || manager,
                admin || owner || manager,
                admin || owner,
                admin || owner || worker,
                admin || owner || manager,
                admin || owner || manager || worker,
                admin || owner || manager || worker
        );
    }

    private boolean hasOnlyWorkerRole(Authentication authentication) {
        return hasRole(authentication, "WORKER")
                && !hasRole(authentication, "ADMIN")
                && !hasRole(authentication, "OWNER")
                && !hasRole(authentication, "MANAGER");
    }

    private void enforceReviewSourceAccess(Long reviewId, String sourceSection) {
        enforceReviewSourceAccess(reviewService.getReviewById(reviewId), sourceSection);
    }

    private void enforceReviewSourceAccess(Review review, String sourceSection) {
        if (review != null && review.getId() != null) {
            assignmentMutationGuardService.assertReview(review.getId());
        }
        String normalized = safe(sourceSection).trim().toLowerCase(Locale.ROOT);
        String orderSection = reviewOrderSection(review);
        if (orderSection != null) {
            workerCellularAccessService.enforceSection(orderSection);
            return;
        }
        if (WorkerCellularAccessService.PROTECTED_SECTIONS.contains(normalized)) {
            workerCellularAccessService.enforceSection(normalized);
            return;
        }
        workerCellularAccessService.enforceSection(
                review != null && review.isVigul() ? SECTION_PUBLISH : SECTION_NAGUL
        );
    }

    private String reviewOrderSection(Review review) {
        if (review == null
                || review.getOrderDetails() == null
                || review.getOrderDetails().getOrder() == null
                || review.getOrderDetails().getOrder().getStatus() == null) {
            return null;
        }
        String status = safe(review.getOrderDetails().getOrder().getStatus().getTitle()).trim();
        if (ORDER_STATUS_NEW.equalsIgnoreCase(status)) {
            return SECTION_NEW;
        }
        if (ORDER_STATUS_CORRECT.equalsIgnoreCase(status)) {
            return SECTION_CORRECT;
        }
        return null;
    }

    private void recordPublicationActivityIfNeeded(
            WorkerActivitySourceRequest source,
            Principal principal,
            Authentication authentication
    ) {
        if (isSourceSection(source, SECTION_PUBLISH)) {
            workerPublicationGateService.recordPublicationActivity(principal, authentication);
        }
    }

    private void enforcePublicationSessionIfNeeded(
            WorkerActivitySourceRequest source,
            Principal principal,
            Authentication authentication
    ) {
        if (isSourceSection(source, SECTION_PUBLISH)) {
            enforcePublicationSession(principal, authentication);
        }
    }

    private void recordPublicationActivityIfNeeded(
            ReviewCopyClickRequest source,
            Principal principal,
            Authentication authentication
    ) {
        if (source != null && SECTION_PUBLISH.equalsIgnoreCase(safe(source.sourceSection()).trim())) {
            workerPublicationGateService.recordPublicationActivity(principal, authentication);
        }
    }

    private void enforcePublicationSessionIfNeeded(
            ReviewCopyClickRequest source,
            Principal principal,
            Authentication authentication
    ) {
        if (source != null && SECTION_PUBLISH.equalsIgnoreCase(safe(source.sourceSection()).trim())) {
            enforcePublicationSession(principal, authentication);
        }
    }

    private void enforcePublicationSession(Principal principal, Authentication authentication) {
        workerPublicationGateService.blockForPublication(principal, authentication)
                .ifPresent(block -> {
                    throw new ResponseStatusException(HttpStatus.CONFLICT, block.message());
                });
    }

    private void removeFinancialData(OrderDTOList order) {
        if (order == null) {
            return;
        }
        order.setSum(null);
        order.setTotalSumWithBadReviews(null);
        order.setBadReviewTasksSum(null);
        order.setManagerPayText(null);
        order.setCommonInvoiceAmount(null);
        order.setCommonInvoicePaid(null);
        order.setCommonInvoiceRemaining(null);
        order.setCommonInvoicePublicUrl(null);
        order.setCommonInvoiceLastError(null);
    }

    private WorkerCredentialPreparationResponse activeCredentialPreparation(Authentication authentication, String section) {
        if (SECTION_PUBLISH.equals(section)) {
            return credentialPreparationService.active(authentication, WorkerCredentialPreparationScope.PUBLISH);
        }
        if (SECTION_NAGUL.equals(section)) {
            return credentialPreparationService.active(authentication, WorkerCredentialPreparationScope.NAGUL);
        }
        return null;
    }

    private BotResponse toBotResponse(BotDTO bot) {
        String workerFio = bot.getWorker() != null && bot.getWorker().getUser() != null
                ? safe(bot.getWorker().getUser().getFio())
                : "";
        String city = bot.getBotCity() != null ? safe(bot.getBotCity().getTitle()) : "";
        return new BotResponse(
                bot.getId(),
                !safe(bot.getLogin()).isBlank(),
                !safe(bot.getPassword()).isBlank(),
                safe(bot.getFio()),
                city,
                bot.getCounter(),
                workerFio,
                safe(bot.getStatus()),
                bot.isActive()
        );
    }

    private WorkerReviewResponse toReviewResponse(ReviewDTOOne review) {
        return new WorkerReviewResponse(
                review.getId(),
                review.getCompanyId(),
                review.getOrderDetailsId(),
                review.getOrderId(),
                safe(review.getOrderStatus()),
                safe(review.getText()),
                safe(review.getAnswer()),
                safe(review.getCategory()),
                safe(review.getSubCategory()),
                review.getBotId(),
                safe(review.getBotFio()),
                !safe(review.getBotLogin()).isBlank(),
                !safe(review.getBotPassword()).isBlank(),
                review.getBotCounter(),
                safe(review.getCompanyTitle()),
                safe(review.getCommentCompany()),
                safe(review.getOrderComments()),
                safe(review.getFilialCity()),
                safe(review.getFilialTitle()),
                safe(review.getFilialUrl()),
                review.getProductId(),
                safe(review.getProductTitle()),
                review.isProductPhoto(),
                safe(review.getWorkerFio()),
                dateValue(review.getCreated()),
                dateValue(review.getChanged()),
                dateValue(review.getPublishedDate()),
                review.isPublish(),
                review.isVigul(),
                safe(review.getComment()),
                review.getPrice(),
                safe(review.getUrl()),
                !safe(review.getUrlPhoto()).isBlank() ? safe(review.getUrlPhoto()) : safe(review.getUrl()),
                false,
                null,
                review.getId(),
                null,
                null,
                "",
                null,
                "",
                "",
                null,
                false,
                null,
                "",
                "",
                "",
                null
        );
    }

    private WorkerReviewResponse toBadTaskReviewResponse(BadReviewTask task) {
        Review sourceReview = task.getSourceReview();
        ReviewDTOOne review = reviewService.toReviewDTOOne(sourceReview);
        Bot bot = task.getBot();
        Long botId = bot != null ? bot.getId() : review.getBotId();
        String botFio = firstNonBlank(task.getBotFioSnapshot(), bot != null ? bot.getFio() : null, review.getBotFio());
        boolean botLoginPresent = !firstNonBlank(
                task.getBotLoginSnapshot(),
                bot != null ? bot.getLogin() : null,
                review.getBotLogin()
        ).isBlank();
        boolean botPasswordPresent = !firstNonBlank(
                task.getBotPasswordSnapshot(),
                bot != null ? bot.getPassword() : null,
                review.getBotPassword()
        ).isBlank();
        int botCounter = bot != null ? bot.getCounter() : review.getBotCounter();
        String workerFio = task.getWorker() != null && task.getWorker().getUser() != null
                ? safe(task.getWorker().getUser().getFio())
                : safe(review.getWorkerFio());
        String taskText = firstNonBlank(task.getTaskText(), review.getText());

        return new WorkerReviewResponse(
                review.getId(),
                review.getCompanyId(),
                review.getOrderDetailsId(),
                review.getOrderId(),
                safe(review.getOrderStatus()),
                taskText,
                safe(review.getAnswer()),
                safe(review.getCategory()),
                safe(review.getSubCategory()),
                botId,
                botFio,
                botLoginPresent,
                botPasswordPresent,
                botCounter,
                safe(review.getCompanyTitle()),
                safe(review.getCommentCompany()),
                safe(review.getOrderComments()),
                safe(review.getFilialCity()),
                safe(review.getFilialTitle()),
                safe(review.getFilialUrl()),
                review.getProductId(),
                safe(review.getProductTitle()),
                review.isProductPhoto(),
                workerFio,
                dateValue(review.getCreated()),
                dateValue(review.getChanged()),
                dateValue(task.getScheduledDate()),
                review.isPublish(),
                review.isVigul(),
                safe(review.getComment()),
                task.getPrice(),
                safe(review.getUrl()),
                !safe(review.getUrlPhoto()).isBlank() ? safe(review.getUrlPhoto()) : safe(review.getUrl()),
                true,
                task.getId(),
                review.getId(),
                task.getOriginalRating(),
                task.getTargetRating(),
                task.getStatus() == null ? "" : task.getStatus().name(),
                task.getPrice(),
                dateValue(task.getScheduledDate()),
                dateValue(task.getCompletedDate()),
                safe(task.getComment()),
                false,
                null,
                "",
                "",
                "",
                workerId(task.getWorker())
        );
    }

    private WorkerReviewResponse toRecoveryTaskReviewResponse(ReviewRecoveryTask task) {
        Review sourceReview = task.getSourceReview();
        ReviewDTOOne review = sourceReview == null
                ? archiveRecoveryReview(task)
                : reviewService.toReviewDTOOne(sourceReview);
        Bot bot = task.getBot();
        Long botId = bot != null ? bot.getId() : review.getBotId();
        String botFio = bot != null ? safe(bot.getFio()) : safe(task.getBotFioSnapshot());
        boolean botLoginPresent = !(bot != null
                ? safe(bot.getLogin())
                : safe(task.getBotLoginSnapshot())).isBlank();
        boolean botPasswordPresent = !(bot != null
                ? safe(bot.getPassword())
                : safe(task.getBotPasswordSnapshot())).isBlank();
        int botCounter = bot != null ? bot.getCounter() : review.getBotCounter();
        String workerFio = task.getWorker() != null && task.getWorker().getUser() != null
                ? safe(task.getWorker().getUser().getFio())
                : safe(review.getWorkerFio());
        String urlPhoto = !safe(review.getUrlPhoto()).isBlank() ? safe(review.getUrlPhoto()) : safe(review.getUrl());

        return new WorkerReviewResponse(
                review.getId(),
                recoveryCompanyId(task, review),
                review.getOrderDetailsId(),
                recoveryOrderId(task, review),
                recoveryOrderStatus(task, review),
                safe(task.getRecoveryText()),
                safe(task.getRecoveryAnswer()),
                safe(review.getCategory()),
                safe(review.getSubCategory()),
                botId,
                botFio,
                botLoginPresent,
                botPasswordPresent,
                botCounter,
                recoveryCompanyTitle(task, review),
                recoveryCompanyNote(task, review),
                recoveryOrderNote(task, review),
                recoveryFilialCity(task, review),
                recoveryFilialTitle(task, review),
                recoveryFilialUrl(task, review),
                review.getProductId(),
                safe(review.getProductTitle()),
                review.isProductPhoto(),
                workerFio,
                dateValue(review.getCreated()),
                dateValue(review.getChanged()),
                dateValue(task.getScheduledDate()),
                review.isPublish(),
                review.isVigul(),
                safe(review.getComment()),
                review.getPrice(),
                safe(review.getUrl()),
                urlPhoto,
                false,
                null,
                review.getId(),
                null,
                null,
                "",
                null,
                "",
                "",
                null,
                true,
                task.getId(),
                task.getStatus() == null ? "" : task.getStatus().name(),
                dateValue(task.getScheduledDate()),
                dateValue(task.getCompletedDate()),
                workerId(task.getWorker())
        );
    }

    private ReviewDTOOne archiveRecoveryReview(ReviewRecoveryTask task) {
        if (task == null) {
            return new ReviewDTOOne();
        }
        Bot bot = task.getBot();
        return ReviewDTOOne.builder()
                .id(task.getArchiveReviewId())
                .companyId(task.getArchiveCompanyId())
                .orderDetailsId(task.getArchiveOrderDetailsId())
                .orderId(task.getArchiveOrderId())
                .orderStatus(firstNonBlank(task.getArchiveOrderStatus(), "Архив"))
                .text(task.getOriginalText())
                .answer(task.getOriginalAnswer())
                .category(task.getArchiveCategory())
                .subCategory(task.getArchiveSubCategory())
                .botId(bot != null ? bot.getId() : null)
                .botFio(bot != null ? bot.getFio() : task.getBotFioSnapshot())
                .botLogin(bot != null ? bot.getLogin() : task.getBotLoginSnapshot())
                .botPassword(bot != null ? bot.getPassword() : task.getBotPasswordSnapshot())
                .botCounter(bot != null ? bot.getCounter() : 0)
                .companyTitle(task.getArchiveCompanyTitle())
                .commentCompany(task.getArchiveCompanyNote())
                .orderComments(task.getArchiveOrderNote())
                .filialCity(task.getArchiveFilialCity())
                .filialTitle(task.getArchiveFilialTitle())
                .filialUrl(task.getArchiveFilialUrl())
                .productId(task.getArchiveProductId())
                .productTitle(task.getArchiveProductTitle())
                .productPhoto(false)
                .workerFio(task.getWorker() != null && task.getWorker().getUser() != null
                        ? task.getWorker().getUser().getFio()
                        : "")
                .created(task.getArchiveReviewCreated())
                .changed(task.getArchiveReviewChanged())
                .publishedDate(task.getArchiveReviewPublishedDate())
                .publish(task.isArchiveReviewPublish())
                .vigul(task.isArchiveReviewVigul())
                .comment("")
                .price(task.getArchiveReviewPrice())
                .url(task.getArchiveReviewUrl())
                .urlPhoto(task.getArchiveReviewUrl())
                .build();
    }

    private Long recoveryCompanyId(ReviewRecoveryTask task, ReviewDTOOne review) {
        if (review.getCompanyId() != null) {
            return review.getCompanyId();
        }

        Order order = task != null ? task.getOrder() : null;
        Company company = order != null ? order.getCompany() : null;
        return company != null ? company.getId() : null;
    }

    private Long recoveryOrderId(ReviewRecoveryTask task, ReviewDTOOne review) {
        return review.getOrderId() != null
                ? review.getOrderId()
                : task != null && task.getOrder() != null ? task.getOrder().getId() : null;
    }

    private String recoveryOrderStatus(ReviewRecoveryTask task, ReviewDTOOne review) {
        return firstNonBlank(
                review.getOrderStatus(),
                task != null && task.getOrder() != null && task.getOrder().getStatus() != null
                        ? task.getOrder().getStatus().getTitle()
                        : ""
        );
    }

    private String recoveryCompanyTitle(ReviewRecoveryTask task, ReviewDTOOne review) {
        String reviewTitle = safe(review.getCompanyTitle()).trim();
        if (!reviewTitle.isBlank()
                && !REVIEW_DTO_ERROR_COMPANY_TITLE.equalsIgnoreCase(reviewTitle)
                && !REVIEW_DTO_MISSING_ORDER_TITLE.equalsIgnoreCase(reviewTitle)) {
            return reviewTitle;
        }

        Order order = task != null ? task.getOrder() : null;
        Company company = order != null ? order.getCompany() : null;
        return firstNonBlank(company != null ? company.getTitle() : "", reviewTitle);
    }

    private String recoveryCompanyNote(ReviewRecoveryTask task, ReviewDTOOne review) {
        Order order = task != null ? task.getOrder() : null;
        Company company = order != null ? order.getCompany() : null;
        return firstNonBlank(review.getCommentCompany(), company != null ? company.getCommentsCompany() : "");
    }

    private String recoveryOrderNote(ReviewRecoveryTask task, ReviewDTOOne review) {
        Order order = task != null ? task.getOrder() : null;
        return firstNonBlank(review.getOrderComments(), order != null ? order.getZametka() : "");
    }

    private String recoveryFilialCity(ReviewRecoveryTask task, ReviewDTOOne review) {
        Review sourceReview = task != null ? task.getSourceReview() : null;
        Filial filial = sourceReview != null ? sourceReview.getFilial() : null;
        Order order = task != null ? task.getOrder() : null;
        Company company = order != null ? order.getCompany() : null;

        return firstNonBlank(
                review.getFilialCity(),
                filial != null && filial.getCity() != null ? filial.getCity().getTitle() : "",
                company != null ? company.getCity() : ""
        );
    }

    private String recoveryFilialTitle(ReviewRecoveryTask task, ReviewDTOOne review) {
        Review sourceReview = task != null ? task.getSourceReview() : null;
        Filial filial = sourceReview != null ? sourceReview.getFilial() : null;
        return firstNonBlank(review.getFilialTitle(), filial != null ? filial.getTitle() : "");
    }

    private String recoveryFilialUrl(ReviewRecoveryTask task, ReviewDTOOne review) {
        Review sourceReview = task != null ? task.getSourceReview() : null;
        Filial filial = sourceReview != null ? sourceReview.getFilial() : null;
        return firstNonBlank(review.getFilialUrl(), filial != null ? filial.getUrl() : "");
    }

    private void requireCompleteCounter(Order order, String status) {
        if (order.getAmount() > order.getCounter()) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Нельзя перевести заказ в статус \"" + status + "\": опубликовано "
                            + order.getCounter() + " из " + order.getAmount() + " отзывов"
            );
        }
    }

    private void updateReviewPublishDates(Order order) {
        if (order.getDetails() == null || order.getDetails().isEmpty()) {
            return;
        }

        reviewService.updateOrderDetailAndReviewAndPublishDate(orderDetailsService.getOrderDetailDTOById(order.getDetails().getFirst().getId()));
    }

    private void clearClientWaitingIfNeeded(Long orderId, String status) {
        if (isClientWaitingStatus(status)) {
            return;
        }

        Order order = orderService.getOrder(orderId);
        if (!order.isWaitingForClient()) {
            return;
        }

        order.setWaitingForClient(false);
        order.setWaitingForClientChangedAt(null);
        orderService.save(order);
        scheduledClientMessageService.synchronizeClientTextReminderForOrder(order);
    }

    private WorkerSelection resolveWorkerSelection(
            Principal principal,
            Authentication authentication,
            Long requestedWorkerId
    ) {
        boolean available = canSelectWorkerFilter(authentication);
        if (!available) {
            if (requestedWorkerId != null) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Выбор специалиста недоступен");
            }
            return new WorkerSelection(List.of(), null, false);
        }

        List<Worker> workers = workerFilterWorkers(principal, authentication);
        List<WorkerOptionResponse> options = workers.stream()
                .map(worker -> new WorkerOptionResponse(worker.getId(), workerOptionLabel(worker)))
                .toList();

        if (requestedWorkerId == null) {
            return new WorkerSelection(options, null, true);
        }

        Worker selectedWorker = workers.stream()
                .filter(worker -> Objects.equals(worker.getId(), requestedWorkerId))
                .findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN, "Этот специалист недоступен"));

        return new WorkerSelection(options, selectedWorker, true);
    }

    private boolean canSelectWorkerFilter(Authentication authentication) {
        return hasRole(authentication, "ADMIN") || hasRole(authentication, "OWNER") || hasRole(authentication, "MANAGER");
    }

    private Worker assignmentWorker(
            WorkerAssignmentRequest request,
            Principal principal,
            Authentication authentication
    ) {
        if (request == null || request.workerId() == null || request.workerId() <= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Специалист не указан");
        }

        return workerFilterWorkers(principal, authentication).stream()
                .filter(worker -> Objects.equals(worker.getId(), request.workerId()))
                .findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN, "Этот специалист недоступен"));
    }

    private void enforceTaskAssignmentAccess(
            Order order,
            Manager recoveryManager,
            Principal principal,
            Authentication authentication
    ) {
        if (hasRole(authentication, "ADMIN")) {
            return;
        }

        Manager authoritativeManager = order == null ? recoveryManager : order.getManager();
        if (hasRole(authentication, "MANAGER")) {
            Manager currentManager = resolveManager(principal);
            if (sameManager(currentManager, authoritativeManager)) {
                return;
            }
        } else if (hasRole(authentication, "OWNER")) {
            boolean allowed = resolveOwnerManagers(principal).stream().anyMatch(manager ->
                    sameManager(manager, authoritativeManager)
            );
            if (allowed) {
                return;
            }
        }

        throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Эта задача недоступна");
    }

    private boolean sameManager(Manager left, Manager right) {
        return left != null
                && right != null
                && left.getId() != null
                && Objects.equals(left.getId(), right.getId());
    }

    private DailyWorkProgressResponse workerDailyProgress(
            Principal principal,
            Authentication authentication,
            Worker selectedWorker
    ) {
        if (!staffDailyProgressService.progressEnabled()) {
            return null;
        }

        LocalDate today = LocalDate.now();
        if (selectedWorker != null) {
            return staffDailyProgressService.workerProgressSnapshotByWorkers(List.of(selectedWorker), today)
                    .get(selectedWorker.getId());
        }

        if (hasRole(authentication, "ADMIN") || hasRole(authentication, "OWNER") || hasRole(authentication, "MANAGER")) {
            return staffDailyProgressService.aggregateWorkerProgressSnapshot(
                    workerFilterWorkers(principal, authentication),
                    today
            );
        }

        if (hasRole(authentication, "WORKER")) {
            Worker worker = resolveWorker(principal);
            return worker == null
                    ? null
                    : staffDailyProgressService.workerProgressSnapshotByWorkers(List.of(worker), today).get(worker.getId());
        }

        return null;
    }

    private List<Worker> workerFilterWorkers(Principal principal, Authentication authentication) {
        if (hasRole(authentication, "ADMIN")) {
            return sortWorkerOptions(workerService.getAllWorkers());
        }
        if (hasRole(authentication, "OWNER")) {
            List<Manager> managers = resolveOwnerManagers(principal).stream().toList();
            return managers.isEmpty()
                    ? List.of()
                    : sortWorkerOptions(workerService.getAllWorkersToManagerList(managers).stream().toList());
        }
        if (hasRole(authentication, "MANAGER")) {
            Manager manager = resolveManager(principal);
            return manager == null ? List.of() : sortWorkerOptions(workerService.getAllWorkersToManager(manager));
        }
        return List.of();
    }

    private List<Worker> sortWorkerOptions(List<Worker> workers) {
        if (workers == null || workers.isEmpty()) {
            return List.of();
        }

        return workers.stream()
                .filter(worker -> worker != null && worker.getId() != null)
                .distinct()
                .sorted(Comparator.comparing(this::workerOptionLabel, String.CASE_INSENSITIVE_ORDER))
                .toList();
    }

    private String workerOptionLabel(Worker worker) {
        User user = worker == null ? null : worker.getUser();
        if (user != null && !safe(user.getFio()).isBlank()) {
            return user.getFio().trim();
        }
        if (user != null && !safe(user.getUsername()).isBlank()) {
            return user.getUsername().trim();
        }
        return worker != null && worker.getId() != null ? "Специалист #" + worker.getId() : "Специалист";
    }

    private List<Object[]> loadOverdueOrderSummary(Principal principal, Authentication authentication, LocalDate cutoff) {
        if (hasRole(authentication, "ADMIN")) {
            return orderRepository.summarizeOverdueOrders(cutoff, OVERDUE_IGNORED_STATUSES);
        }
        if (hasRole(authentication, "OWNER")) {
            Set<Manager> managers = resolveOwnerManagers(principal);
            return managers.isEmpty()
                    ? List.of()
                    : orderRepository.summarizeOverdueOrdersByManagers(managers, cutoff, OVERDUE_IGNORED_STATUSES);
        }
        if (hasRole(authentication, "MANAGER")) {
            return orderRepository.summarizeOverdueOrdersByManager(
                    resolveManager(principal),
                    cutoff,
                    OVERDUE_IGNORED_STATUSES
            );
        }
        return orderRepository.summarizeOverdueOrdersByWorker(
                resolveWorker(principal),
                cutoff,
                OVERDUE_IGNORED_STATUSES
        );
    }

    private ManagerOverdueStatusResponse overdueOrderSection(
            List<Object[]> rows,
            LocalDate today,
            String orderStatus,
            String sectionLabel
    ) {
        long count = 0;
        long maxDays = 0;
        if (rows != null) {
            for (Object[] row : rows) {
                if (!orderStatus.equals(rowString(row, 0, ""))) {
                    continue;
                }
                count += rowLong(row, 1);
                maxDays = Math.max(maxDays, daysSince(rowDate(row, 2), today));
            }
        }
        return new ManagerOverdueStatusResponse(sectionLabel, count, maxDays);
    }

    private ManagerOverdueStatusResponse overdueReviewSection(
            Principal principal,
            Authentication authentication,
            String section,
            String sectionLabel,
            LocalDate cutoff,
            LocalDate today
    ) {
        Page<ReviewDTOOne> page = loadReviewPage(
                principal,
                authentication,
                null,
                section,
                0,
                1,
                "asc",
                "",
                cutoff
        );
        LocalDate oldestDate = page.getContent().isEmpty() ? null : page.getContent().getFirst().getPublishedDate();
        return new ManagerOverdueStatusResponse(sectionLabel, page.getTotalElements(), daysSince(oldestDate, today));
    }

    private boolean credentialPreparationRequired(ReviewCopyClickRequest source) {
        if (source == null) {
            return false;
        }
        String section = safe(source.sourceSection()).trim().toLowerCase(Locale.ROOT);
        return SECTION_PUBLISH.equals(section) || SECTION_NAGUL.equals(section);
    }

    private ManagerOverdueStatusResponse overdueRecoverySection(
            Principal principal,
            Authentication authentication,
            LocalDate cutoff,
            LocalDate today
    ) {
        Page<ReviewRecoveryTask> page = loadRecoveryTasks(principal, authentication, null, "", 0, 1, "asc", cutoff);
        LocalDate oldestDate = page.getContent().isEmpty() ? null : page.getContent().getFirst().getScheduledDate();
        return new ManagerOverdueStatusResponse("Восстановление", page.getTotalElements(), daysSince(oldestDate, today));
    }

    private ManagerOverdueStatusResponse overdueBadSection(
            Principal principal,
            Authentication authentication,
            LocalDate cutoff,
            LocalDate today
    ) {
        Page<BadReviewTask> page = loadBadReviewTasks(principal, authentication, null, "", 0, 1, "asc", cutoff);
        LocalDate oldestDate = page.getContent().isEmpty() ? null : page.getContent().getFirst().getScheduledDate();
        return new ManagerOverdueStatusResponse("Плохие", page.getTotalElements(), daysSince(oldestDate, today));
    }

    private void addPositiveStatus(List<ManagerOverdueStatusResponse> statuses, ManagerOverdueStatusResponse status) {
        if (status.count() > 0) {
            statuses.add(status);
        }
    }

    private Manager resolveManager(Principal principal) {
        User user = userService.findByUserName(principal.getName())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Пользователь не найден"));
        return managerService.getManagerByUserId(user.getId());
    }

    private Worker resolveWorker(Principal principal) {
        User user = userService.findByUserName(principal.getName())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Пользователь не найден"));
        Worker worker = workerService.getWorkerByUserId(user.getId());
        if (worker == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Специалист не найден");
        }
        return worker;
    }

    private User currentUser(Authentication authentication) {
        if (authentication == null || authentication.getName() == null || authentication.getName().isBlank()) {
            return null;
        }

        return userService.findByUserName(authentication.getName()).orElse(null);
    }

    private Set<Manager> resolveOwnerManagers(Principal principal) {
        if (principal == null || principal.getName() == null || principal.getName().isBlank()) {
            return Set.of();
        }
        User owner = userService.findByUserName(principal.getName()).orElse(null);
        if (owner != null
                && OWNER_CONTROL_ALL_MANAGERS.equalsIgnoreCase(safe(owner.getOwnerControlViewMode()).trim())) {
            List<Manager> managers = managerService.getAllManagers();
            return managers == null || managers.isEmpty()
                    ? Set.of()
                    : new java.util.LinkedHashSet<>(managers);
        }
        return userService.findManagersByUserName(principal.getName());
    }

    private List<ManagerOverdueStatusResponse> toOverdueStatuses(List<Object[]> rows, LocalDate today) {
        if (rows == null || rows.isEmpty()) {
            return List.of();
        }

        return rows.stream()
                .map(row -> new ManagerOverdueStatusResponse(
                        rowString(row, 0, "Без статуса"),
                        rowLong(row, 1),
                        daysSince(rowDate(row, 2), today)
                ))
                .filter(status -> status.count() > 0)
                .sorted(Comparator.comparingLong(ManagerOverdueStatusResponse::maxDays).reversed())
                .toList();
    }

    private long daysSince(LocalDate date, LocalDate today) {
        if (date == null) {
            return 0;
        }

        return ChronoUnit.DAYS.between(date, today);
    }

    private long rowLong(Object[] row, int index) {
        Object value = rowValue(row, index);
        return value instanceof Number number ? number.longValue() : 0;
    }

    private LocalDate rowDate(Object[] row, int index) {
        Object value = rowValue(row, index);
        return value instanceof LocalDate localDate ? localDate : null;
    }

    private String rowString(Object[] row, int index, String fallback) {
        Object value = rowValue(row, index);
        if (value == null) {
            return fallback;
        }

        String text = value.toString();
        return text.isBlank() ? fallback : text;
    }

    private Object rowValue(Object[] row, int index) {
        return row != null && index >= 0 && index < row.length ? row[index] : null;
    }

    private boolean isOrderSection(String section) {
        return SECTION_NEW.equals(section) || SECTION_CORRECT.equals(section) || SECTION_ALL.equals(section);
    }

    private boolean isReviewSection(String section) {
        return SECTION_NAGUL.equals(section)
                || SECTION_RECOVERY.equals(section)
                || SECTION_PUBLISH.equals(section)
                || SECTION_BAD.equals(section);
    }

    private boolean isCurrentSectionRequest(String section) {
        return section != null && SECTION_CURRENT.equals(section.toLowerCase(Locale.ROOT).trim());
    }

    private String currentWorkSection(List<WorkerMetricResponse> metrics) {
        return CURRENT_WORK_SECTIONS.stream()
                .filter(section -> metricValue(metrics, section) > 0)
                .findFirst()
                .orElse(SECTION_NEW);
    }

    private int metricValue(List<WorkerMetricResponse> metrics, String section) {
        if (metrics == null || metrics.isEmpty()) {
            return 0;
        }

        return metrics.stream()
                .filter(metric -> section.equals(metric.section()))
                .mapToInt(WorkerMetricResponse::value)
                .findFirst()
                .orElse(0);
    }

    private Long workerId(Worker worker) {
        return worker == null ? null : worker.getId();
    }

    private WorkerFlowRedirect workerFlowRedirect(Principal principal, Authentication authentication, String requestedSection) {
        return workerPublicationGateService.redirectFor(principal, authentication, requestedSection)
                .map(block -> new WorkerFlowRedirect(block.section(), block.message()))
                .orElse(null);
    }

    private boolean matchesReviewKeyword(ReviewDTOOne review, String keyword) {
        String normalizedKeyword = keyword == null ? "" : keyword.trim().toLowerCase(Locale.ROOT);
        if (normalizedKeyword.isBlank()) {
            return true;
        }

        return containsReviewKeyword(normalizedKeyword,
                String.valueOf(review.getId()),
                String.valueOf(review.getOrderId()),
                String.valueOf(review.getCompanyId()),
                review.getCompanyTitle(),
                review.getFilialCity(),
                review.getFilialTitle(),
                review.getText(),
                review.getAnswer(),
                review.getBotFio(),
                review.getWorkerFio(),
                review.getProductTitle(),
                review.getCategory(),
                review.getSubCategory(),
                review.getCommentCompany(),
                review.getOrderComments(),
                review.getOrderStatus()
        );
    }

    private boolean containsReviewKeyword(String keyword, String... values) {
        for (String value : values) {
            if (safe(value).toLowerCase(Locale.ROOT).contains(keyword)) {
                return true;
            }
        }

        return false;
    }

    private Comparator<ReviewDTOOne> reviewComparator(String sortDirection) {
        Comparator<ReviewDTOOne> comparator = Comparator
                .comparing(ReviewDTOOne::getPublishedDate, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(ReviewDTOOne::getId, Comparator.nullsLast(Comparator.naturalOrder()));

        return "asc".equals(sortDirection) ? comparator.reversed() : comparator;
    }

    private Sort reviewSort(String sortDirection) {
        return "asc".equals(sortDirection)
                ? Sort.by("publishedDate").descending().and(Sort.by("id").descending())
                : Sort.by("publishedDate").ascending().and(Sort.by("id").ascending());
    }

    private Sort badReviewTaskSort(String sortDirection) {
        return "asc".equals(sortDirection)
                ? Sort.by("scheduledDate").descending().and(Sort.by("id").descending())
                : Sort.by("scheduledDate").ascending().and(Sort.by("id").ascending());
    }

    private Sort recoveryTaskSort(String sortDirection) {
        return "asc".equals(sortDirection)
                ? Sort.by("scheduledDate").descending().and(Sort.by("id").descending())
                : Sort.by("scheduledDate").ascending().and(Sort.by("id").ascending());
    }

    private String normalizeSection(String section) {
        String normalized = section == null ? SECTION_NEW : section.toLowerCase(Locale.ROOT).trim();
        return switch (normalized) {
            case SECTION_CORRECT, SECTION_NAGUL, SECTION_RECOVERY, SECTION_PUBLISH, SECTION_BAD, SECTION_ALL -> normalized;
            default -> SECTION_NEW;
        };
    }

    private String normalizeSortDirection(String sortDirection) {
        return "asc".equalsIgnoreCase(sortDirection) ? "asc" : "desc";
    }

    private LocalDate nagulLookaheadDate() {
        return LocalDate.now().plusDays(nagulLookaheadDays());
    }

    private int nagulLookaheadDays() {
        return appSettingService.getInt(AppSettingService.NAGUL_LOOKAHEAD_DAYS, 60);
    }

    private String title(String section) {
        return switch (section) {
            case SECTION_CORRECT -> "Коррекция";
            case SECTION_NAGUL -> "Выгул";
            case SECTION_RECOVERY -> "Восстановление";
            case SECTION_PUBLISH -> "Публикация";
            case SECTION_BAD -> "Плохие";
            case SECTION_ALL -> "Все";
            default -> "Новые";
        };
    }

    private String requireStatus(StatusChangeRequest request) {
        if (request == null || request.status() == null || request.status().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Статус не указан");
        }
        return request.status().trim();
    }

    private boolean isClientWaitingStatus(String status) {
        return CLIENT_WAITING_ORDER_STATUSES.contains(status);
    }

    private String orderStatusTitle(Order order) {
        return order != null && order.getStatus() != null ? safe(order.getStatus().getTitle()) : "";
    }

    private Long requireReviewOrderId(Long orderId) {
        if (orderId == null || orderId <= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Заказ отзыва не указан");
        }

        return orderId;
    }

    private boolean hasRole(Authentication authentication, String role) {
        if (authentication == null) {
            return false;
        }

        String authority = role.startsWith("ROLE_") ? role : "ROLE_" + role;
        return authentication.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .anyMatch(authority::equals);
    }

    private LocalDate allowedBadTaskScheduledDate(Long taskId, LocalDate requestedDate, Authentication authentication) {
        if (canEditTaskSchedule(authentication)) {
            return requestedDate;
        }

        BadReviewTask task = badReviewTaskService.getTask(taskId);
        LocalDate currentDate = task == null ? null : task.getScheduledDate();
        requireWorkerScheduleUnchanged(requestedDate, currentDate);
        return currentDate;
    }

    private LocalDate allowedRecoveryTaskScheduledDate(Long taskId, LocalDate requestedDate, Authentication authentication) {
        if (canEditTaskSchedule(authentication)) {
            return requestedDate;
        }

        ReviewRecoveryTask task = reviewRecoveryTaskService.getTask(taskId);
        LocalDate currentDate = task == null ? null : task.getScheduledDate();
        requireWorkerScheduleUnchanged(requestedDate, currentDate);
        return requestedDate;
    }

    private void requireWorkerScheduleUnchanged(LocalDate requestedDate, LocalDate currentDate) {
        if (requestedDate != null && !Objects.equals(requestedDate, currentDate)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Плановую дату задачи может менять только менеджер, владелец или администратор");
        }
    }

    private boolean canEditTaskSchedule(Authentication authentication) {
        return hasRole(authentication, "ADMIN")
                || hasRole(authentication, "OWNER")
                || hasRole(authentication, "MANAGER");
    }

    private String primaryBoardRole(Authentication authentication) {
        if (hasRole(authentication, "ADMIN")) {
            return "ADMIN";
        }
        if (hasRole(authentication, "OWNER")) {
            return "OWNER";
        }
        if (hasRole(authentication, "MANAGER")) {
            return "MANAGER";
        }
        return "WORKER";
    }

    private String safe(String value) {
        return value == null ? "" : value;
    }

    private String firstNonBlank(String... values) {
        if (values == null) {
            return "";
        }
        for (String value : values) {
            if (value != null && !value.trim().isEmpty()) {
                return value.trim();
            }
        }
        return "";
    }

    private String normalizeReviewCopyField(ReviewCopyClickRequest request) {
        String field = request == null ? "" : safe(request.field()).trim().toLowerCase(Locale.ROOT);
        if (!REVIEW_CREDENTIAL_COPY_FIELDS.contains(field)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Кнопка для логирования не поддерживается");
        }
        return field;
    }

    private ReviewCopyClickRequest copyRequest(CredentialRevealRequest request) {
        return request == null
                ? new ReviewCopyClickRequest(null, null, null, null)
                : new ReviewCopyClickRequest(
                        request.field(),
                        request.sourcePage(),
                        request.sourceEntry(),
                        request.sourceSection()
                );
    }

    private ResponseEntity<CredentialRevealResponse> noStore(CredentialRevealResponse response) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .header(HttpHeaders.PRAGMA, "no-cache")
                .body(response);
    }

    private String copyFieldLabel(String field) {
        return "password".equals(field) ? "пароль" : "логин";
    }

    private String credentialCopyDetails(String field, Bot bot) {
        return "field=" + valueOrDash(field) + ";botId=" + valueOrDash(bot == null ? null : bot.getId()) + ";";
    }

    private String withSource(String details, WorkerActivitySourceRequest source) {
        return withSource(
                details,
                source == null ? null : source.sourcePage(),
                source == null ? null : source.sourceEntry(),
                source == null ? null : source.sourceSection()
        );
    }

    private String withSource(String details, ReviewCopyClickRequest source) {
        return withSource(
                details,
                source == null ? null : source.sourcePage(),
                source == null ? null : source.sourceEntry(),
                source == null ? null : source.sourceSection()
        );
    }

    private boolean isSourceSection(WorkerActivitySourceRequest source, String section) {
        return source != null
                && section != null
                && section.equalsIgnoreCase(safe(source.sourceSection()).trim());
    }

    private String withSource(String details, String sourcePage, String sourceEntry, String sourceSection) {
        StringBuilder result = new StringBuilder(details == null ? "" : details);
        appendDetail(result, "sourcePage", sourcePage);
        appendDetail(result, "sourceEntry", sourceEntry);
        appendDetail(result, "sourceSection", sourceSection);
        return result.toString();
    }

    private void appendDetail(StringBuilder result, String key, String value) {
        String cleanValue = safe(value).trim();
        if (cleanValue.isEmpty()) {
            return;
        }
        result.append(key).append("=").append(cleanValue).append(";");
    }

    private String botChangeDetails(Long oldBotId, Long newBotId) {
        return "oldBotId=" + valueOrDash(oldBotId)
                + ";newBotId=" + valueOrDash(newBotId)
                + ";botId=" + valueOrDash(newBotId)
                + ";";
    }

    private String botDetails(Bot bot) {
        return "botId=" + valueOrDash(bot == null ? null : bot.getId()) + ";";
    }

    private String principalName(Principal principal) {
        return principal == null ? "unknown" : safe(principal.getName());
    }

    private String dateValue(Object value) {
        return value == null ? "" : value.toString();
    }

    private <T> Page<T> emptyPage(int pageNumber, int pageSize) {
        return new PageImpl<>(List.of(), PageRequest.of(pageNumber, pageSize), 0);
    }

    private Page<ReviewDTOOne> pageReviews(
            List<ReviewDTOOne> reviews,
            int pageNumber,
            int pageSize,
            String sortDirection
    ) {
        int totalElements = reviews.size();
        int totalPages = (int) Math.ceil((double) totalElements / pageSize);
        int correctedPageNumber = Math.max(0, pageNumber);

        if (totalPages > 0 && correctedPageNumber >= totalPages) {
            correctedPageNumber = totalPages - 1;
        }

        int start = correctedPageNumber * pageSize;
        int end = Math.min(start + pageSize, totalElements);
        List<ReviewDTOOne> content = start >= totalElements ? List.of() : reviews.subList(start, end);
        Sort sort = reviewSort(sortDirection);

        return new PageImpl<>(content, PageRequest.of(correctedPageNumber, pageSize, sort), totalElements);
    }

    private <T> PageResponse<T> toPageResponse(Page<T> page) {
        return new PageResponse<>(
                page.getContent(),
                page.getNumber(),
                page.getSize(),
                page.getTotalElements(),
                page.getTotalPages(),
                page.isFirst(),
                page.isLast()
        );
    }

    private PageResponse<WorkerReviewResponse> toReviewPageResponse(
            Page<ReviewDTOOne> page
    ) {
        return new PageResponse<>(
                page.getContent().stream()
                        .map(this::toReviewResponse)
                        .toList(),
                page.getNumber(),
                page.getSize(),
                page.getTotalElements(),
                page.getTotalPages(),
                page.isFirst(),
                page.isLast()
        );
    }

    private PageResponse<WorkerReviewResponse> toBadTaskPageResponse(
            Page<BadReviewTask> page
    ) {
        return new PageResponse<>(
                page.getContent().stream()
                        .map(this::toBadTaskReviewResponse)
                        .toList(),
                page.getNumber(),
                page.getSize(),
                page.getTotalElements(),
                page.getTotalPages(),
                page.isFirst(),
                page.isLast()
        );
    }

    private PageResponse<WorkerReviewResponse> toRecoveryTaskPageResponse(
            Page<ReviewRecoveryTask> page
    ) {
        return new PageResponse<>(
                page.getContent().stream()
                        .map(this::toRecoveryTaskReviewResponse)
                        .toList(),
                page.getNumber(),
                page.getSize(),
                page.getTotalElements(),
                page.getTotalPages(),
                page.isFirst(),
                page.isLast()
        );
    }

    private PageResponse<WorkerReviewResponse> emptyReviewResponsePage(int pageNumber, int pageSize) {
        return new PageResponse<>(List.of(), pageNumber, pageSize, 0, 0, true, true);
    }

    private Long botId(Review review) {
        Bot bot = review != null ? review.getBot() : null;
        return bot != null ? bot.getId() : null;
    }

    private Long botId(BadReviewTask task) {
        Bot bot = task != null ? task.getBot() : null;
        return bot != null ? bot.getId() : null;
    }

    private Long botId(ReviewRecoveryTask task) {
        Bot bot = task != null ? task.getBot() : null;
        return bot != null ? bot.getId() : null;
    }

    private Long orderId(Review review) {
        Order order = review != null && review.getOrderDetails() != null
                ? review.getOrderDetails().getOrder()
                : null;
        return order != null ? order.getId() : null;
    }

    private Long orderId(BadReviewTask task) {
        Order order = task != null ? task.getOrder() : null;
        return order != null ? order.getId() : null;
    }

    private Long orderId(ReviewRecoveryTask task) {
        Order order = task != null ? task.getOrder() : null;
        return order != null ? order.getId() : task != null ? task.getArchiveOrderId() : null;
    }

    private Long reviewId(BadReviewTask task) {
        Review review = task != null ? task.getSourceReview() : null;
        return review != null ? review.getId() : null;
    }

    private Long reviewId(ReviewRecoveryTask task) {
        Review review = task != null ? task.getSourceReview() : null;
        return review != null ? review.getId() : task != null ? task.getArchiveReviewId() : null;
    }

    private String valueOrDash(Object value) {
        return value == null ? "-" : String.valueOf(value);
    }

    public record WorkerBoardResponse(
            String section,
            String title,
            PageResponse<OrderDTOList> orders,
            PageResponse<WorkerReviewResponse> reviews,
            List<BotResponse> bots,
            List<WorkerMetricResponse> metrics,
            List<String> promoTexts,
            WorkerPermissionsResponse permissions,
            List<WorkerOptionResponse> workerOptions,
            Long selectedWorkerId,
            boolean workerFilterAvailable,
            String message,
            boolean warning,
            WorkerCredentialPreparationResponse credentialPreparation,
            WorkerPublicationSessionService.SessionState publicationSession,
            DailyWorkProgressResponse dailyProgress,
            WorkerRiskAccessPolicy.Status accessRestriction
    ) {
    }

    public record PageResponse<T>(
            List<T> content,
            int number,
            int size,
            long totalElements,
            int totalPages,
            boolean first,
            boolean last
    ) {
    }

    public record WorkerMetricResponse(
            String label,
            int value,
            String icon,
            String tone,
            String section,
            int delta
    ) {
        public WorkerMetricResponse(
                String label,
                int value,
                String icon,
                String tone,
                String section
        ) {
            this(label, value, icon, tone, section, 0);
        }

        public WorkerMetricResponse withDelta(int delta) {
            return new WorkerMetricResponse(
                    label,
                    value,
                    icon,
                    tone,
                    section,
                    Math.max(0, delta)
            );
        }
    }

    public record WorkerPermissionsResponse(
            boolean canManageOrderStatuses,
            boolean canManageClientWaiting,
            boolean canSeePhoneAndPayment,
            boolean canManageBots,
            boolean canAddBot,
            boolean canSeeMoney,
            boolean canWorkReviews,
            boolean canEditNotes
    ) {
    }

    private record WorkerSelection(
            List<WorkerOptionResponse> options,
            Worker selectedWorker,
            boolean available
    ) {
    }

    public record WorkerOptionResponse(
            Long id,
            String label
    ) {
    }

    public record BotResponse(
            Long id,
            boolean loginPresent,
            boolean passwordPresent,
            String fio,
            String city,
            int counter,
            String workerFio,
            String status,
            boolean active
    ) {
    }

    public record WorkerReviewResponse(
            Long id,
            Long companyId,
            UUID orderDetailsId,
            Long orderId,
            String orderStatus,
            String text,
            String answer,
            String category,
            String subCategory,
            Long botId,
            String botFio,
            boolean botLoginPresent,
            boolean botPasswordPresent,
            int botCounter,
            String companyTitle,
            String commentCompany,
            String orderComments,
            String filialCity,
            String filialTitle,
            String filialUrl,
            Long productId,
            String productTitle,
            boolean productPhoto,
            String workerFio,
            String created,
            String changed,
            String publishedDate,
            boolean publish,
            boolean vigul,
            String comment,
            BigDecimal price,
            String url,
            String urlPhoto,
            boolean badTask,
            Long badTaskId,
            Long sourceReviewId,
            Integer originalRating,
            Integer targetRating,
            String badTaskStatus,
            BigDecimal badTaskPrice,
            String badTaskScheduledDate,
            String badTaskCompletedDate,
            String badTaskComment,
            boolean recoveryTask,
            Long recoveryTaskId,
            String recoveryTaskStatus,
            String recoveryTaskScheduledDate,
            String recoveryTaskCompletedDate,
            Long taskWorkerId
    ) {
    }

    public record StatusChangeRequest(String status) {
    }

    public record ClientWaitingRequest(Boolean waitingForClient) {
    }

    public record WorkerAssignmentRequest(Long workerId) {
    }

    public record WorkerActivitySourceRequest(String sourcePage, String sourceEntry, String sourceSection) {
    }

    public record ReviewCopyClickRequest(String field, String sourcePage, String sourceEntry, String sourceSection) {
        public ReviewCopyClickRequest(String field) {
            this(field, null, null, null);
        }
    }

    public record OrderNoteUpdateRequest(String orderComments) {
    }

    public record CompanyNoteUpdateRequest(String companyComments) {
    }

    public record ReviewTextUpdateRequest(
            Long orderId,
            String text,
            String sourcePage,
            String sourceEntry,
            String sourceSection
    ) {
        public ReviewTextUpdateRequest(Long orderId, String text) {
            this(orderId, text, null, null, null);
        }
    }

    public record ReviewBotNameUpdateRequest(String botName) {
    }

    public record BadTaskUpdateRequest(String taskText, LocalDate scheduledDate) {
    }

    public record RecoveryTaskUpdateRequest(String recoveryText, String recoveryAnswer, LocalDate scheduledDate) {
    }

    public record ReviewAnswerUpdateRequest(
            Long orderId,
            String answer,
            String sourcePage,
            String sourceEntry,
            String sourceSection
    ) {
        public ReviewAnswerUpdateRequest(Long orderId, String answer) {
            this(orderId, answer, null, null, null);
        }
    }

    private void enforceWorkerWaitingReviewTransition(
            Order order,
            String status,
            Principal principal,
            Authentication authentication
    ) {
        if (hasRole(authentication, "ADMIN") || hasRole(authentication, "OWNER")) {
            return;
        }

        Worker currentWorker = resolveWorker(principal);
        Long currentWorkerId = currentWorker.getId();
        Long assignedWorkerId = order != null && order.getWorker() != null ? order.getWorker().getId() : null;
        boolean allowed = "В проверку".equals(status)
                && order != null
                && order.isWaitingForClient()
                && currentWorkerId != null
                && currentWorkerId.equals(assignedWorkerId);
        if (!allowed) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "Специалист может отправить на проверку только свой заказ, ожидающий клиента"
            );
        }
    }

    public record ReviewNoteUpdateRequest(
            Long orderId,
            String comment,
            String sourcePage,
            String sourceEntry,
            String sourceSection
    ) {
        public ReviewNoteUpdateRequest(Long orderId, String comment) {
            this(orderId, comment, null, null, null);
        }
    }

    public record WorkerActionResponse(boolean success, String message) {
    }

    public record BotChangeResponse(Long oldBotId, Long newBotId) {
    }

    public record BotDeactivateResponse(Long blockedBotId, Long newBotId, boolean replacementFound) {
    }

    private record WorkerFlowRedirect(String section, String message) {
    }
}
