<#macro page title description="" showLocale=false>
<!doctype html>
<html lang="${lang}"<#if realm.internationalizationEnabled> dir="${(locale.rtl)?then('rtl', 'ltr')}"</#if>>
  <head>
    <meta charset="utf-8">
    <meta name="viewport" content="width=device-width, initial-scale=1">
    <title>${title}</title>
    <link rel="stylesheet" href="${url.resourcesPath}/css/otziv-login.css">
    <link rel="stylesheet" href="${url.resourcesPath}/css/otziv-passkey-register.css">
    <link rel="stylesheet" href="${url.resourcesPath}/css/otziv-logout.css">
  </head>
  <body class="login-pf otziv-passkey-page" data-page-id="login-${pageId}">
    <main class="login-pf-page">
      <section class="card-pf otziv-login otziv-passkey" aria-labelledby="logout-title">
        <header class="otziv-passkey__top">
          <div class="otziv-login__brand" aria-hidden="true">
            <span class="otziv-login__mark"></span>
            <strong>Компания <span>О!</span></strong>
          </div>
          <#if showLocale && realm.internationalizationEnabled && locale.supported?size gt 1>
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
          <h1 id="logout-title">${title}</h1>
          <#if description?has_content><p>${description}</p></#if>
        </div>
        <#nested>
      </section>
    </main>
  </body>
</html>
</#macro>
