package com.hunt.otziv.config.metrics;

import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import static org.springframework.http.MediaType.APPLICATION_JSON_VALUE;
import static org.springframework.http.HttpStatus.NOT_FOUND;
import org.springframework.web.server.ResponseStatusException;

@RestController
public class ClientPerformanceController {

    private final ClientPerformanceMetrics metrics;
    private final boolean enabled;

    public ClientPerformanceController(
            ClientPerformanceMetrics metrics,
            @Value("${client-performance.enabled:false}") boolean enabled
    ) {
        this.metrics = metrics;
        this.enabled = enabled;
    }

    @PostMapping(value = "/api/client-performance", consumes = APPLICATION_JSON_VALUE)
    public ResponseEntity<Void> record(@Valid @RequestBody ClientPerformanceRequest request) {
        if (!enabled) {
            // Keep the anonymous endpoint indistinguishable from an absent route
            // until both the server flag and a sampled, revision-pinned client build
            // have been deliberately rolled out.
            throw new ResponseStatusException(NOT_FOUND);
        }
        metrics.record(request);
        return ResponseEntity.noContent()
                .cacheControl(CacheControl.noStore())
                .build();
    }
}
