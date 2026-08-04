package com.hunt.otziv.config.metrics;

import com.hunt.otziv.config.api.ApiExceptionHandler;
import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ClientPerformanceControllerTest {

    private static final String SERVER_REVISION = "0123456789abcdef0123456789abcdef01234567";
    private static final String VALID_PAYLOAD = """
            {
              "routeTemplate": "/manager/orders/{companyId}/{orderId}",
              "navigationType": "route_change",
              "durationBucket": "60_80_ms",
              "buildSha": "0123456789abcdef0123456789abcdef01234567",
              "platform": "web"
            }
            """;

    private SimpleMeterRegistry registry;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        registry = new SimpleMeterRegistry();
        ClientPerformanceMetrics metrics = new ClientPerformanceMetrics(registry, SERVER_REVISION);
        LocalValidatorFactoryBean validator = new LocalValidatorFactoryBean();
        validator.afterPropertiesSet();
        mockMvc = MockMvcBuilders.standaloneSetup(new ClientPerformanceController(metrics, true))
                .setControllerAdvice(new ApiExceptionHandler())
                .setValidator(validator)
                .build();
    }

    @Test
    void acceptsOnlyCoarseAllowlistedDataAndRecordsBoundedMetrics() throws Exception {
        mockMvc.perform(post("/api/client-performance")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(VALID_PAYLOAD))
                .andExpect(status().isNoContent())
                .andExpect(header().string("Cache-Control", "no-store"));

        assertThat(registry.get(ClientPerformanceMetrics.EVENT_COUNTER)
                .tags(
                        "route", "/manager/orders/{companyId}/{orderId}",
                        "navigation", "route_change",
                        "duration_bucket", "60_80_ms",
                        "build", "0123456789ab",
                        "platform", "web"
                )
                .counter()
                .count()).isEqualTo(1.0);
        Set<String> allowedTagKeys = Set.of(
                "route", "navigation", "duration_bucket", "build", "platform",
                "le"
        );
        for (Meter meter : registry.getMeters()) {
            meter.getId().getTags().forEach(tag -> {
                assertThat(allowedTagKeys).contains(tag.getKey());
                assertThat(tag.getValue()).doesNotContain("?", "https://", "0123456/42");
            });
        }
    }

    @Test
    void rejectsUrlsConcreteIdentifiersAndUnknownPayloadFields() throws Exception {
        String payload = """
                {
                  "routeTemplate": "/orders/123/456?tab=client",
                  "navigationType": "navigate",
                  "durationBucket": "80_150_ms",
                  "buildSha": "0123456",
                  "platform": "web",
                  "url": "https://o-ogo.ru/orders/123/456?tab=client",
                  "userId": 42,
                  "userAgent": "browser fingerprint"
                }
                """;

        mockMvc.perform(post("/api/client-performance")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isBadRequest());

        assertThat(registry.getMeters()).isEmpty();
    }

    @Test
    void rejectsUnknownEnumsMissingFieldsAndNonCurrentBuilds() throws Exception {
        String unknownValues = VALID_PAYLOAD
                .replace("route_change", "history_with_user_id")
                .replace(SERVER_REVISION, "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa");
        mockMvc.perform(post("/api/client-performance")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(unknownValues))
                .andExpect(status().isBadRequest());

        String missingPlatform = """
                {
                  "routeTemplate": "/manager/orders/{companyId}/{orderId}",
                  "navigationType": "route_change",
                  "durationBucket": "60_80_ms",
                  "buildSha": "0123456789abcdef0123456789abcdef01234567"
                }
                """;
        mockMvc.perform(post("/api/client-performance")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(missingPlatform))
                .andExpect(status().isBadRequest());

        String staleBuild = VALID_PAYLOAD.replace(
                SERVER_REVISION,
                "abcdef0123456789abcdef0123456789abcdef01"
        );
        mockMvc.perform(post("/api/client-performance")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(staleBuild))
                .andExpect(status().isBadRequest());

        mockMvc.perform(post("/api/client-performance")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(VALID_PAYLOAD.replace(SERVER_REVISION, "unknown")))
                .andExpect(status().isBadRequest());

        mockMvc.perform(post("/api/client-performance")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(VALID_PAYLOAD.replace(SERVER_REVISION, "0123456")))
                .andExpect(status().isBadRequest());

        assertThat(registry.getMeters()).isEmpty();
    }

    @Test
    void rejectsNonJsonBodies() throws Exception {
        mockMvc.perform(post("/api/client-performance")
                        .contentType(MediaType.TEXT_PLAIN)
                        .content(VALID_PAYLOAD))
                .andExpect(status().isUnsupportedMediaType());
    }

    @Test
    void remainsAbsentUntilServerSideFeatureFlagIsEnabled() throws Exception {
        ClientPerformanceMetrics metrics = new ClientPerformanceMetrics(registry, SERVER_REVISION);
        MockMvc disabled = MockMvcBuilders.standaloneSetup(new ClientPerformanceController(metrics, false))
                .setControllerAdvice(new ApiExceptionHandler())
                .build();

        disabled.perform(post("/api/client-performance")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(VALID_PAYLOAD))
                .andExpect(status().isNotFound());

        assertThat(registry.getMeters()).isEmpty();
    }

    @Test
    void enforcesFixedSeriesCeilingAndRejectsExtraRouteTags() {
        ClientPerformanceMetrics metrics = new ClientPerformanceMetrics(registry, SERVER_REVISION);
        for (ClientPerformanceRequest.RouteTemplate route : ClientPerformanceRequest.RouteTemplate.values()) {
            for (ClientPerformanceRequest.NavigationType navigation : ClientPerformanceRequest.NavigationType.values()) {
                for (ClientPerformanceRequest.DurationBucket duration : ClientPerformanceRequest.DurationBucket.values()) {
                    for (ClientPerformanceRequest.Platform platform : ClientPerformanceRequest.Platform.values()) {
                        metrics.record(new ClientPerformanceRequest(
                                route,
                                navigation,
                                duration,
                                SERVER_REVISION,
                                platform
                        ));
                    }
                }
            }
        }

        assertThat(ClientPerformanceMetrics.MAXIMUM_SERIES).isLessThanOrEqualTo(5_000);
        assertThat(registry.getMeters()).hasSize(ClientPerformanceMetrics.MAXIMUM_SERIES);

        io.micrometer.core.instrument.Counter.builder(ClientPerformanceMetrics.EVENT_COUNTER)
                .tags(
                        "route", "/rogue/{identifier}",
                        "navigation", "route_change",
                        "duration_bucket", "lt_60_ms",
                        "build", "0123456789ab",
                        "platform", "web"
                )
                .register(registry)
                .increment();

        assertThat(registry.getMeters()).hasSize(ClientPerformanceMetrics.MAXIMUM_SERIES);
    }
}
