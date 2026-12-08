package com.hunt.otziv.payments.controller;

import com.hunt.otziv.payments.config.TbankPaymentProperties;
import com.hunt.otziv.payments.dto.PublicPaymentInitRequest;
import com.hunt.otziv.payments.dto.PublicPaymentInitResponse;
import com.hunt.otziv.payments.dto.PublicPaymentLinkResponse;
import com.hunt.otziv.payments.dto.PublicSbpBankResponse;
import com.hunt.otziv.payments.dto.TbankPaymentProfile;
import com.hunt.otziv.payments.dto.TbankPaymentStatusResponse;
import com.hunt.otziv.payments.model.PaymentLink;
import com.hunt.otziv.payments.model.TbankRuntimeMode;
import com.hunt.otziv.payments.service.PaymentLinkService;
import com.hunt.otziv.payments.service.PaymentProfileService;
import com.hunt.otziv.payments.service.TbankRuntimeSettingsService;
import com.hunt.otziv.webhook.security.WebhookClientIpResolver;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequiredArgsConstructor
public class PublicPaymentController {

    private final PaymentLinkService paymentLinkService;
    private final TbankPaymentProperties properties;
    private final TbankRuntimeSettingsService runtimeSettingsService;
    private final PaymentProfileService paymentProfileService;
    private final WebhookClientIpResolver clientIpResolver;

    @GetMapping("/api/payments/public/tbank-status")
    public ResponseEntity<Void> retiredPublicTbankStatus() {
        return ResponseEntity.notFound().build();
    }

    @PreAuthorize("hasAnyRole('ADMIN', 'OWNER')")
    @GetMapping("/api/admin/payments/tbank-status")
    public TbankPaymentStatusResponse tbankStatus() {
        TbankRuntimeSettingsResponseSafe settings = settings();
        return new TbankPaymentStatusResponse(
                settings.tbankEnabled(),
                settings.paymentLinksEnabled(),
                settings.managerUiEnabled(),
                settings.applyConfirmedPayments(),
                activeProfile().hasCredentials(),
                settings.runtimeMode().isTest(),
                settings.runtimeMode().name(),
                properties.getBaseUrl(),
                properties.getPublicBaseUrl(),
                properties.notificationUrl(),
                properties.successUrl(),
                properties.failUrl()
        );
    }

    @GetMapping("/api/payments/public/{token}")
    public ResponseEntity<PublicPaymentLinkResponse> paymentLink(
            @PathVariable String token,
            @RequestParam(defaultValue = "false") boolean snapshot
    ) {
        return noStore(snapshot ? paymentLinkService.publicLinkSnapshot(token) : paymentLinkService.publicLink(token));
    }

    @GetMapping("/api/payments/public/{token}/sbp/banks")
    public List<PublicSbpBankResponse> sbpBanks(
            @PathVariable String token,
            HttpServletRequest servletRequest
    ) {
        return paymentLinkService.publicSbpBanks(
                token,
                clientDeviceType(servletRequest),
                clientOs(servletRequest)
        );
    }

    @PostMapping("/api/payments/public/{token}/init")
    public PublicPaymentInitResponse initPayment(
            @PathVariable String token,
            @Valid @RequestBody PublicPaymentInitRequest request,
            HttpServletRequest servletRequest
    ) {
        return paymentLinkService.init(
                token,
                request.email(),
                Boolean.TRUE.equals(request.offerConsent()),
                Boolean.TRUE.equals(request.privacyConsent()),
                Boolean.TRUE.equals(request.receiptConsent()),
                clientIp(servletRequest),
                userAgent(servletRequest)
        );
    }

    @PostMapping("/api/payments/public/{token}/sbp")
    public PublicPaymentInitResponse initSbpPayment(
            @PathVariable String token,
            @Valid @RequestBody PublicPaymentInitRequest request,
            HttpServletRequest servletRequest
    ) {
        return paymentLinkService.initSbp(
                token,
                request.email(),
                Boolean.TRUE.equals(request.offerConsent()),
                Boolean.TRUE.equals(request.privacyConsent()),
                Boolean.TRUE.equals(request.receiptConsent()),
                request.sbpBankId(),
                clientIp(servletRequest),
                userAgent(servletRequest)
        );
    }

    @PostMapping("/api/payments/public/{token}/manual-paid")
    public ResponseEntity<PublicPaymentLinkResponse> reportManualPayment(@PathVariable String token) {
        throw new ResponseStatusException(HttpStatus.GONE,
                "Отметка клиента об оплате отключена. Отправьте чек менеджеру для проверки поступления.");
    }

    private <T> ResponseEntity<T> noStore(T body) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .header(HttpHeaders.PRAGMA, "no-cache")
                .body(body);
    }

    private TbankRuntimeSettingsResponseSafe settings() {
        TbankRuntimeMode runtimeMode = runtimeSettingsService.runtimeMode();
        return new TbankRuntimeSettingsResponseSafe(
                runtimeMode,
                runtimeSettingsService.isTbankEnabled(),
                runtimeSettingsService.isPaymentLinksEnabled(),
                runtimeSettingsService.isManagerUiEnabled(),
                runtimeSettingsService.isApplyConfirmedPayments()
        );
    }

    private TbankPaymentProfile activeProfile() {
        try {
            return paymentProfileService.toRuntime(paymentProfileService.defaultEntityProfile());
        } catch (RuntimeException ignored) {
            return properties.defaultProfile(runtimeSettingsService.runtimeMode());
        }
    }

    private String clientIp(HttpServletRequest request) {
        return clientIpResolver.resolve(request);
    }

    private String userAgent(HttpServletRequest request) {
        String value = request.getHeader("User-Agent");
        return value == null ? "" : value.trim();
    }

    private String clientDeviceType(HttpServletRequest request) {
        String value = userAgent(request).toLowerCase();
        return value.contains("mobile")
                || value.contains("android")
                || value.contains("iphone")
                || value.contains("ipad")
                ? "mobile"
                : "desktop";
    }

    private String clientOs(HttpServletRequest request) {
        String value = userAgent(request).toLowerCase();
        if (value.contains("android")) {
            return "Android";
        }
        if (value.contains("iphone") || value.contains("ipad") || value.contains("ios")) {
            return "iOS";
        }
        if (value.contains("windows")) {
            return "Windows";
        }
        if (value.contains("mac os")) {
            return "macOS";
        }
        if (value.contains("linux")) {
            return "Linux";
        }
        return "";
    }

    private record TbankRuntimeSettingsResponseSafe(
            TbankRuntimeMode runtimeMode,
            boolean tbankEnabled,
            boolean paymentLinksEnabled,
            boolean managerUiEnabled,
            boolean applyConfirmedPayments
    ) {
    }
}
