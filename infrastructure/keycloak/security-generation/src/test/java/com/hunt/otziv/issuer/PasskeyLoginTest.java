package com.hunt.otziv.issuer;

import static org.junit.jupiter.api.Assertions.*;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.keycloak.models.Constants;
import org.keycloak.models.UserModel;
import org.keycloak.sessions.AuthenticationSessionModel;

class PasskeyLoginTest {
    @Test void lockOnlyTheSubjectThatKeycloakCanAuthenticate() {
        var user = (UserModel) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{UserModel.class},
                (proxy, method, args) -> method.getName().equals("getId") ? "fixture-subject" : null);
        String handle = Base64.getUrlEncoder().withoutPadding().encodeToString("fixture-subject".getBytes(StandardCharsets.UTF_8));
        assertEquals("fixture-subject", GenerationBrowserPassword.assertionSubject(handle, null));
        assertEquals("fixture-subject", GenerationBrowserPassword.assertionSubject(null, user));
        assertNull(GenerationBrowserPassword.assertionSubject(null, null));
        assertNull(GenerationBrowserPassword.assertionSubject("!!!", user));
        assertNull(GenerationBrowserPassword.assertionSubject("YQ", user));
        assertNull(GenerationBrowserPassword.assertionSubject("AA", null));
        assertNull(GenerationBrowserPassword.assertionSubject("a".repeat(400), null));
    }

    @Test void passwordProofIsPrivateToTheCurrentEnrollmentAuthenticationSession() {
        Map<String,String> clientNotes = new HashMap<>(), authNotes = new HashMap<>();
        var auth = (AuthenticationSessionModel) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{AuthenticationSessionModel.class},(proxy,method,args)-> switch (method.getName()) {
                    case "getClientNote" -> clientNotes.get(args[0]);
                    case "setAuthNote" -> authNotes.put((String)args[0],(String)args[1]);
                    default -> throw new AssertionError("Unexpected note storage: " + method);
                });
        PasskeyRegistration.passwordVerified(auth,"user","v1:0:0");
        assertTrue(authNotes.isEmpty());
        clientNotes.put(Constants.KC_ACTION, PasskeyReadinessMapper.REGISTER);
        PasskeyRegistration.passwordVerified(auth,"user","v1:0:0");
        assertEquals("user",authNotes.get("otziv.enrollment.password.subject"));
        assertEquals("v1:0:0",authNotes.get("otziv.enrollment.password.generation"));
        assertNotNull(authNotes.get("otziv.enrollment.password.time"));
    }
}
