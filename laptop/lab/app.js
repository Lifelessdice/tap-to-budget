const element = (id) => document.getElementById(id);
const currency = new Intl.NumberFormat('sv-SE', { style: 'currency', currency: 'SEK' });
const money = (ore) => currency.format(ore / 100);
const actionLabels = {
  purchase: 'Payment',
  categorise: 'Assign groceries',
  retry: 'Retry sync',
  reset: 'Reset demo',
};

let version = -1;
let actionQueue = Promise.resolve();

function render(state) {
  if (state.version <= version) return;
  version = state.version;
  const { summary, events } = state;
  element('remaining').textContent = money(summary.remaining);
  element('groceries').textContent = money(summary.left.groceries);
  element('unknown').textContent = money(summary.unknown);
  element('count').textContent = summary.count;
  document.querySelector('[data-action="categorise"]').disabled = !summary.unknown;
  document.querySelector('[data-action="retry"]').disabled = !summary.count;
  document.querySelector('[data-action="purchase"]').disabled = summary.count >= 100;

  const latest = element('latest');
  if (events.length) {
    const event = events[1]?.method === 'POST' ? events[1] : events[0];
    const label = document.createElement('strong');
    label.textContent = event.method === 'POST' ? 'Last sync' : 'Latest request';
    latest.replaceChildren(label, ` · ${event.method} ${event.path} · HTTP ${event.status} · ${event.ms} ms`);
  } else {
    latest.textContent = 'Waiting for the first request.';
  }

  const rows = events.map((event) => {
    const row = document.createElement('tr');
    const time = document.createElement('time');
    time.dateTime = event.at;
    time.title = event.at;
    time.textContent = event.at.slice(11, 23) + ' UTC';
    row.insertCell().append(time);
    row.insertCell().textContent = actionLabels[event.action] ?? event.action ?? '—';
    row.insertCell().textContent = `${event.method} ${event.path}`;
    const status = row.insertCell();
    status.textContent = event.status;
    status.dataset.error = event.status >= 400;
    row.insertCell().textContent = `${event.ms} ms`;
    return row;
  });
  element('events').replaceChildren(...rows);
}

async function requestState(url, options) {
  const response = await fetch(url, options);
  if (!response.ok) throw new Error(`HTTP ${response.status}`);
  render(await response.json());
}

for (const button of document.querySelectorAll('button[data-action]')) {
  button.addEventListener('click', () => {
    actionQueue = actionQueue.then(async () => {
      const feedback = element('feedback');
      feedback.textContent = '';
      try {
        await requestState('/lab/action', {
          method: 'POST',
          headers: { 'Content-Type': 'application/json' },
          body: JSON.stringify({ action: button.dataset.action }),
        });
      } catch (error) {
        feedback.textContent = `${button.textContent} failed (${error.message}). Check the log before trying again.`;
      }
    });
  });
}

const connection = element('connection');
const stream = new EventSource('/lab/events');
stream.onopen = () => {
  connection.textContent = 'Live';
  connection.dataset.live = 'true';
};
stream.onerror = () => {
  connection.textContent = stream.readyState === EventSource.CLOSED ? 'Disconnected' : 'Reconnecting';
  connection.dataset.live = 'false';
};
stream.onmessage = (message) => render(JSON.parse(message.data));

requestState('/lab/state').catch(() => {
  if (version === -1 && stream.readyState !== EventSource.OPEN) {
    connection.textContent = 'Waiting for API';
  }
});
