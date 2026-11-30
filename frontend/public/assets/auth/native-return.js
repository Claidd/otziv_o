(() => {
  'use strict';

  const allowed = ['state', 'code', 'session_state', 'iss', 'kc_action_status', 'error', 'error_description'];
  const title = document.getElementById('title');
  const description = document.getElementById('description');
  const resume = document.getElementById('resume');
  const initialTitle = title.textContent;
  const initialDescription = description.textContent;

  function presentReturn() {
    const fragment = window.location.hash.slice(1);
    window.history.replaceState(null, '', window.location.pathname);
    if (fragment === 'logout') {
      title.textContent = 'Вы вышли из аккаунта';
      description.textContent = 'Вернитесь в приложение, чтобы открыть экран входа.';
      resumeApp(new URL('otziv://logout'));
      return;
    }

    const input = new URLSearchParams(fragment);
    const hasCode = Boolean(input.get('code'));
    const hasError = Boolean(input.get('error'));
    title.textContent = initialTitle;
    if (fragment.length > 8192 || !input.get('state') || hasCode === hasError
        || allowed.some(name => input.getAll(name).length > 1)) {
      resume.removeAttribute('href');
      resume.hidden = true;
      description.textContent = 'Откройте приложение и начните вход ещё раз.';
      return;
    }

    const callback = new URL('otziv://auth/callback');
    for (const name of allowed) {
      if (input.has(name)) callback.searchParams.set(name, input.get(name));
    }
    if (hasCode && input.get('kc_action_status') === 'success') title.textContent = 'Ключ доступа добавлен';
    if (input.get('kc_action_status') === 'cancelled') title.textContent = 'Настройка отменена';
    description.textContent = initialDescription;
    resumeApp(callback);
  }

  function resumeApp(callback) {
    resume.href = callback.href;
    resume.hidden = false;
    // Chrome may require a fresh tap after the system credential dialog.
    // Keep the same link available if automatic app launch is suppressed.
    const openApp = () => {
      if (!resume.hidden && resume.href === callback.href) window.location.assign(callback.href);
    };
    // Let the return document finish loading before starting another
    // navigation. Otherwise a blocked external handler can leave Chrome waiting
    // for this document with no completed page to return to.
    if (document.readyState === 'complete') {
      setTimeout(openApp, 0);
    } else {
      window.addEventListener('load', () => setTimeout(openApp, 0), { once: true });
    }
  }
  window.addEventListener('hashchange', presentReturn);
  presentReturn();
})();
