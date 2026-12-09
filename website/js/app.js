/**
 * XhlCLI Official Website - Main Interactive Module
 * Follows Modern Web Guidance: native Popover navbar, ARIA tabs + beforematch,
 * container-query responsive table, light-dismiss native <dialog>, bilingual i18n.
 */

import { I18N, TRACE_SAMPLES, CLI_SCENARIOS, COMMANDS } from './i18n.js';

// Conditionally load Popover polyfill ONLY when native support is missing
if (!Object.hasOwn(HTMLElement.prototype, 'popover')) {
  import('https://unpkg.com/@oddbird/popover-polyfill@latest/dist/popover.min.js').catch(() => {});
}

const STORAGE_LANG_KEY = 'xhlcli_website_lang';

const state = {
  lang: 'zh-CN',
  cliScenario: 'trace',
  traceLevel: 'l0',
  cmdCategory: 'all',
  cmdQuery: '',
  installMethod: 'cli-source',
  cliTimers: []
};

const prefersReducedMotion = () => window.matchMedia('(prefers-reduced-motion: reduce)').matches;

function detectInitialLang() {
  const saved = localStorage.getItem(STORAGE_LANG_KEY);
  if (saved === 'zh-CN' || saved === 'en') return saved;
  const urlLang = new URLSearchParams(window.location.search).get('lang');
  if (urlLang === 'en') return 'en';
  if (urlLang === 'zh' || urlLang === 'zh-CN') return 'zh-CN';
  return navigator.language && navigator.language.toLowerCase().startsWith('zh') ? 'zh-CN' : 'zh-CN';
}

function announce(message) {
  const region = document.getElementById('liveAnnouncer');
  if (!region) return;
  region.textContent = '';
  requestAnimationFrame(() => {
    region.textContent = message;
  });
}

async function copyText(text) {
  if (navigator.clipboard && window.isSecureContext) {
    await navigator.clipboard.writeText(text);
    return true;
  }
  const ta = document.createElement('textarea');
  ta.value = text;
  ta.style.position = 'fixed';
  ta.style.opacity = '0';
  document.body.appendChild(ta);
  ta.select();
  const ok = document.execCommand('copy');
  ta.remove();
  return ok;
}

/* ==========================================================================
   1. Responsive Site Navigation (MWG navbar pattern)
   ========================================================================== */

function initNavbar() {
  const header = document.getElementById('siteHeader');
  const inner = header?.querySelector('.header-inner');
  const menu = document.getElementById('site-menu');
  if (!header || !inner || !menu) return;

  let lastCollapsedWidth = 0;

  function syncNavLayout(force = false) {
    const currentlyWide = header.classList.contains('is-wide');
    const currentWidth = header.clientWidth;

    if (!currentlyWide && !force && currentWidth <= lastCollapsedWidth) {
      return;
    }

    const wasOpen = !currentlyWide && menu.hasAttribute('popover') && menu.matches(':popover-open');

    header.classList.add('is-measuring');
    header.classList.add('is-wide');
    menu.removeAttribute('popover');

    const fits = inner.scrollWidth <= inner.clientWidth + 1;

    if (fits) {
      header.classList.add('is-wide');
      menu.removeAttribute('popover');
      lastCollapsedWidth = 0;
    } else {
      header.classList.remove('is-wide');
      menu.setAttribute('popover', 'auto');
      lastCollapsedWidth = currentWidth;
      if (wasOpen && typeof menu.showPopover === 'function') {
        try {
          menu.showPopover();
        } catch {
          // Ignore if top-layer state changed
        }
      }
    }

    requestAnimationFrame(() => {
      header.classList.remove('is-measuring');
    });
  }

  // Close mobile popover when clicking an anchor link
  menu.addEventListener('click', (event) => {
    const link = event.target.closest('a');
    if (link && !header.classList.contains('is-wide') && typeof menu.hidePopover === 'function') {
      try {
        menu.hidePopover();
      } catch {
        // Ignore
      }
    }
  });

  const ro = new ResizeObserver(() => syncNavLayout(false));
  ro.observe(header);
  ro.observe(menu);

  window.addEventListener('xhlcli:langchange', () => syncNavLayout(true));
  if (document.fonts && document.fonts.ready) {
    document.fonts.ready.then(() => syncNavLayout(true));
  }
  syncNavLayout(true);

  // Scrolled header separation + scroll-progress fallback
  const progressBar = header.querySelector('.scroll-progress-bar');
  const nativeScrollTimeline = CSS.supports('animation-timeline', 'scroll(root block)');

  function updateHeaderScroll() {
    header.classList.toggle('is-scrolled', window.scrollY > 12);
    if (progressBar && !nativeScrollTimeline) {
      const maxScroll = document.documentElement.scrollHeight - window.innerHeight;
      const ratio = maxScroll > 0 ? Math.min(1, Math.max(0, window.scrollY / maxScroll)) : 0;
      progressBar.style.transform = `scaleX(${ratio})`;
    }
  }
  window.addEventListener('scroll', updateHeaderScroll, { passive: true });
  updateHeaderScroll();
}

