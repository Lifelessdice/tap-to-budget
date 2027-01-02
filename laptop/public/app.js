export function parseAmount(text) {
  const trimmed = text.trim();
  const match = /^(\d+|\d{1,3}(?:[ \u00a0\u202f]\d{3})+)(?:[,.](\d{1,2}))?$/.exec(trimmed);
  if (!match) return null;
  const whole = Number(match[1].replace(/[ \u00a0\u202f]/g, ''));
  const fraction = Number((match[2] ?? '').padEnd(2, '0'));
  const amount = whole * 100 + fraction;
  return amount > 0 && amount <= 1_000_000_000_000 ? amount : null;
}

export function outlook(d, today) {
  const [year, month] = d.month.split('-').map(Number);
  const days = new Date(Date.UTC(year, month, 0)).getUTCDate();
  const currentMonth = today.slice(0, 7);
  const phase = d.month < currentMonth ? 'past' : d.month > currentMonth ? 'future' : 'current';
  const elapsed = phase === 'current' ? Number(today.slice(-2)) : phase === 'past' ? days : 0;
  const budget = d.total - d.reserved;
  const used = budget - d.remaining;
  const target = Math.floor((budget * elapsed) / days);
  const projected =
    phase === 'current' && elapsed >= 3 && used > 0 ? Math.floor(budget - (used * days) / elapsed) : null;
  return { phase, days, elapsed, used, target, projected };
}

export function preview(d, amountMinor, category) {
  const { daysLeft } = d;
  const remaining = d.remaining - amountMinor;
  const categoryLeft = category === 'unknown' ? null : d.left[category] - amountMinor;
  const daily = daysLeft ? Math.floor(Math.max(0, remaining) / daysLeft) : 0;
  const weekly = daysLeft ? Math.floor((Math.max(0, remaining) * Math.min(7, daysLeft)) / daysLeft) : 0;
  const safe = d.safe === null ? null : Math.max(0, d.safe - amountMinor);
  const safeDaily = safe === null || !daysLeft ? null : Math.floor(safe / daysLeft);
  const safeWeekly =
    safe === null || !daysLeft ? null : Math.floor((safe * Math.min(7, daysLeft)) / daysLeft);
  return { remaining, categoryLeft, daily, weekly, safe, safeDaily, safeWeekly };
}

const categoryLabels = {
  groceries: 'Groceries',
  fun: 'Fun',
  household: 'Household',
  miscellaneous: 'Other',
  buffer: 'Buffer',
  fixed: 'Fixed bills',
  unknown: 'Uncategorised',
};

export function categorySpending(summary) {
  if (!summary.spentByCategory) return null;
  const categories = Object.entries(categoryLabels).map(([key, label]) => ({
    key,
    label,
    spent: key === 'unknown' ? summary.unknown : summary.spentByCategory[key],
    left: key === 'unknown' ? null : summary.left[key],
  }));
  if (!categories.every(({ spent }) => Number.isSafeInteger(spent))) return null;
  const positive = categories.filter(({ spent }) => spent > 0);
  const total = positive.reduce((sum, { spent }) => sum + spent, 0);
  let previous = 0;
  const slices = positive.map(({ key, label, spent }) => {
    const start = (previous / total) * 100;
    previous += spent;
    const length = (previous / total) * 100 - start;
    return { key, label, spent, start, length };
  });
  return { categories, total, slices };
}

if (typeof document !== 'undefined') startDashboard();

