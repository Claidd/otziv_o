package com.hunt.otziv.u_users.service;

import com.hunt.otziv.u_users.keycloak.client.KeycloakAdminClient;
import com.hunt.otziv.u_users.keycloak.client.KeycloakAdminClient.CredentialView;
import com.hunt.otziv.u_users.repository.PasskeyOfferRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.server.ResponseStatusException;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.Mockito.*;

class PersonalPasskeyServiceTest {
    private static final String SUBJECT = "own-subject";
    private static final String WEB = "otziv-frontend";
    private static final String MOBILE = "otziv-mobile";
    private static final String SID = "session";
    private static final Instant NEW_YEAR = Instant.parse("2026-12-31T16:00:00Z");
    private static final ZoneId ZONE = ZoneId.of("Asia/Irkutsk");
    private static final CredentialView PASSWORD = new CredentialView("pw", "password", 100L);
    private static final CredentialView KEY = new CredentialView("key", "webauthn-passwordless", 300L, "Телефон");

    private final PasskeyOfferRepository offers = mock(PasskeyOfferRepository.class);
    private final KeycloakAdminClient issuer = mock(KeycloakAdminClient.class);
    private final PersonalPasskeyService service = at(NEW_YEAR);

    private PersonalPasskeyService at(Instant now) {
        return new PersonalPasskeyService(offers, issuer, Clock.fixed(now, ZONE));
    }

    private Jwt token(String client, Object marker, Object authenticationTime) {
        var builder = Jwt.withTokenValue("fixture").header("alg", "RS256").subject(SUBJECT)
                .claim("azp", client).claim("sid", SID).issuedAt(NEW_YEAR);
        if (marker != null) builder.claim("otziv_passkeys_ready", marker);
        if (authenticationTime != null) builder.claim("auth_time", authenticationTime);
        return builder.build();
    }

    private void dismissed(LocalDate date) {
        when(offers.activeAccount(SUBJECT)).thenReturn(Optional.of(new PasskeyOfferRepository.Account(SUBJECT, date)));
    }

    private void activeSession() {
        when(issuer.introspectAccessToken("fixture")).thenReturn(Map.of(
                "active", true, "sub", SUBJECT, "sid", SID, "client_id", WEB));
    }

    @Test void disabledRealmOrUnapprovedClientDoesNotContactIssuerOrDatabase() {
        for (var jwt : List.of(token(WEB, null, null), token(WEB, false, null),
                token(WEB, "TRUE", null), token("otziv-backend", true, null))) {
            assertThat(service.state(jwt).available()).isFalse();
            assertThatExceptionOfType(ResponseStatusException.class).isThrownBy(() -> service.dismiss(jwt));
            assertThatExceptionOfType(ResponseStatusException.class).isThrownBy(() -> service.delete(jwt, "key"));
        }
        verifyNoInteractions(offers, issuer);
    }

    @Test void unlinkedOrDisabledAccountIsUnavailable() {
        Jwt jwt = token(WEB, true, null);
        assertThat(service.state(jwt).available()).isFalse();
        assertThatExceptionOfType(ResponseStatusException.class).isThrownBy(() -> service.dismiss(jwt));
        verifyNoInteractions(issuer);
    }

    @Test void refusalCoversBothClientsUntilFirstInstantOfFollowingCalendarMonth() {
        var beforeMidnight = at(NEW_YEAR.minusSeconds(1));
        var web = token(WEB, true, null);
        var mobile = token(MOBILE, "true", null);
        dismissed(null);
        when(issuer.credentials(SUBJECT)).thenReturn(List.of(PASSWORD));
        assertThat(beforeMidnight.state(web).offerDue()).isTrue();
        beforeMidnight.dismiss(web);
        var december = LocalDate.of(2026, 12, 1);
        verify(offers).dismiss(SUBJECT, december);
        dismissed(december);
        assertThat(beforeMidnight.state(mobile).offerDue()).isFalse();
        assertThat(service.state(mobile).offerDue()).isTrue();
    }

    @Test void onlyPasswordlessKeysAreListedAndTheirPresenceSuppressesOffers() {
        dismissed(null);
        when(issuer.credentials(SUBJECT)).thenReturn(List.of(PASSWORD, KEY,
                new CredentialView("otp", "otp", 200L), new CredentialView("other", "webauthn", 300L),
                new CredentialView("second", "webauthn-passwordless", 400L)));
        var state = service.state(token(MOBILE, true, null));
        assertThat(state.available()).isTrue();
        assertThat(state.offerDue()).isFalse();
        assertThat(state.keys()).containsExactly(new PersonalPasskeyService.Key("key", "Телефон"),
                new PersonalPasskeyService.Key("second", "Ключ входа"));
    }

    @Test void freshTokenIssueTimeDoesNotReplaceFreshAuthentication() {
        dismissed(null);
        for (Object auth : java.util.Arrays.asList(null, "invalid", NEW_YEAR.minusSeconds(301).getEpochSecond(),
                NEW_YEAR.plusSeconds(10))) {
            assertThatExceptionOfType(PersonalPasskeyService.ReauthenticationRequired.class)
                    .isThrownBy(() -> service.delete(token(WEB, true, auth), "key"));
        }
        verifyNoInteractions(issuer);
    }

    @Test void mutationRequiresOwnLiveIssuerSession() {
        dismissed(null);
        var jwt = token(WEB, true, NEW_YEAR);
        for (var introspection : List.of(Map.of("active", false),
                Map.of("active", true, "sub", "other", "sid", SID, "client_id", WEB),
                Map.of("active", true, "sub", SUBJECT, "sid", "other", "client_id", WEB),
                Map.of("active", true, "sub", SUBJECT, "sid", SID, "client_id", MOBILE))) {
            when(issuer.introspectAccessToken("fixture")).thenReturn(new java.util.HashMap<>(introspection));
            assertThatExceptionOfType(ResponseStatusException.class).isThrownBy(() -> service.delete(jwt, "key"))
                    .matches(ex -> ex.getStatusCode() == HttpStatus.UNAUTHORIZED);
        }
        verify(issuer, never()).credentials(anyString());
        verify(issuer, never()).deleteCredential(anyString(), anyString());
    }

    @Test void deletionChecksTypeOwnershipAndFallbackAtTheIssuer() {
        dismissed(null);
        activeSession();
        Jwt jwt = token(WEB, true, NEW_YEAR.minusSeconds(300).getEpochSecond());
        var otp = new CredentialView("otp", "otp", 150L);
        when(issuer.credentials(SUBJECT)).thenReturn(List.of(PASSWORD, KEY, otp));
        for (String id : List.of("pw", "otp", "key-from-another-user")) {
            assertThatExceptionOfType(ResponseStatusException.class).isThrownBy(() -> service.delete(jwt, id))
                    .matches(ex -> ex.getStatusCode() == HttpStatus.NOT_FOUND);
        }
        when(issuer.credentials(SUBJECT)).thenReturn(List.of(KEY));
        assertThat(service.state(jwt).available()).isFalse();
        assertThatExceptionOfType(ResponseStatusException.class).isThrownBy(() -> service.delete(jwt, "key"))
                .matches(ex -> ex.getStatusCode() == HttpStatus.CONFLICT);
        verify(issuer, never()).deleteCredential(anyString(), anyString());
        when(issuer.credentials(SUBJECT)).thenReturn(List.of(PASSWORD, KEY));
        service.delete(jwt, "key");
        verify(issuer).deleteCredential(SUBJECT, "key");
    }
}
