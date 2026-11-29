package com.hunt.otziv.issuer;

import com.webauthn4j.verifier.attestation.trustworthiness.certpath.CertPathTrustworthinessVerifier;
import org.keycloak.authentication.RequiredActionContext;
import org.keycloak.authentication.requiredactions.WebAuthnPasswordlessRegister;
import org.keycloak.authentication.requiredactions.WebAuthnPasswordlessRegisterFactory;
import org.keycloak.authentication.requiredactions.WebAuthnRegister;
import org.keycloak.common.util.Time;
import org.keycloak.models.Constants;
import org.keycloak.models.KeycloakSession;
import org.keycloak.sessions.AuthenticationSessionModel;

/** Keep Keycloak's standard registration ceremony. Managed realms require a password
 * verified in this enrollment tab before a new credential can be attached. */
public final class PasskeyRegistration extends WebAuthnPasswordlessRegisterFactory {
    static final String MANAGED = "otziv.security.passkeys.managed";
    private static final String PROOF = "otziv.enrollment.password.";
    private static final int CONFIRMATION_SECONDS = 300;

    @Override public int order() { return 1; }

    static boolean isEnrollment(AuthenticationSessionModel auth) {
        if (auth == null) return false;
        String action = auth.getClientNote(Constants.KC_ACTION);
        return PasskeyReadinessMapper.REGISTER.equals(action);
    }

    static void passwordVerified(AuthenticationSessionModel auth, String subject, String generation) {
        if (!isEnrollment(auth)) return;
        auth.setAuthNote(PROOF + "subject", subject);
        auth.setAuthNote(PROOF + "generation", generation);
        auth.setAuthNote(PROOF + "time", Integer.toString(Time.currentTime()));
    }

    private static boolean authorized(RequiredActionContext context) {
        var realm = context.getRealm();
        if (!"true".equals(realm.getAttribute(MANAGED))) return true;
        var auth = context.getAuthenticationSession();
        if (!isEnrollment(auth) || !PasskeyReadinessMapper.realmReady(context.getSession())) return false;
        var user = context.getUser();
        if (user == null || !user.isEnabled() || !user.getId().equals(auth.getAuthNote(PROOF + "subject"))) return false;
        long verifiedAt;
        try { verifiedAt = Long.parseLong(auth.getAuthNote(PROOF + "time")); }
        catch (NumberFormatException missingProof) { return false; }
        long age = Time.currentTime() - verifiedAt;
        if (age < 0 || age > CONFIRMATION_SECONDS) return false;
        String current = new GenerationStore(context.getSession()).capture(realm.getId(), user.getId());
        return current.equals(auth.getAuthNote(PROOF + "generation"));
    }

    @Override protected WebAuthnRegister createProvider(KeycloakSession session, CertPathTrustworthinessVerifier verifier) {
        return new WebAuthnPasswordlessRegister(session, verifier) {
            @Override public void requiredActionChallenge(RequiredActionContext context) {
                if (authorized(context)) super.requiredActionChallenge(context);
                else context.failure();
            }
            @Override public void processAction(RequiredActionContext context) {
                if (authorized(context)) super.processAction(context);
                else context.failure();
            }
        };
    }
}