function startDashboard() {
  const el = (id) => document.getElementById(id);
  const currency = new Intl.NumberFormat('sv-SE', { style: 'currency', currency: 'SEK' });
  const sek = (n) => currency.format(n / 100);
  const calendar = new Intl.DateTimeFormat('sv-SE', { timeZone: 'Europe/Stockholm' });
  const date = (s) => new Date(s).toLocaleString('en-GB', { timeZone: 'Europe/Stockholm' });
  const original = el('dashboard').cloneNode(true);
  const deviceKey = 'ttb.dashboardDevice.v1';
  const sessionUrl = '/v1/dashboard/session';
  let token = '',
    device = '',
    requestId = '',
    counter = 0,
    snapshot = null,
    pinnedMonth = '',
    selectedCategory = '';
  function money(id, value) {
    el(id).textContent = sek(value);
    el(id).classList.toggle('over', value < 0);
  }
  function storedDevice() {
    try {
      return localStorage.getItem(deviceKey) ?? '';
    } catch {
      return '';
    }
  }
  function forget(id) {
    try {
      if (id && storedDevice() === id) localStorage.removeItem(deviceKey);
    } catch {
      // The server also revokes access when Lock is used.
    }
  }
  function resetView() {
    token = '';
    device = '';
    requestId = '';
    el('local-approval').open = false;
    el('approval-command').textContent = '';
    counter++;
    snapshot = null;
    pinnedMonth = '';
    selectedCategory = '';
    el('login').reset();
    el('opening').hidden = true;
    el('dashboard').replaceWith(original.cloneNode(true));
    el('pair').hidden = false;
    el('lock').hidden = true;
    el('error').textContent = '';
    el('token').focus();
  }
  function lock() {
    const id = device;
    forget(id);
    resetView();
    if (!id) return;
    const run = counter;
    fetch(sessionUrl, {
      method: 'DELETE', headers: { 'X-Dashboard-Device': id },
      redirect: 'error', keepalive: true,
    }).then((response) => {
      if (!response.ok && response.status !== 401) throw Error();
    }).catch(() => {
      if (run === counter) el('error').textContent = 'Locked locally. The laptop could not confirm sign-out.';
    });
  }
  function clearPlan() {
    el('amount').value = '';
    el('category').value = 'unknown';
    updatePlan();
  }
  function duration(days) {
    return days === 1 ? 'Today' : 'Next ' + Math.min(days, 7) + ' days';
  }
  function updatePlan() {
    const d = snapshot;
    const field = el('amount');
    const alert = el('plan-message');
    el('after').hidden = true;
    field.removeAttribute('aria-invalid');
    alert.classList.remove('over');
    alert.textContent = '';
    if (!d || !field.value.trim() || !d.daysLeft) return;
    const amount = parseAmount(field.value);
    if (amount === null) {
      alert.textContent = 'Enter a positive SEK amount with up to two decimals.';
      field.setAttribute('aria-invalid', 'true');
      alert.classList.add('over');
      return;
    }
    const category = el('category').value;
    const p = preview(d, amount, category);
    money('after-total', p.remaining);
    el('after-row').hidden = p.categoryLeft === null;
    if (p.categoryLeft !== null) {
      el('after-label').textContent = categoryLabels[category] + ' left';
      money('after-category', p.categoryLeft);
    }
    money('after-daily', p.daily);
    el('after-duration').textContent = duration(d.daysLeft);
    money('after-weekly', p.weekly);
    const usesCash =
      d.safe !== null &&
      d.cashAsOf &&
      Date.parse(d.cashAsOf) <= Date.now() &&
      d.month === calendar.format(new Date()).slice(0, 7);
    const warnings = [];
    if (p.remaining < 0) warnings.push('Over the monthly budget by ' + sek(-p.remaining) + '.');
    if (p.categoryLeft < 0) warnings.push('Over the category limit by ' + sek(-p.categoryLeft) + '.');
    if (usesCash && amount > d.safe && amount <= d.remaining)
      warnings.push('Above the cash-adjusted limit by ' + sek(amount - d.safe) + '.');
    alert.textContent = warnings.join(' ');
    alert.classList.toggle('over', warnings.length > 0);
    el('after-cash').textContent = usesCash
      ? 'After cash reserves · ' +
        sek(p.safe) +
        ' left · ' +
        sek(p.safeDaily) +
        ' daily · ' +
        sek(p.safeWeekly) +
        ' over ' +
        Math.min(d.daysLeft, 7) +
        (d.daysLeft === 1 ? ' day' : ' days')
      : 'Budget only. Available cash is unverified for this month.';
    el('after').hidden = false;
  }
  function renderCategories(d) {
    const list = el('categories');
    const chart = el('category-chart');
    const model = categorySpending(d);
    chart.hidden = !model;
    el('category-columns').hidden = !model;
    if (!model) {
      list.onclick = null;
      list.replaceChildren(
        ...Object.entries(categoryLabels).filter(([key]) => key !== 'unknown').map(([key, label]) => {
          const row = document.createElement('div');
          const value = document.createElement('b');
          row.className = 'item';
          row.textContent = key === 'fixed' ? 'Fixed reservation left' : label;
          value.textContent = sek(d.left[key]);
          value.classList.toggle('over', d.left[key] < 0);
          row.append(value);
          return row;
        }),
      );
      return;
    }

    const arcs = el('category-arcs');
    const focusedKey = list.contains(document.activeElement) ? document.activeElement.dataset.category : null;
    const buttons = model.categories.map(({ key, label, left }) => {
      const button = document.createElement('button');
      const name = document.createElement('span');
      const dot = document.createElement('span');
      const value = document.createElement('b');
      button.type = 'button';
      button.className = 'category-row';
      button.dataset.category = key;
      button.setAttribute('aria-controls', 'category-detail');
      button.setAttribute('aria-label', left === null ? label : label + ', ' + sek(left) + ' left');
      dot.className = 'category-dot';
      dot.setAttribute('aria-hidden', 'true');
      dot.classList.toggle('no-slice', !model.slices.some((slice) => slice.key === key));
      name.textContent = label;
      value.textContent = left === null ? '—' : sek(left);
      value.classList.toggle('over', left < 0);
      button.append(dot, name, value);
      return button;
    });
    const svgNs = 'http://www.w3.org/2000/svg';
    const circles = model.slices.map(({ key, label, spent, start, length }) => {
      const circle = document.createElementNS(svgNs, 'circle');
      const title = document.createElementNS(svgNs, 'title');
      circle.dataset.category = key;
      circle.setAttribute('cx', '60');
      circle.setAttribute('cy', '60');
      circle.setAttribute('r', '48');
      circle.setAttribute('pathLength', '100');
      circle.setAttribute('stroke-dasharray', length + ' 100');
      circle.setAttribute('stroke-dashoffset', -start);
      title.textContent = label + ' · ' + sek(spent) + ' net spent';
      circle.append(title);
      return circle;
    });
    function updateSelection() {
      const category = model.categories.find(({ key }) => key === selectedCategory);
      el('category-selection').textContent = category ? category.label + ' · net spent' : 'Positive category total';
      money('category-spent', category?.spent ?? model.total);
      el('category-left').textContent = category
        ? category.left === null
          ? 'No category allocation'
          : sek(category.left) + (category.key === 'fixed' ? ' reservation left' : ' budget left')
        : 'Select a category for details.';
      el('category-left').classList.toggle('over', category?.left < 0);
      for (const button of buttons) {
        button.setAttribute('aria-pressed', String(button.dataset.category === selectedCategory));
      }
      for (const circle of circles) {
        circle.classList.toggle('dimmed', Boolean(category) && circle.dataset.category !== selectedCategory);
      }
    }
    function select(event) {
      const key = event.target.closest('[data-category]')?.dataset.category;
      if (!key) return;
      selectedCategory = selectedCategory === key ? '' : key;
      updateSelection();
    }

    arcs.replaceChildren(...circles);
    list.replaceChildren(...buttons);
    list.onclick = arcs.onclick = select;
    el('category-explain').textContent = model.slices.length
      ? 'Slices show positive net spending after refunds. Select a category below to see zero spending or net credits.'
      : 'No positive net spending. Select a category below to see zero spending or net credits.';
    updateSelection();
    buttons.find((button) => button.dataset.category === focusedKey)?.focus({ preventScroll: true });
  }
  function render(d) {
    const now = new Date();
    const today = calendar.format(now);
    const o = outlook(d, today);
    const current = o.phase === 'current';
    const closed = o.phase === 'past';
    if (snapshot?.month !== d.month) {
      clearPlan();
      selectedCategory = '';
    }
    snapshot = d;
    el('period').value = d.month;
    el('today').hidden = current;
    el('pair').hidden = true;
    el('dashboard').hidden = false;
    el('numbers').hidden = false;
    el('lock').hidden = false;
    money('remaining', d.remaining);
    el('days').textContent = closed
      ? 'Month closed'
      : !current
        ? 'Planned month'
        : d.daysLeft + (d.daysLeft === 1 ? ' day left' : ' days left');
    el('bar').style.width =
      Math.max(0, Math.min(100, (d.remaining / Math.max(d.total - d.reserved, 1)) * 100)) + '%';
    el('basis').textContent = sek(d.total) + ' monthly budget · ' + sek(d.reserved) + ' reserved for bills';
    el('pace').hidden = closed;
    money('daily', d.daily);
    el('duration').textContent = current ? duration(d.daysLeft) : 'First 7 days';
    money('weekly', d.weekly);
    const above = o.used > o.target;
    const over = d.remaining < 0;
    el('trend').textContent = closed
      ? 'Final'
      : !current
        ? 'Upcoming'
        : over
          ? 'Over budget'
          : !d.count
            ? 'No entries'
            : above
              ? 'Above pace'
              : o.used === o.target
                ? 'On pace'
                : 'Below pace';
    el('trend').classList.toggle('over', over || (current && above));
    money('used', o.used);
    el('target-row').hidden = !current;
    money('target', o.target);
    el('forecast-label').textContent = closed
      ? 'Closing budget'
      : !current
        ? 'Planned variable budget'
        : 'Estimated month-end budget left';
    const projected = closed ? d.remaining : !current ? d.total - d.reserved : o.projected;
    if (projected === null) {
      el('forecast').textContent = '—';
      el('forecast').classList.remove('over');
    } else money('forecast', projected);
    el('explain').textContent = closed
      ? 'Based on recorded spending and bill reservations.'
      : !current
        ? 'Based on the selected month’s plan. Cash limits apply to the current month.'
        : o.elapsed < 3
          ? 'Estimates start on day three with positive net variable spending.'
          : projected === null
            ? 'An estimate appears after net variable spending is positive.'
            : 'Assumes the same net pace over all ' +
              o.days +
              ' days, based on ' +
              o.elapsed +
              ' days including today. Excludes spending covered by reserved bills.';
    money('groceries', d.left.groceries);
    money('fun', d.left.fun);
    money('spent', d.spent);
    money('unassigned', d.unknown);
    renderCategories(d);
    const futureCash = Boolean(d.cashAsOf) && Date.parse(d.cashAsOf) > now.getTime();
    el('safe').textContent = !current
      ? 'Current month only'
      : futureCash
        ? 'Check snapshot date'
        : d.safe === null || !d.cashAsOf
          ? 'No snapshot'
          : sek(d.safe);
    if (current && d.cashAsOf && !futureCash && d.safe !== null) {
      const age = Math.floor((now.getTime() - Date.parse(d.cashAsOf)) / 3600000);
      const when =
        age < 0
          ? 'Future timestamp'
          : age < 1
            ? 'Under an hour old'
            : age < 24
              ? age + (age === 1 ? ' hour old' : ' hours old')
              : Math.floor(age / 24) + (age < 48 ? ' day old' : ' days old');
      el('cash-detail').textContent =
        sek(d.safeDaily) +
        ' daily · ' +
        sek(d.safeWeekly) +
        ' for ' +
        Math.min(d.daysLeft, 7) +
        (d.daysLeft === 1 ? ' day' : ' days') +
        '. Capped by the budget after obligations and protected savings. Snapshot ' +
        date(d.cashAsOf) +
        ' Stockholm time · ' +
        when +
        '.';
    } else {
      el('cash-detail').textContent =
        current && futureCash
          ? 'This snapshot is dated in the future. Cash limits are hidden.'
          : current
            ? 'Budget limits do not confirm available cash. A private cash snapshot is needed to account for obligations and protected savings.'
            : 'The cash snapshot applies only to the current month.';
    }
    el('amount').disabled = el('category').disabled = el('clear').disabled = closed;
    updatePlan();
    if (closed) el('plan-message').textContent = 'Choose this month or a future month to plan a purchase.';
    el('status').textContent =
      d.pending + ' pending this month · ' + d.reviewCount + ' statement rows to review across all months';
    el('fresh').textContent = d.lastSync
      ? 'Last phone sync ' + date(d.lastSync) + ' Stockholm time'
      : 'No phone sync yet';
  }

  async function load(notice = '') {
    if (!token && !device) return;
    const run = ++counter;
    try {
      const path = device ? '/v1/dashboard/summary' : '/v1/summary';
      const response = await fetch(
        path + (pinnedMonth ? '?month=' + encodeURIComponent(pinnedMonth) : ''),
        {
          headers: device ? { 'X-Dashboard-Device': device } : { Authorization: 'Bearer ' + token },
          cache: 'no-store',
          redirect: 'error',
          signal: AbortSignal.timeout(15000),
        },
      );
      if (run !== counter) return;
      if (response.status === 401) {
        const saved = device;
        forget(saved);
        if (saved && token) {
          device = '';
          return load('Opened once. This browser did not accept remembered access.');
        }
        resetView();
        el('error').textContent = saved ? 'Remembered access ended. Enter your pairing token again.' : 'Check your pairing token.';
        return;
      }
      if (!response.ok) throw Error();
      const d = await response.json();
      if (run !== counter) return;
      if (device) token = '';
      el('opening').hidden = true;
      render(d);
      el('error').textContent = notice;
    } catch {
      if (run !== counter) return;
      if (el('dashboard').hidden) {
        resetView();
        el('error').textContent = 'Could not reach your laptop. Retry by reloading the page.';
      } else {
        el('error').textContent = 'Could not refresh. Figures may be out of date.';
      }
    }
  }
  function chooseMonth(value) {
    pinnedMonth = value === calendar.format(new Date()).slice(0, 7) ? '' : value;
    el('numbers').hidden = true;
    el('today').hidden = false;
    snapshot = null;
    clearPlan();
    load();
  }
  function wireLayout() {
    const panel = el('layout-choices');
    const toggle = el('layout-toggle');
    const choices = Array.from(panel.querySelectorAll('input[data-panel]'));
    const key = 'ttb.hiddenPanels.v1';
    let hidden = [];
    try {
      hidden = (localStorage.getItem(key) ?? '').split(',');
    } catch {
      // A private browser can deny storage. Controls still work for this tab.
    }
    for (const box of choices) {
      box.checked = !hidden.includes(box.dataset.panel);
      el(box.dataset.panel).hidden = !box.checked;
    }
    toggle.onclick = () => {
      panel.hidden = !panel.hidden;
      toggle.setAttribute('aria-expanded', String(!panel.hidden));
    };
    panel.onkeydown = (event) => {
      if (event.key === 'Escape') {
        toggle.click();
        toggle.focus();
      }
    };
    panel.onchange = () => {
      for (const box of choices) el(box.dataset.panel).hidden = !box.checked;
      if (el('planner').hidden) clearPlan();
      const names = choices.filter((box) => !box.checked).map((box) => box.dataset.panel);
      try {
        localStorage.setItem(key, names.join(','));
      } catch {
        // Keep this tab's layout without persisting it.
      }
    };
  }
  function prepareDashboard() {
    el('pair').hidden = true;
    el('opening').hidden = false;
    el('error').textContent = '';
    wireLayout();
    el('period').onchange = (event) => chooseMonth(event.target.value);
    el('today').onclick = () => chooseMonth('');
    el('refresh').onclick = () => load();
    el('amount').oninput = el('category').onchange = updatePlan;
    el('clear').onclick = () => {
      clearPlan();
      el('amount').focus();
    };
  }
  function newDevice() {
    return btoa(String.fromCharCode(...crypto.getRandomValues(new Uint8Array(32))))
      .replaceAll('+', '-').replaceAll('/', '_').replace(/=+$/, '');
  }
  async function signIn(localId = '') {
    const remember = localId || el('remember').checked;
    token = localId ? '' : el('token').value.trim();
    el('token').value = '';
    if (!token && !localId) {
      el('error').textContent = 'Enter your pairing token.';
      return;
    }
    prepareDashboard();
    if (!remember) return load();
    const run = ++counter;
    try {
      // The origin identifier alone grants no access. The session cookie stays HttpOnly.
      const id = localId || newDevice();
      const headers = { 'X-Dashboard-Device': id };
      if (token) headers.Authorization = 'Bearer ' + token;
      const response = await fetch(sessionUrl, {
        method: 'POST',
        headers,
        redirect: 'error', signal: AbortSignal.timeout(15000),
      });
      if (run !== counter) return;
      if (response.status === 401) {
        if (localId) {
          el('opening').hidden = true;
          el('pair').hidden = false;
          el('error').textContent = 'Approval missing or expired. Approve the command above and try again.';
          return;
        }
        resetView();
        el('error').textContent = 'Check your pairing token.';
        return;
      }
      if (!response.ok) throw Error();
      localStorage.setItem(deviceKey, id);
      device = id;
      requestId = '';
      el('local-approval').open = false;
    } catch {
      if (run !== counter) return;
      if (localId) {
        resetView();
        el('error').textContent = 'Could not pair. Check the connection and browser storage settings.';
        return;
      }
      return load('Opened once. Remembered access is unavailable in this browser.');
    }
    return load();
  }
  function reopen() {
    device = storedDevice();
    if (device) {
      prepareDashboard();
      load();
    }
  }
  el('login').onsubmit = (e) => {
    e.preventDefault();
    signIn();
  };
  if (['127.0.0.1', 'localhost', '[::1]'].includes(location.hostname) && crypto.subtle) {
    const approval = el('local-approval');
    approval.hidden = false;
    approval.ontoggle = async () => {
      el('approval-command').textContent = '';
      el('redeem').disabled = true;
      requestId = '';
      if (!approval.open) return;
      const id = newDevice();
      requestId = id;
      const hash = await crypto.subtle.digest('SHA-256', new TextEncoder().encode(id));
      if (id !== requestId || !approval.open) return;
      const code = Array.from(new Uint8Array(hash, 0, 12), (n) => n.toString(16).padStart(2, '0')).join('');
      el('approval-command').textContent = 'npm --prefix laptop run budget -- approve-browser ' + code;
      el('redeem').disabled = false;
    };
    el('redeem').onclick = () => { if (requestId) signIn(requestId); };
  }
  el('lock').onclick = lock;
  window.addEventListener('pagehide', resetView);
  window.addEventListener('pageshow', (event) => { if (event.persisted) reopen(); });
  window.addEventListener('storage', (event) => {
    if (device && (event.key === deviceKey || event.key === null) && storedDevice() !== device) resetView();
  });
  reopen();
  setInterval(() => {
    if ((token || device) && !document.hidden && !el('dashboard').hidden) load();
  }, 30000);
}
