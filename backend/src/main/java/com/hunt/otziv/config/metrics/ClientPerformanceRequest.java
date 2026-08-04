package com.hunt.otziv.config.metrics;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonValue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.Arrays;

/**
 * Deliberately coarse, allowlisted RUM payload. It cannot carry URLs, query
 * strings, identifiers, user-agent strings, IP addresses or exact timings.
 */
public final class ClientPerformanceRequest {

    @NotNull
    private final RouteTemplate routeTemplate;

    @NotNull
    private final NavigationType navigationType;

    @NotNull
    private final DurationBucket durationBucket;

    @NotBlank
    @Size(min = 7, max = 40)
    @Pattern(regexp = "^(?:unknown|[0-9a-f]{40})$")
    private final String buildSha;

    @NotNull
    private final Platform platform;

    @JsonCreator
    public ClientPerformanceRequest(
            @JsonProperty("routeTemplate") RouteTemplate routeTemplate,
            @JsonProperty("navigationType") NavigationType navigationType,
            @JsonProperty("durationBucket") DurationBucket durationBucket,
            @JsonProperty("buildSha") String buildSha,
            @JsonProperty("platform") Platform platform
    ) {
        this.routeTemplate = routeTemplate;
        this.navigationType = navigationType;
        this.durationBucket = durationBucket;
        this.buildSha = buildSha;
        this.platform = platform;
    }

    @JsonAnySetter
    public void rejectUnknownField(String ignoredName, Object ignoredValue) {
        throw new IllegalArgumentException("Unsupported client-performance field");
    }

    public RouteTemplate routeTemplate() {
        return routeTemplate;
    }

    public NavigationType navigationType() {
        return navigationType;
    }

    public DurationBucket durationBucket() {
        return durationBucket;
    }

    public String buildSha() {
        return buildSha;
    }

    public Platform platform() {
        return platform;
    }

    public enum RouteTemplate {
        HOME("/"),
        SERVICES("/services"),
        PRICES("/prices"),
        PAYMENT("/payment"),
        REFUND("/refund"),
        OFFER("/offer"),
        PRIVACY("/privacy"),
        CONTACTS("/contacts"),
        RECEIPT_CONSENT("/receipt-consent"),
        PAY_SUCCESS("/pay/success"),
        PAY_FAIL("/pay/fail"),
        PAY_GROUP("/pay/group/{token}"),
        PAY_TOKEN("/pay/{token}"),
        REGISTER_CLIENT("/register-client"),
        REGISTER_PERFORMER("/register-performer"),
        AUTH_RESTART("/auth/restart"),
        LEADS("/leads"),
        OPERATOR("/operator"),
        ORDER_DETAILS("/orders/{companyId}/{orderId}"),
        COMPANIES("/companies"),
        ORDERS("/orders"),
        MANAGER("/manager"),
        MANAGER_ARCHIVE("/manager/archive"),
        MANAGER_COMMON_BILLING("/manager/common-billing"),
        MANAGER_ORDER_DETAILS("/manager/orders/{companyId}/{orderId}"),
        WORKER_RISK("/worker/risk"),
        MANAGER_WORKER_RISK("/manager/worker-risk"),
        WORKER("/worker"),
        PERFORMER("/performer"),
        TRAINING("/training"),
        ADMIN_TEAM("/admin/team"),
        ADMIN_SCORE("/admin/score"),
        CABINET_WHATSAPP("/cabinet/whatsapp"),
        CABINET_MANAGER_CONTROL("/cabinet/manager-control"),
        ADMIN_ANALYSE("/admin/analyse"),
        ADMIN_ARCHIVE("/admin/archive"),
        ADMIN_MANAGER_DETAILS("/admin/manager-control/{managerId}"),
        ADMIN_MANAGER_CONTROL("/admin/manager-control"),
        ADMIN_NOTIFICATION_MEDIA("/admin/notification-media"),
        ADMIN_PERFORMERS("/admin/performers"),
        MANAGER_CONTROL("/manager/control"),
        ADMIN_TBANK_PAYMENTS("/admin/tbank-payments"),
        ADMIN_COMMON_BILLING("/admin/common-billing"),
        ADMIN_REPUTATION_AI("/admin/reputation-ai"),
        ADMIN_USER_INFO("/admin/user-info/{userId}"),
        REVIEW_EDIT("/review/editReviews/{orderDetailId}"),
        REVIEW_CAPABILITY("/review/c"),
        ADMIN_CITIES("/admin/cities"),
        ADMIN_ACCOUNT_BROWSER("/admin/dictionaries/accounts/{botId}/browser"),
        ADMIN_PHONES("/admin/dictionaries/phones"),
        ADMIN_DICTIONARIES("/admin/dictionaries"),
        ADMIN_MOBILE_UPDATE("/admin/mobile-update"),
        ADMIN_WORKLOAD_MONITOR("/admin/workload-monitor"),
        ADMIN_USERS("/admin/users"),
        ADMIN_USER_NEW("/admin/users/new"),
        NOT_FOUND("/not-found");

        private final String value;

        RouteTemplate(String value) {
            this.value = value;
        }

        @JsonValue
        public String value() {
            return value;
        }

        @JsonCreator
        public static RouteTemplate fromJson(String value) {
            return Arrays.stream(values())
                    .filter(candidate -> candidate.value.equals(value))
                    .findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("Unsupported route template"));
        }
    }

    public enum NavigationType {
        NAVIGATE("navigate"),
        RELOAD("reload"),
        BACK_FORWARD("back_forward"),
        PRERENDER("prerender"),
        ROUTE_CHANGE("route_change");

        private final String value;

        NavigationType(String value) {
            this.value = value;
        }

        @JsonValue
        public String value() {
            return value;
        }

        @JsonCreator
        public static NavigationType fromJson(String value) {
            return Arrays.stream(values())
                    .filter(candidate -> candidate.value.equals(value))
                    .findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("Unsupported navigation type"));
        }
    }

    public enum DurationBucket {
        LT_60_MS("lt_60_ms"),
        MS_60_80("60_80_ms"),
        MS_80_150("80_150_ms"),
        MS_150_250("150_250_ms"),
        MS_250_500("250_500_ms"),
        MS_500_1000("500_1000_ms"),
        MS_1000_2000("1000_2000_ms"),
        GTE_2000_MS("gte_2000_ms");

        private final String value;

        DurationBucket(String value) {
            this.value = value;
        }

        @JsonValue
        public String value() {
            return value;
        }

        @JsonCreator
        public static DurationBucket fromJson(String value) {
            return Arrays.stream(values())
                    .filter(candidate -> candidate.value.equals(value))
                    .findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("Unsupported duration bucket"));
        }
    }

    public enum Platform {
        WEB("web"),
        ANDROID("android");

        private final String value;

        Platform(String value) {
            this.value = value;
        }

        @JsonValue
        public String value() {
            return value;
        }

        @JsonCreator
        public static Platform fromJson(String value) {
            return Arrays.stream(values())
                    .filter(candidate -> candidate.value.equals(value))
                    .findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("Unsupported platform"));
        }
    }
}
