<#import "logout-layout.ftl" as logoutLayout>
<@logoutLayout.page title=msg("otzivLogoutTitle") description=msg("otzivLogoutDescription") showLocale=true>
  <form id="kc-logout-confirm" action="${url.logoutConfirmAction}" method="post">
    <input type="hidden" name="session_code" value="${logoutConfirm.code}">
    <input class="otziv-login__submit" id="kc-logout" name="confirmLogout" type="submit" value="${msg('doLogout')}">
  </form>
  <#if !logoutConfirm.skipLink && (client.baseUrl)?has_content>
    <a class="otziv-logout__return" href="${client.baseUrl}">${msg("backToApplication")}</a>
  </#if>
</@logoutLayout.page>
