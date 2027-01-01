const el = (id) => document.getElementById(id);
const sek = (n) => new Intl.NumberFormat('sv-SE', { style: 'currency', currency: 'SEK' }).format(n / 100);
const date = (s) => new Date(s).toLocaleString('en-GB', { timeZone: 'Europe/Stockholm' });
const labels = {
  groceries: 'Groceries',
  fun: 'Fun',
  household: 'Household',
  miscellaneous: 'Miscellaneous',
  buffer: 'Buffer',
  fixed: 'Fixed reservation left',
};
let token = '',
  counter = 0;
function lock() {
  token = '';
  counter++;
  el('login').reset();
  el('pair').hidden = false;
  el('dashboard').hidden = true;
  el('lock').hidden = true;
  el('error').textContent = '';
  el('token').focus();
}
async function load() {
  const run = ++counter;
  try {
    const response = await fetch(
      '/v1/summary' + (el('period').value ? '?month=' + encodeURIComponent(el('period').value) : ''),
      { headers: { Authorization: 'Bearer ' + token }, cache: 'no-store' },
    );
    if (run !== counter) return;
    if (response.status === 401) {
      lock();
      el('error').textContent = 'Check your pairing token.';
      return;
    }
    if (!response.ok) throw Error();
    const d = await response.json();
    if (run !== counter) return;
    el('error').textContent = '';
    el('period').value = d.month;
    el('pair').hidden = true;
    el('dashboard').hidden = false;
    el('lock').hidden = false;
    el('remaining').textContent = sek(d.remaining);
    el('remaining').classList.toggle('over', d.remaining < 0);
    el('bar').style.width =
      Math.max(0, Math.min(100, (d.remaining / Math.max(d.total - d.reserved, 1)) * 100)) + '%';
    el('pace').textContent = d.daysLeft
      ? sek(d.daily) + ' per day · ' + sek(d.weekly) + ' over the next ' + Math.min(7, d.daysLeft) + ' days'
      : 'Month closed';
    el('basis').textContent = sek(d.total) + ' monthly budget · ' + sek(d.reserved) + ' reserved for bills';
    el('spent').textContent = sek(d.spent);
    el('unassigned').textContent = sek(d.unknown);
    el('safe').textContent = d.safe === null ? 'No snapshot' : sek(d.safe);
    el('categories').replaceChildren(
      ...Object.entries(labels).map(([key, label]) => {
        const row = document.createElement('div'),
          value = document.createElement('b');
        row.className = 'item';
        row.textContent = label;
        value.textContent = sek(d.left[key]);
        if (d.left[key] < 0) value.className = 'over';
        row.append(value);
        return row;
      }),
    );
    el('status').textContent =
      d.pending + ' pending in this month · ' + d.reviewCount + ' statement rows to review across all months';
    el('fresh').textContent =
      (d.lastSync ? 'Last phone sync ' + date(d.lastSync) : 'No phone sync yet') +
      (d.cashAsOf ? ' · Cash snapshot ' + date(d.cashAsOf) : '');
  } catch {
    if (run === counter) el('error').textContent = 'Could not refresh. Figures may be out of date.';
  }
}
el('login').onsubmit = (e) => {
  e.preventDefault();
  token = el('token').value.trim();
  el('token').value = '';
  load();
};
el('lock').onclick = lock;
el('period').onchange = load;
el('refresh').onclick = load;
setInterval(() => {
  if (token && !document.hidden) load();
}, 30000);
