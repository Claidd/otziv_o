package com.hunt.otziv.u_users.controller;

import com.hunt.otziv.u_users.service.PersonalPasskeyService;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestClientException;

@RestController
@RequestMapping("/api/me/passkeys")
@RequiredArgsConstructor
public class PersonalPasskeyController {
    private final PersonalPasskeyService passkeys;

    @GetMapping
    public ResponseEntity<PersonalPasskeyService.State> state(@AuthenticationPrincipal Jwt jwt) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(passkeys.state(jwt));
    }

    @PostMapping("/dismiss")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void dismiss(@AuthenticationPrincipal Jwt jwt) {
        passkeys.dismiss(jwt);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@AuthenticationPrincipal Jwt jwt, @PathVariable String id) {
        passkeys.delete(jwt, id);
    }

    @ExceptionHandler(PersonalPasskeyService.ReauthenticationRequired.class)
    @ResponseStatus(HttpStatus.FORBIDDEN)
    public Map<String, String> reauthenticationRequired() {
        return Map.of("code", "PASSKEY_REAUTH_REQUIRED");
    }

    @ExceptionHandler(RestClientException.class)
    @ResponseStatus(HttpStatus.SERVICE_UNAVAILABLE)
    public Map<String, String> issuerUnavailable() {
        return Map.of("code", "PASSKEY_SERVICE_UNAVAILABLE");
    }
}
