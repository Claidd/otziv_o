<#import "password-commons.ftl" as passwordCommons>
<!doctype html>
<html lang="${lang}"<#if realm.internationalizationEnabled> dir="${(locale.rtl)?then('rtl', 'ltr')}"</#if>>
  <head>
    <meta charset="utf-8">
    <meta name="viewport" content="width=device-width, initial-scale=1">
    <title>${msg("otzivPasskeyTitle")}</title>
    <link rel="stylesheet" href="${url.resourcesPath}/css/otziv-login.css">
    <link rel="stylesheet" href="${url.resourcesPath}/css/otziv-passkey-register.css">
    <script type="module" src="${url.resourcesPath}/js/otziv-key-enrollment.js"></script>
    <script type="module" src="${url.resourcesPath}/js/otziv-device-credential.js"></script>
  </head>
  <body class="login-pf otziv-passkey-page" data-page-id="login-${pageId}">
    <main class="login-pf-page">
      <section class="card-pf otziv-login otziv-passkey" aria-labelledby="passkey-title">
        <header class="otziv-passkey__top">
          <div class="otziv-login__brand" aria-hidden="true">
            <span class="otziv-login__mark"></span>
            <strong>Компания <span>О!</span></strong>
          </div>
          <#if realm.internationalizationEnabled && locale.supported?size gt 1>
            <details class="otziv-passkey__locale">
              <summary aria-label="${msg('languages')} · ${locale.current}">${locale.current}</summary>
              <nav aria-label="${msg('languages')}">
                <#list locale.supported as language>
                  <a href="${language.url}">${language.label}</a>
                </#list>
              </nav>
            </details>
          </#if>
        </header>
        <div class="otziv-login__intro">
          <h1 id="passkey-title">${msg("otzivPasskeyTitle")}</h1>
          <p>${msg("otzivPasskeyIntro")}</p>
        </div>
        <#if message?has_content && (message.type != 'warning' || !isAppInitiatedAction??)>
          <p class="otziv-login__error" role="alert">${kcSanitize(message.summary)?no_esc}</p>
        </#if>
        <form id="register" class="otziv-login__form" method="post" action="${url.loginAction}" data-realm="${realm.name}"
              data-codec-url="${url.resourcesCommonPath}/vendor/rfc4648/rfc4648.js"
              data-session-url="${url.ssoLoginInOtherTabsUrl}"
              data-session-hash="${(authenticationSession.authSessionIdHash)!''}"
              data-challenge="${challenge}" data-user-id="${userid}" data-username="${username}"
              data-rp-id="${rpId}" data-rp-name="${rpEntityName}"
              data-algorithms="<#list signatureAlgorithms as alg>${alg?c}<#sep>,</#list>"
              data-attestation="${attestationConveyancePreference}" data-attachment="${authenticatorAttachment}"
              data-resident-key="${residentKey}" data-require-resident-key="${requireResidentKey}"
              data-verification="${userVerificationRequirement}" data-timeout="${createTimeout?c}"
              data-exclude-ids="${excludeCredentialIds}">
          <label class="otziv-login__field" for="userLabel">
            <span>${msg("otzivPasskeyLabel")}</span>
            <input id="userLabel" name="authenticatorLabel" type="text" maxlength="255"
                   value="${msg('otzivPasskeyDefault')}" autocomplete="off" aria-describedby="passkey-label-help">
          </label>
          <p id="passkey-label-help" class="otziv-passkey__hint">${msg("otzivPasskeyLabelHelp")}</p>
          <input type="hidden" id="clientDataJSON" name="clientDataJSON">
          <input type="hidden" id="attestationObject" name="attestationObject">
          <input type="hidden" id="publicKeyCredentialId" name="publicKeyCredentialId">
          <input type="hidden" id="transports" name="transports">
          <input type="hidden" id="authenticatorAttachment" name="authenticatorAttachment">
          <input type="hidden" id="error" name="error">
          <@passwordCommons.logoutOtherSessions/>
          <p id="passkey-error" class="otziv-login__error" role="alert" hidden
             data-cancelled="${msg('otzivEnrollmentCancelled')}" data-exists="${msg('otzivPasskeyExists')}"
             data-unsupported="${msg('otzivPasskeyUnsupported')}" data-failed="${msg('otzivPasskeyFailed')}"></p>
          <p id="passkey-status" class="otziv-passkey__status" role="status"
             data-waiting="${msg('otzivPasskeyWaiting')}" data-saving="${msg('otzivEnrollmentSaving')}"></p>
          <noscript><p class="otziv-login__error">${msg("otzivPasskeyNoScript")}</p></noscript>
          <button class="otziv-login__submit" id="registerWebAuthn" type="submit" disabled>${msg("otzivPasskeyCreate")}</button>
          <button class="otziv-passkey__secondary" id="retryWebAuthn" type="button" hidden>${msg("otzivPasskeyRetry")}</button>
        </form>
        <#if !isSetRetry?has_content && isAppInitiatedAction?has_content>
          <form id="kc-webauthn-settings-form" action="${url.loginAction}" method="post">
            <button class="otziv-passkey__secondary" id="cancelWebAuthnAIA" type="submit" name="cancel-aia" value="true">${msg("doCancel")}</button>
          </form>
        </#if>
      </section>
    </main>
  </body>
</html>
