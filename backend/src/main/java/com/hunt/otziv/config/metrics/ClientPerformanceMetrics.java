package com.hunt.otziv.config.metrics;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.config.MeterFilter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.util.Locale;

import static org.springframework.http.HttpStatus.BAD_REQUEST;

@Component
public class ClientPerformanceMetrics {

    static final String EVENT_COUNTER = "otziv.client.navigation.events";
    static final int MAXIMUM_SERIES = ClientPerformanceRequest.RouteTemplate.values().length
            * ClientPerformanceRequest.NavigationType.values().length
            * ClientPerformanceRequest.DurationBucket.values().length
            * ClientPerformanceRequest.Platform.values().length;

    private final MeterRegistry meterRegistry;
    private final String expectedRevision;
    private final String revisionTag;

    public ClientPerformanceMetrics(
            MeterRegistry meterRegistry,
            @Value("${OTZIV_GIT_REVISION:unknown}") String expectedRevision
    ) {
        this.meterRegistry = meterRegistry;
        this.expectedRevision = normalizeRevision(expectedRevision);
        this.revisionTag = "unknown".equals(this.expectedRevision)
                ? "unknown"
                : this.expectedRevision.substring(0, Math.min(12, this.expectedRevision.length()));
        installCardinalityCeilings(meterRegistry);
    }

    public void record(ClientPerformanceRequest request) {
        String buildTag = validatedBuildTag(request.buildSha());
        String route = request.routeTemplate().value();
        String navigation = request.navigationType().value();
        String platform = request.platform().value();

        Counter.builder(EVENT_COUNTER)
                .description("Accepted client navigation events in allowlisted coarse duration buckets")
                .tags(
                        "route", route,
                        "navigation", navigation,
                        "duration_bucket", request.durationBucket().value(),
                        "build", buildTag,
                        "platform", platform
                )
                .register(meterRegistry)
                .increment();
    }

    private String validatedBuildTag(String candidate) {
        String normalized = normalizeRevision(candidate);
        if ("unknown".equals(expectedRevision) && "unknown".equals(normalized)) {
            return "unknown";
        }
        if ("unknown".equals(expectedRevision) || !expectedRevision.equals(normalized)) {
            throw new ResponseStatusException(BAD_REQUEST, "Unsupported build SHA");
        }
        return revisionTag;
    }

    private static String normalizeRevision(String value) {
        if (value == null || value.isBlank()) {
            return "unknown";
        }
        return value.trim().toLowerCase(Locale.ROOT);
    }

    private static void installCardinalityCeilings(MeterRegistry registry) {
        registry.config()
                .meterFilter(maxTags("route", ClientPerformanceRequest.RouteTemplate.values().length))
                .meterFilter(maxTags("navigation", ClientPerformanceRequest.NavigationType.values().length))
                .meterFilter(maxTags("duration_bucket", ClientPerformanceRequest.DurationBucket.values().length))
                .meterFilter(maxTags("platform", ClientPerformanceRequest.Platform.values().length))
                // One process accepts exactly its own baked revision.
                .meterFilter(maxTags("build", 1));
    }

    private static MeterFilter maxTags(String tag, int maximum) {
        return MeterFilter.maximumAllowableTags(EVENT_COUNTER, tag, maximum, MeterFilter.deny());
    }
}
