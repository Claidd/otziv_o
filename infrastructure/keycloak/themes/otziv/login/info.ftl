<#macro actionLink css="">
  <#if !skipLink??>
    <#if pageRedirectUri?has_content>
      <p><a class="${css}" href="${pageRedirectUri}">${msg("backToApplication")}</a></p>
    <#elseif actionUri?has_content>
      <p><a class="${css}" href="${actionUri}">${msg("proceedWithAction")}</a></p>
    <#elseif (client.baseUrl)?has_content>
      <p><a class="${css}" href="${client.baseUrl}">${msg("backToApplication")}</a></p>
    </#if>
  </#if>
</#macro>

<#-- Keycloak 26.7 sends successLogout through the shared info page as a translated summary. -->
<#if message.type == "success" && message.summary == msg("successLogout") && !messageHeader?? && !requiredActions??>
  <#import "logout-layout.ftl" as logoutLayout>
  <@logoutLayout.page title=msg("otzivLogoutComplete")>
    <@actionLink css="otziv-logout__return"/>
  </@logoutLayout.page>
<#else>
  <#import "template.ftl" as layout>
  <@layout.registrationLayout displayMessage=false; section>
    <#if section == "header">
      <#if messageHeader??>
        ${kcSanitize(msg(messageHeader))?no_esc}
      <#else>
        ${message.summary}
      </#if>
    <#elseif section == "form">
      <div id="kc-info-message">
        <p class="instruction">${message.summary}<#if requiredActions??><#list requiredActions>: <b><#items as reqActionItem>${kcSanitize(msg("requiredAction.${reqActionItem}"))?no_esc}<#sep>, </#items></b></#list></#if></p>
        <@actionLink/>
      </div>
    </#if>
  </@layout.registrationLayout>
</#if>
