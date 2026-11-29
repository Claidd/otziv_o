package com.hunt.otziv.u_users.service;

import com.hunt.otziv.u_users.keycloak.client.KeycloakAdminClient;
import com.hunt.otziv.u_users.keycloak.client.KeycloakAdminClient.CredentialView;
import com.hunt.otziv.u_users.repository.PasskeyOfferRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Objects;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class PersonalPasskeyService {
    private static final String PASSKEY = "webauthn-passwordless";
    private static final Duration MAX_AUTH_AGE = Duration.ofMinutes(5);
    private static final State UNAVAILABLE = new State(false, false, List.of());
    private final PasskeyOfferRepository offers;
    private final KeycloakAdminClient keycloak;
    private final Clock clock;

    @Autowired
    public PersonalPasskeyService(PasskeyOfferRepository offers, KeycloakAdminClient keycloak) {
        this(offers, keycloak, Clock.system(ZoneId.of("Asia/Irkutsk")));
    }

    PersonalPasskeyService(PasskeyOfferRepository offers, KeycloakAdminClient keycloak, Clock clock) {
        this.offers = offers;
        this.keycloak = keycloak;
        this.clock = clock;
    }

    public record Key(String id, String label) {}
    public record State(boolean available, boolean offerDue, List<Key> keys) {}

    public State state(Jwt jwt) {
        if (!ready(jwt)) return UNAVAILABLE;
        var account = offers.activeAccount(jwt.getSubject());
        if (account.isEmpty()) return UNAVAILABLE;
        var credentials = keycloak.credentials(jwt.getSubject());
        if (!hasPassword(credentials)) return UNAVAILABLE;
        var keys = credentials.stream()
                .filter(item -> PASSKEY.equals(item.type()) && item.id() != null && !item.id().isBlank())
                .map(item -> new Key(item.id(), item.userLabel() == null || item.userLabel().isBlank()
                        ? "Ключ входа" : item.userLabel()))
                .toList();
        LocalDate dismissedMonth = account.get().dismissedMonth();
        return new State(true, keys.isEmpty() && (dismissedMonth == null || dismissedMonth.isBefore(month())), keys);
    }

    public void dismiss(Jwt jwt) {
        String subject = requireAccount(jwt);
        offers.dismiss(subject, month());
    }

    public void delete(Jwt jwt, String id) {
        String subject = requireAccount(jwt);
        requireRecentAuthentication(jwt);
        var authority = keycloak.introspectAccessToken(jwt.getTokenValue());
        String sid = jwt.getClaimAsString("sid");
        if (authority == null || !(authority.get("active") instanceof Boolean)) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
        }
        if (!Boolean.TRUE.equals(authority.get("active")) || sid == null || sid.isBlank()
                || !subject.equals(authority.get("sub")) || !sid.equals(authority.get("sid"))
                || !Objects.equals(jwt.getClaimAsString("azp"), authority.get("client_id"))) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }
        var credentials = keycloak.credentials(subject);
        var key = credentials.stream()
                .filter(item -> PASSKEY.equals(item.type()) && id.equals(item.id()))
                .findFirst().orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if (!hasPassword(credentials)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Сначала восстановите вход по паролю");
        }
        keycloak.deleteCredential(subject, key.id());
    }

    private String requireAccount(Jwt jwt) {
        if (!ready(jwt) || offers.activeAccount(jwt.getSubject()).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        return jwt.getSubject();
    }

    private static boolean ready(Jwt jwt) {
        if (jwt == null || jwt.getSubject() == null || jwt.getSubject().isBlank()) return false;
        String client = jwt.getClaimAsString("azp");
        Object marker = jwt.getClaims().get("otziv_passkeys_ready");
        return ("otziv-frontend".equals(client) || "otziv-mobile".equals(client))
                && (Boolean.TRUE.equals(marker) || "true".equals(marker));
    }

    private static boolean hasPassword(List<CredentialView> credentials) {
        return credentials.stream().anyMatch(item -> "password".equals(item.type()));
    }

    private void requireRecentAuthentication(Jwt jwt) {
        // Access-token refresh advances iat but preserves the original authentication time.
        Object claim = jwt.getClaims().get("auth_time");
        long now = clock.instant().getEpochSecond();
        long seconds = switch (claim) {
            case Instant instant -> instant.getEpochSecond();
            case Long epoch -> epoch;
            case Integer epoch -> epoch.longValue();
            case null, default -> 0;
        };
        if (seconds <= 0 || seconds < now - MAX_AUTH_AGE.toSeconds() || seconds > now) {
            throw new ReauthenticationRequired();
        }
    }

    private LocalDate month() {
        return LocalDate.now(clock).withDayOfMonth(1);
    }

    public static class ReauthenticationRequired extends RuntimeException {}
}
