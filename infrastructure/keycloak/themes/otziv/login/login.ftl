<#import "template.ftl" as layout>

<@layout.registrationLayout displayMessage=!messagesPerField.existsError('username','password') displayInfo=false; section>
  <#if section = "header">
    ${msg("otzivSignInTitle")}
  <#elseif section = "form">
    <#assign appBaseUrl=(properties.appBaseUrl!'')>
    <#assign passkeyLogin=realm.password && enableWebAuthnConditionalUI?has_content>
    <#if passkeyLogin>
      <link rel="stylesheet" href="${url.resourcesPath}/css/otziv-quick-login-brand.css">
      <script type="module" src="${url.resourcesPath}/js/otziv-device-login.js"></script>
    </#if>

    <section class="otziv-login<#if passkeyLogin> otziv-passkey-login</#if>">
      <div class="otziv-login__brand" aria-hidden="true">
        <span class="otziv-login__mark"></span>
        <strong>Компания <span>О!</span></strong>
      </div>

      <div class="otziv-login__intro">
        <h1>${msg("otzivSignInTitle")}</h1>
        <#if !passkeyLogin><p>${msg("otzivSignInPasswordHelp")}</p></#if>
      </div>

      <#if realm.password>
        <#if passkeyLogin>
          <form id="webauth" action="${url.loginAction}" method="post" hidden
                data-realm="${realm.name}" data-codec-url="${url.resourcesCommonPath}/vendor/rfc4648/rfc4648.js"
                data-challenge="${challenge}" data-rp="${rpId}" data-verification="${userVerification}"
                data-timeout="${createTimeout?c}" data-identified="${isUserIdentified}"
                <#if (login.rememberMe!'') == 'on'>data-remembered-username="${login.username!''}"</#if>
                data-mediation="${mediation!'conditional'}" data-attachment="${authenticatorAttachment}"
                data-has-error="${(messagesPerField.existsError('username','password') || (message?has_content && message.type == 'error'))?c}"
                data-cancelled="${msg('otzivPasskeyLoginCancelled')}" data-error="${msg('otzivPasskeyLoginError')}">
            <#list ["clientDataJSON","authenticatorData","signature","credentialId","userHandle","error","rememberMe"] as field>
              <input type="hidden" name="${field}"<#if field != "rememberMe"> id="${field}"</#if>>
            </#list>
          </form>
          <#if authenticators??>
            <div id="authn_select" hidden>
              <#list authenticators.authenticators as authenticator>
                <input type="hidden" name="authn_use_chk" value="${authenticator.credentialId}">
              </#list>
            </div>
          </#if>
        </#if>
        <form id="kc-form-login" class="otziv-login__form" onsubmit="login.disabled = true; return true;" action="${url.loginAction}" method="post">
          <#if !usernameHidden??>
            <label class="otziv-login__field" for="username">
              <span><#if !realm.loginWithEmailAllowed>${msg("username")}<#elseif !realm.registrationEmailAsUsername>${msg("usernameOrEmail")}<#else>${msg("email")}</#if></span>
              <input
                tabindex="1"
                id="username"
                name="username"
                value="${(login.username!'')}"
                type="text"
                autocomplete="${(enableWebAuthnConditionalUI?has_content)?then('username webauthn', 'username')}"
                autocapitalize="none"
                spellcheck="false"
                aria-invalid="<#if messagesPerField.existsError('username','password')>true</#if>"
                dir="ltr"
              >
            </label>
          </#if>

          <label class="otziv-login__field" for="password">
            <span>${msg("password")}</span>
            <input
              tabindex="2"
              id="password"
              name="password"
              type="password"
              autocomplete="current-password"
              aria-invalid="<#if messagesPerField.existsError('username','password')>true</#if>"
              dir="ltr"
            >
          </label>

          <#if messagesPerField.existsError('username','password')>
            <p id="input-error" class="otziv-login__error" aria-live="polite">
              ${kcSanitize(messagesPerField.getFirstError('username','password'))?no_esc}
            </p>
          </#if>

          <div class="otziv-login__options">
            <#if realm.rememberMe && !usernameHidden??>
              <label class="otziv-login__remember">
                <input tabindex="3" id="rememberMe" name="rememberMe" type="checkbox" checked>
                <span>${msg("rememberMe")}</span>
              </label>
            </#if>

            <#if realm.resetPasswordAllowed>
              <a tabindex="4" href="${url.loginResetCredentialsUrl}">${msg("doForgotPassword")}</a>
            </#if>
          </div>

          <input type="hidden" id="id-hidden-input" name="credentialId" <#if auth.selectedCredential?has_content>value="${auth.selectedCredential}"</#if>>

          <#if passkeyLogin>
            <div id="passkey-choice" hidden>
              <button type="button" id="authenticateWebAuthnButton" class="otziv-passkey-login__button" tabindex="5" disabled>
                <span class="otziv-passkey-login__lock" aria-hidden="true"></span>
                <span class="otziv-passkey-login__caption">
                  <strong>${msg("otzivPasskeyQuickSignIn")}</strong>
                  <span>${msg("otzivQuickSignInHint")}</span>
                </span>
              </button>
              <p id="passkey-login-status" role="status" aria-live="polite"></p>
            </div>
          </#if>
          <button tabindex="6" class="otziv-login__submit" name="login" id="kc-login" type="submit">
            ${msg("doLogIn")}
          </button>

          <#if appBaseUrl?has_content>
            <div class="otziv-login__links">
              <a href="${appBaseUrl}/register-client">${msg("otzivRegisterLink")}</a>
            </div>
          </#if>
        </form>
      </#if>
    </section>
  <#elseif section = "socialProviders">
    <#if realm.password && social?? && social.providers?has_content>
      <section class="otziv-social">
        <h2>${msg("identity-provider-login-label")}</h2>
        <div class="otziv-social__list">
          <#list social.providers as p>
            <a id="social-${p.alias}" href="${p.loginUrl}" class="otziv-social__item">
              ${p.displayName!}
            </a>
          </#list>
        </div>
      </section>
    </#if>
  </#if>
</@layout.registrationLayout>