/* ==========================================================================
   2. Accessible Showcase Tabs (MWG tabs pattern + beforematch + fade fallback)
   ========================================================================== */

function initWorkbenchTabs() {
  const root = document.querySelector('[data-tabs-root="workbench"]');
  if (!root) return;

  const tablist = root.querySelector('[role="tablist"]');
  const tabs = Array.from(root.querySelectorAll('[role="tab"]'));
  const panels = Array.from(root.querySelectorAll('[role="tabpanel"]'));

  function selectTab(targetTab, { moveFocus = false } = {}) {
    const targetPanelId = targetTab.dataset.panel;

    for (const tab of tabs) {
      const selected = tab === targetTab;
      tab.setAttribute('aria-selected', String(selected));
      tab.toggleAttribute('focusgroupstart', selected);
      tab.tabIndex = selected ? 0 : -1;
    }

    for (const panel of panels) {
      const isMatch = panel.id === targetPanelId;
      if (isMatch) {
        panel.removeAttribute('hidden');
        panel.tabIndex = 0;
      } else {
        panel.setAttribute('hidden', 'until-found');
        panel.removeAttribute('tabindex');
      }
    }

    if (moveFocus) {
      targetTab.focus();
    }

    targetTab.scrollIntoView({ block: 'nearest', inline: 'nearest' });

    if (targetPanelId === 'panel-cli') {
      renderCliScenario(state.cliScenario, true);
    }
  }

  for (const tab of tabs) {
    tab.addEventListener('click', () => selectTab(tab));
    tab.addEventListener('keydown', (event) => {
      const index = tabs.indexOf(tab);
      let nextIndex = null;
      if (event.key === 'ArrowRight') nextIndex = (index + 1) % tabs.length;
      else if (event.key === 'ArrowLeft') nextIndex = (index - 1 + tabs.length) % tabs.length;
      else if (event.key === 'Home') nextIndex = 0;
      else if (event.key === 'End') nextIndex = tabs.length - 1;

      if (nextIndex !== null) {
        event.preventDefault();
        selectTab(tabs[nextIndex], { moveFocus: true });
      }
    });
  }

  // Sync tab selection if browser find-in-page matches hidden="until-found" content
  for (const panel of panels) {
    panel.addEventListener('beforematch', () => {
      const tab = tabs.find((t) => t.dataset.panel === panel.id);
      if (tab) selectTab(tab);
    });
  }

  // Scroll-fade fallback when scroll-driven animations are unsupported
  if (tablist && !CSS.supports('animation-timeline', 'scroll()') && tabs.length >= 2) {
    const first = tabs[0];
    const last = tabs[tabs.length - 1];
    const io = new IntersectionObserver(
      (entries) => {
        for (const { target, intersectionRatio } of entries) {
          tablist.classList.toggle(target === first ? 'more-start' : 'more-end', intersectionRatio < 1);
        }
      },
      { root: tablist, threshold: 1, rootMargin: '1px' }
    );
    io.observe(first);
    io.observe(last);
  }
}

