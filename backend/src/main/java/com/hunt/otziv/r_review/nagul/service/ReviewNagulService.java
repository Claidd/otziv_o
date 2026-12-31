package com.hunt.otziv.r_review.nagul.service;

import com.hunt.otziv.common.StaffCalendar;
import com.hunt.otziv.r_review.model.Review;
import com.hunt.otziv.r_review.repository.ReviewRepository;
import com.hunt.otziv.config.settings.service.AppSettingService;
import com.hunt.otziv.p_products.worker_access.service.WorkerAssignmentMutationGuardService;
import com.hunt.otziv.u_users.model.Role;
import com.hunt.otziv.u_users.model.User;
import com.hunt.otziv.u_users.model.Worker;
import com.hunt.otziv.u_users.service.UserService;
import com.hunt.otziv.u_users.service.WorkerService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.security.Principal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class ReviewNagulService {

    private final ReviewRepository reviewRepository;
    private final UserService userService;
    private final WorkerService workerService;
    private final ReviewNagulPolicy reviewNagulPolicy;
    private final AppSettingService appSettingService;
    private final WorkerAssignmentMutationGuardService assignmentMutationGuardService;

    @Value("${app.nagul.cooldown:60}")
    private int defaultNagulCooldownMinutes;

    @Value("${app.nagul.lookahead-days:60}")
    private int defaultNagulLookaheadDays;

    public boolean hasActiveNagulReviews(Principal principal) {
        if (principal == null) {
            return false;
        }

        User user = userService.findByUserName(principal.getName()).orElse(null);
        if (user == null) {
            return false;
        }

        Worker worker = workerService.getWorkerByUserId(user.getId());
        if (worker == null) {
            return false;
        }

        LocalDate today = LocalDate.now();
        return reviewRepository.existsActiveNagulReviews(worker, today.plusDays(nagulLookaheadDays()));
    }

    @Transactional
    public void changeNagulReview(Long reviewId) {
        Review review = reviewRepository.findById(reviewId).orElse(null);
        if (review == null) {
            return;
        }
        requireAvailable(review);
        review.setVigul(true);
        reviewRepository.save(review);
    }

    @Transactional
    public void performNagulWithExceptions(Long reviewId, String username) {
        assignmentMutationGuardService.assertReview(reviewId);
        performNagulInternal(reviewId, username);
    }

    @Transactional
    public void performNagulWithExceptions(Long reviewId, String username, Authentication authentication) {
        assignmentMutationGuardService.assertReview(reviewId, authentication);
        if (authentication == null || !java.util.Objects.equals(authentication.getName(), username)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Пользователь действия не совпадает с авторизацией");
        }
        performNagulInternal(reviewId, username);
    }

    private void performNagulInternal(Long reviewId, String username) {
        User currentUser = userService.findByUserName(username)
                .orElseThrow(() -> new RuntimeException("Пользователь не найден"));

        List<String> roles = currentUser.getRoles().stream()
                .map(Role::getName)
                .collect(Collectors.toList());

        boolean isWorker = roles.contains("ROLE_WORKER");
        Worker worker = null;

        if (isWorker) {
            worker = workerService.getWorkerByUserId(currentUser.getId());

            if (worker == null) {
                throw new RuntimeException("Ошибка: не найдена информация о работнике");
            }

            reviewNagulPolicy.validateWorkerCooldown(worker, nagulCooldownMinutes());
        }

        Review review = reviewRepository.findById(reviewId)
                .orElseThrow(() -> new RuntimeException("Отзыв не найден"));

        requireAvailable(review);
        reviewNagulPolicy.validateBotName(review);

        if (isWorker && worker != null) {
            // Conditional UPDATE instead of read-check-save: two simultaneous nagul requests can
            // no longer both pass the cooldown, and the rest of the worker row is not rewritten.
            if (!workerService.claimNagulSlot(worker.getId(), nagulCooldownMinutes())) {
                reviewNagulPolicy.validateWorkerCooldown(workerService.getWorkerByUserId(currentUser.getId()), nagulCooldownMinutes());
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Нагул уже выполнен только что. Подождите и повторите.");
            }
        }

        review.setVigul(true);
        reviewRepository.save(review);
    }

    private static void requireAvailable(Review review) {
        LocalDate today = LocalDate.now(java.time.ZoneId.of("Asia/Irkutsk"));
        if (StaffCalendar.isDayOff(today) || (review.getWalkAvailableFrom() != null
                && today.isBefore(review.getWalkAvailableFrom()))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Дата выгула ещё не наступила");
        }
    }

    private int nagulCooldownMinutes() {
        return appSettingService.getInt(AppSettingService.NAGUL_COOLDOWN_MINUTES, defaultNagulCooldownMinutes);
    }

    private int nagulLookaheadDays() {
        return appSettingService.getInt(AppSettingService.NAGUL_LOOKAHEAD_DAYS, defaultNagulLookaheadDays);
    }
}
