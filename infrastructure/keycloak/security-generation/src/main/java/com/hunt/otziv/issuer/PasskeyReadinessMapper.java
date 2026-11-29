package com.hunt.otziv.issuer;

import java.util.List;
import org.keycloak.authentication.authenticators.browser.WebAuthnConditionalUIAuthenticator;
import org.keycloak.models.AuthenticationFlowModel;
import org.keycloak.models.ClientSessionContext;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.ProtocolMapperModel;
import org.keycloak.models.RealmModel;
import org.keycloak.models.UserSessionModel;
import org.keycloak.protocol.oidc.mappers.AbstractOIDCProtocolMapper;
import org.keycloak.protocol.oidc.mappers.OIDCAccessTokenMapper;
import org.keycloak.provider.ProviderConfigProperty;
import org.keycloak.representations.IDToken;

/** Advertise enrollment only for an enabled, generation-protected browser flow. */
public final class PasskeyReadinessMapper extends AbstractOIDCProtocolMapper implements OIDCAccessTokenMapper {
    static final String CLAIM = "otziv_passkeys_ready";
    static final String REGISTER = "webauthn-register-passwordless";

    @Override public String getId() { return "otziv-passkey-readiness"; }
    @Override public String getDisplayType() { return "Otziv passkey readiness"; }
    @Override public String getDisplayCategory() { return TOKEN_MAPPER_CATEGORY; }
    @Override public String getHelpText() { return "Whether this client can use protected passkey enrollment."; }
    @Override public List<ProviderConfigProperty> getConfigProperties() { return List.of(); }

    static boolean realmReady(KeycloakSession session) {
        if (!WebAuthnConditionalUIAuthenticator.isPasskeysEnabled(session)) return false;
        RealmModel realm = session.getContext().getRealm();
        var action = realm.getRequiredActionProviderByAlias(REGISTER);
        var policy = realm.getWebAuthnPolicyPasswordless();
        return "true".equals(realm.getAttribute(PasskeyRegistration.MANAGED))
                && "true".equals(realm.getAttribute("otziv.security.generation.enabled"))
                && "required".equals(policy.getUserVerificationRequirement())
                && "required".equals(policy.getResidentKey())
                && action != null && action.isEnabled() && !action.isDefaultAction()
                && REGISTER.equals(action.getProviderId()) && "0".equals(action.getConfig().get("max_auth_age"));
    }

    @Override protected void setClaim(IDToken token, ProtocolMapperModel mapping, UserSessionModel userSession,
            KeycloakSession session, ClientSessionContext clientSession) {
        if (!realmReady(session)) return;
        var realm = session.getContext().getRealm();
        var client = clientSession.getClientSession().getClient();
        String override = client.getAuthenticationFlowBindingOverride("browser");
        var flow = override == null ? realm.getBrowserFlow() : realm.getAuthenticationFlowById(override);
        if (flow != null && hasProtectedForm(realm, flow)) token.getOtherClaims().put(CLAIM, true);
    }

    private static boolean hasProtectedForm(RealmModel realm, AuthenticationFlowModel flow) {
        try (var steps = realm.getAuthenticationExecutionsStream(flow.getId())) {
            return steps.filter(step -> !step.isDisabled()).anyMatch(step -> {
                if (!step.isAuthenticatorFlow()) return GenerationBrowserPassword.ID.equals(step.getAuthenticator());
                var child = realm.getAuthenticationFlowById(step.getFlowId());
                return child != null && hasProtectedForm(realm, child);
            });
        }
    }
}