/* ==========================================================================
   3. Interactive CLI Simulator
   ========================================================================== */

function clearCliTimers() {
  for (const id of state.cliTimers) {
    clearTimeout(id);
  }
  state.cliTimers = [];
}

function createConsoleLine(line) {
  const el = document.createElement('div');

  if (line.type === 'prompt') {
    el.className = 'term-line-prompt';
    const sig = document.createElement('span');
    sig.className = 'term-prompt-sig';
    sig.textContent = 'xhlcli>';
    el.append(sig, document.createTextNode(line.text));
  } else if (line.type === 'agent') {
    el.className = 'term-line-agent';
    const role = document.createElement('span');
    role.className = 'term-agent-role';
    role.textContent = `[${line.who}]`;
    el.append(role, document.createTextNode(line.text));
  } else if (line.type === 'box') {
    el.className = 'term-box';
    const title = document.createElement('div');
    title.className = 'term-box-title';
    title.textContent = line.header;
    const body = document.createElement('div');
    body.textContent = line.text;
    el.append(title, body);
  } else if (line.type === 'diff') {
    el.className = 'term-diff';
    const del = document.createElement('div');
    del.className = 'term-diff-del';
    del.textContent = line.removed;
    const add = document.createElement('div');
    add.className = 'term-diff-add';
    add.textContent = line.added;
    el.append(del, add);
  } else if (line.type === 'warn') {
    el.className = 'term-line-warn';
    el.textContent = line.text;
  } else if (line.type === 'success') {
    el.className = 'term-line-success';
    el.textContent = line.text;
  } else if (line.type === 'span') {
    el.className = 'term-line-span';
    el.textContent = line.text;
  } else {
    el.className = 'term-line-info';
    el.textContent = line.text;
  }

  return el;
}

function renderCliScenario(scenarioId, animate = true) {
  const langScenarios = CLI_SCENARIOS[state.lang] || CLI_SCENARIOS['zh-CN'];
  const data = langScenarios[scenarioId] || langScenarios.trace;
  state.cliScenario = scenarioId;
  clearCliTimers();

  const titleEl = document.getElementById('consoleTitle');
  const metaEl = document.getElementById('consoleMeta');
  const modeEl = document.getElementById('consoleMode');
  const tokensEl = document.getElementById('consoleTokens');
  const subEl = document.getElementById('consoleSubsystems');
  const bodyEl = document.getElementById('consoleBody');

  if (!bodyEl) return;
  if (titleEl) titleEl.textContent = data.title;
  if (metaEl) metaEl.textContent = data.meta;
  if (modeEl) modeEl.textContent = data.mode;
  if (tokensEl) tokensEl.textContent = data.tokens;
  if (subEl) subEl.textContent = data.subsystems;

  bodyEl.innerHTML = '';

  if (!animate || prefersReducedMotion()) {
    for (const line of data.lines) {
      bodyEl.appendChild(createConsoleLine(line));
    }
    bodyEl.scrollTop = bodyEl.scrollHeight;
    return;
  }

  let delay = 50;
  for (const line of data.lines) {
    const timer = setTimeout(() => {
      bodyEl.appendChild(createConsoleLine(line));
      bodyEl.scrollTop = bodyEl.scrollHeight;
    }, delay);
    state.cliTimers.push(timer);
    delay += line.type === 'prompt' ? 280 : line.type === 'box' ? 320 : 190;
  }
}

