package com.hunt.otziv.issuer;

import jakarta.ws.rs.core.MultivaluedMap;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import org.keycloak.WebAuthnConstants;
import org.keycloak.authentication.AuthenticationFlowContext;
import org.keycloak.authentication.AuthenticationFlowError;
import org.keycloak.authentication.Authenticator;
import org.keycloak.authentication.FlowStatus;
import org.keycloak.authentication.authenticators.browser.UsernamePasswordForm;
import org.keycloak.authentication.authenticators.browser.UsernamePasswordFormFactory;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.UserModel;

/** Capture before credential verification; never replace the note during refresh. */
public final class GenerationBrowserPassword extends UsernamePasswordFormFactory {
    public static final String ID = "otziv-generation-browser-password";
    @Override public String getId() { return ID; }
    @Override public String getDisplayType() { return "Password or passkey with immutable security generation"; }
    @Override public Authenticator create(KeycloakSession session) {
        return new UsernamePasswordForm(session) {
            @Override protected boolean isConditionalPasskeysEnabled(UserModel user) {
                return !PasskeyRegistration.isEnrollment(session.getContext().getAuthenticationSession())
                        && PasskeyReadinessMapper.realmReady(session) && super.isConditionalPasskeysEnabled(user);
            }

            @Override public void action(AuthenticationFlowContext context) {
                var fields = context.getHttpRequest().getDecodedFormParameters();
                if (fields.containsKey("cancel") || !fields.containsKey(WebAuthnConstants.AUTHENTICATOR_DATA)
                        && !fields.containsKey(WebAuthnConstants.ERROR)) {
                    super.action(context);
                    return;
                }
                if (PasskeyRegistration.isEnrollment(context.getAuthenticationSession()) || !PasskeyReadinessMapper.realmReady(session)) {
                    context.failure(AuthenticationFlowError.INVALID_CREDENTIALS,
                            challenge(context, "invalidUserMessage", "username"));
                    return;
                }
                if (fields.getFirst(WebAuthnConstants.ERROR) != null
                        && !fields.getFirst(WebAuthnConstants.ERROR).isBlank()) {
                    // Keycloak displays a fresh challenge and records the cancelled/failed interaction.
                    super.action(context);
                    return;
                }
                // The unverified handle identifies only the generation row to lock. Never set
                // the flow user from it. Keycloak verifies the actual credential and selects its user.
                String subject = assertionSubject(fields.getFirst(WebAuthnConstants.USER_HANDLE), context.getUser());
                UserModel candidate = subject == null ? null : session.users().getUserById(context.getRealm(), subject);
                if (candidate == null || !candidate.isEnabled()) {
                    context.failure(AuthenticationFlowError.INVALID_CREDENTIALS,
                            challenge(context, "invalidUserMessage", "username"));
                    return;
                }
                String generation = new GenerationStore(session).capture(context.getRealm().getId(), subject);
                super.action(context);
                if (context.getStatus() == FlowStatus.SUCCESS) {
                    if (context.getUser() == null || !subject.equals(context.getUser().getId())) {
                        context.failure(AuthenticationFlowError.INVALID_CREDENTIALS);
                        return;
                    }
                    context.getAuthenticationSession().setUserSessionNote(GenerationStore.NOTE, generation);
                }
            }

            @Override public boolean validatePassword(AuthenticationFlowContext context, UserModel user,
                    MultivaluedMap<String,String> input, boolean clearUser) {
                String generation = new GenerationStore(context.getSession()).capture(context.getRealm().getId(),user.getId());
                boolean valid = super.validatePassword(context,user,input,clearUser);
                if (valid) {
                    context.getAuthenticationSession().setUserSessionNote(GenerationStore.NOTE,generation);
                    PasskeyRegistration.passwordVerified(context.getAuthenticationSession(),user.getId(),generation);
                }
                return valid;
            }
        };
    }

    static String assertionSubject(String handle, UserModel identified) {
        if (handle == null || handle.isBlank()) return identified == null ? null : identified.getId();
        if (handle.length() > 340) return null;
        try {
            String id = new String(Base64.getUrlDecoder().decode(handle), StandardCharsets.UTF_8);
            GenerationStore.requireSubject(id);
            return identified == null || id.equals(identified.getId()) ? id : null;
        } catch (IllegalArgumentException invalidHandle) {
            return null;
        }
    }
}