function initCliControls() {
  const buttons = Array.from(document.querySelectorAll('[data-scenario]'));
  const replayBtn = document.getElementById('cliReplayBtn');

  buttons.forEach((btn) => {
    btn.addEventListener('click', () => {
      buttons.forEach((b) => b.setAttribute('aria-checked', String(b === btn)));
      renderCliScenario(btn.dataset.scenario, true);
    });
  });

  replayBtn?.addEventListener('click', () => {
    renderCliScenario(state.cliScenario, true);
  });

  renderCliScenario(state.cliScenario, false);
}

/* ==========================================================================
   4. /trace Four-Level Interactive Inspector
   ========================================================================== */

function renderTraceInspector() {
  const samples = TRACE_SAMPLES[state.lang] || TRACE_SAMPLES['zh-CN'];
  const sample = samples[state.traceLevel] || samples.l0;
  const cmdEl = document.getElementById('traceCmdText');
  const preEl = document.getElementById('tracePreText');
  if (cmdEl) cmdEl.textContent = sample.cmd;
  if (preEl) preEl.textContent = sample.output;
}

function initTraceInspector() {
  const buttons = Array.from(document.querySelectorAll('[data-trace-level]'));
  buttons.forEach((btn) => {
    btn.addEventListener('click', () => {
      state.traceLevel = btn.dataset.traceLevel;
      buttons.forEach((b) => b.setAttribute('aria-checked', String(b === btn)));
      renderTraceInspector();
    });
  });
  renderTraceInspector();
}

/* ==========================================================================
   5. Responsive Command Reference Table
   ========================================================================== */

function renderCommandTable() {
  const tbody = document.getElementById('cmdTableBody');
  const countEl = document.getElementById('cmdCount');
  const tableEl = document.getElementById('cmdTable');
  const dict = I18N[state.lang];
  if (!tbody) return;

  if (tableEl) {
    tableEl.style.setProperty('--label-entry', JSON.stringify(dict.colEntry));
    tableEl.style.setProperty('--label-desc', JSON.stringify(dict.colDesc));
    tableEl.style.setProperty('--label-example', JSON.stringify(dict.colExample));
  }

  const q = state.cmdQuery.trim().toLowerCase();
  const filtered = COMMANDS.filter((item) => {
    const matchCat = state.cmdCategory === 'all' || item.cat === state.cmdCategory;
    if (!matchCat) return false;
    if (!q) return true;
    const desc = item.desc[state.lang].toLowerCase();
    const entry = item.entry[state.lang].toLowerCase();
    return (
      item.cmd.toLowerCase().includes(q) ||
      item.example.toLowerCase().includes(q) ||
      desc.includes(q) ||
      entry.includes(q)
    );
  });

  if (countEl) {
    countEl.textContent = dict.cmdCountTpl
      .replace('{shown}', String(filtered.length))
      .replace('{total}', String(COMMANDS.length));
  }

  tbody.innerHTML = '';

  if (filtered.length === 0) {
    const tr = document.createElement('tr');
    const td = document.createElement('td');
    td.colSpan = 4;
    td.className = 'cmd-empty-cell';
    td.textContent = dict.cmdEmpty;
    tr.appendChild(td);
    tbody.appendChild(tr);
    return;
  }

  for (const item of filtered) {
    const tr = document.createElement('tr');

    const th = document.createElement('th');
    th.scope = 'row';
    const copyBtn = document.createElement('button');
    copyBtn.type = 'button';
    copyBtn.className = 'cmd-copy-btn';
    copyBtn.textContent = item.cmd;
    copyBtn.addEventListener('click', async () => {
      try {
        await copyText(item.copy);
        announce(`${dict.cmdCopied}${item.copy}`);
        const orig = copyBtn.textContent;
        copyBtn.textContent = `${item.copy} (${dict.copiedBtn})`;
        setTimeout(() => {
          copyBtn.textContent = orig;
        }, 1400);
      } catch {
        // Clipboard permission unavailable
      }
    });
    th.appendChild(copyBtn);

    const tdEntry = document.createElement('td');
    tdEntry.className = 'cmd-entry-cell';
    tdEntry.textContent = item.entry[state.lang];

    const tdDesc = document.createElement('td');
    tdDesc.className = 'cmd-desc-cell';
    tdDesc.textContent = item.desc[state.lang];

    const tdEx = document.createElement('td');
    tdEx.className = 'cmd-example-cell';
    const code = document.createElement('code');
    code.textContent = item.example;
    tdEx.appendChild(code);

    tr.append(th, tdEntry, tdDesc, tdEx);
    tbody.appendChild(tr);
  }
}

function initCommandTable() {
  const filterBtns = Array.from(document.querySelectorAll('[data-cat]'));
  const searchInput = document.getElementById('cmdSearchInput');

  filterBtns.forEach((btn) => {
    btn.addEventListener('click', () => {
      state.cmdCategory = btn.dataset.cat;
      filterBtns.forEach((b) => b.setAttribute('aria-checked', String(b === btn)));
      renderCommandTable();
    });
  });

  searchInput?.addEventListener('input', (event) => {
    state.cmdQuery = event.target.value;
    renderCommandTable();
  });

  renderCommandTable();
}

/* ==========================================================================
   6. Quick Start Install Switcher
   ========================================================================== */

function renderInstallSnippet() {
  const dict = I18N[state.lang];
  const method = dict.installMethods[state.installMethod] || dict.installMethods['cli-source'];
  const codeEl = document.getElementById('installCodeText');
  const noteEl = document.getElementById('installNote');
  if (codeEl) codeEl.textContent = method.code;
  if (noteEl) noteEl.textContent = method.note;
}

function initInstallSwitcher() {
  const buttons = Array.from(document.querySelectorAll('[data-install]'));
  const copyBtn = document.getElementById('installCopyBtn');

  buttons.forEach((btn) => {
    btn.addEventListener('click', () => {
      state.installMethod = btn.dataset.install;
      buttons.forEach((b) => b.setAttribute('aria-checked', String(b === btn)));
      renderInstallSnippet();
    });
  });

  copyBtn?.addEventListener('click', async () => {
    const dict = I18N[state.lang];
    const method = dict.installMethods[state.installMethod];
    if (!method) return;
    try {
      await copyText(method.code);
      copyBtn.textContent = dict.copiedBtn;
      announce(dict.installCopiedAnnounce);
      setTimeout(() => {
        copyBtn.textContent = I18N[state.lang].copyBtn;
      }, 1800);
    } catch {
      // Ignore
    }
  });

  renderInstallSnippet();
}

/* ==========================================================================
   7. Native Light-Dismiss Dialogs (MWG light-dismiss-a-dialog + Safari fallback)
   ========================================================================== */

function enableLightDismissFallback(dialog) {
  if ('closedBy' in HTMLDialogElement.prototype) return;
  dialog.addEventListener('click', (event) => {
    if (event.target !== dialog) return;
    const rect = dialog.getBoundingClientRect();
    const isInside =
      rect.top <= event.clientY &&
      event.clientY <= rect.top + rect.height &&
      rect.left <= event.clientX &&
      event.clientX <= rect.left + rect.width;
    if (!isInside) {
      dialog.close();
    }
  });
}

function initDialogs() {
  const lightbox = document.getElementById('lightboxDialog');
  const lightboxImg = document.getElementById('lightboxImg');
  const lightboxCaption = document.getElementById('lightboxCaption');

  const wechatDialog = document.getElementById('wechatDialog');
  const wechatOpenBtn = document.getElementById('wechatOpenBtn');
  const wechatCopyBtn = document.getElementById('wechatCopyBtn');

  if (lightbox) {
    enableLightDismissFallback(lightbox);
    document.querySelectorAll('.zoom-trigger').forEach((trigger) => {
      trigger.addEventListener('click', () => {
        const src = trigger.dataset.zoomSrc;
        const captionKey = trigger.dataset.zoomCaptionKey;
        const imgInside = trigger.querySelector('img');
        if (lightboxImg) {
          lightboxImg.src = src || '';
          lightboxImg.alt = imgInside ? imgInside.alt : '';
        }
        if (lightboxCaption && captionKey) {
          lightboxCaption.textContent = I18N[state.lang][captionKey] || '';
        }
        lightbox.showModal();
      });
    });
  }

  if (wechatDialog) {
    enableLightDismissFallback(wechatDialog);
    wechatOpenBtn?.addEventListener('click', () => {
      wechatDialog.showModal();
    });
    wechatCopyBtn?.addEventListener('click', async () => {
      const accountName = document.getElementById('wechatAccountName')?.textContent || '小火龙AI 手记';
      try {
        await copyText(accountName);
        const dict = I18N[state.lang];
        wechatCopyBtn.textContent = dict.copiedBtn;
        announce(dict.wechatCopiedAnnounce);
        setTimeout(() => {
          wechatCopyBtn.textContent = I18N[state.lang].wechatCopy;
        }, 1800);
      } catch {
        // Ignore
      }
    });
  }

  document.querySelectorAll('[data-dialog-close]').forEach((btn) => {
    btn.addEventListener('click', () => {
      btn.closest('dialog')?.close();
    });
  });
}

/* ==========================================================================
   8. Bilingual i18n Engine
   ========================================================================== */

function applyLanguage(lang, { notify = false } = {}) {
  if (!I18N[lang]) return;
  state.lang = lang;
  const dict = I18N[lang];

  document.documentElement.lang = lang;
  document.title = dict.metaTitle;

  const metaDesc = document.querySelector('meta[name="description"]');
  if (metaDesc) metaDesc.setAttribute('content', dict.metaDesc);

  document.querySelectorAll('[data-i18n]').forEach((el) => {
    const key = el.dataset.i18n;
    if (dict[key] !== undefined) el.textContent = dict[key];
  });

  document.querySelectorAll('[data-i18n-aria]').forEach((el) => {
    const key = el.dataset.i18nAria;
    if (dict[key] !== undefined) el.setAttribute('aria-label', dict[key]);
  });

  document.querySelectorAll('[data-i18n-alt]').forEach((el) => {
    const key = el.dataset.i18nAlt;
    if (dict[key] !== undefined) el.setAttribute('alt', dict[key]);
  });

  document.querySelectorAll('[data-i18n-placeholder]').forEach((el) => {
    const key = el.dataset.i18nPlaceholder;
    if (dict[key] !== undefined) el.setAttribute('placeholder', dict[key]);
  });

  document.querySelectorAll('[data-lang]').forEach((btn) => {
    btn.setAttribute('aria-pressed', String(btn.dataset.lang === lang));
  });

  localStorage.setItem(STORAGE_LANG_KEY, lang);

  renderTraceInspector();
  renderCliScenario(state.cliScenario, false);
  renderCommandTable();
  renderInstallSnippet();

  window.dispatchEvent(new CustomEvent('xhlcli:langchange', { detail: { lang } }));
  if (notify) {
    announce(dict.langAnnounce);
  }
}

function initLanguageSwitch() {
  document.querySelectorAll('[data-lang]').forEach((btn) => {
    btn.addEventListener('click', () => {
      if (btn.dataset.lang !== state.lang) {
        applyLanguage(btn.dataset.lang, { notify: true });
      }
    });
  });

  applyLanguage(detectInitialLang(), { notify: false });
}

/* ==========================================================================
   Bootstrap
   ========================================================================== */

document.addEventListener('DOMContentLoaded', () => {
  initLanguageSwitch();
  initNavbar();
  initWorkbenchTabs();
  initCliControls();
  initTraceInspector();
  initCommandTable();
  initInstallSwitcher();
  initDialogs();
});
