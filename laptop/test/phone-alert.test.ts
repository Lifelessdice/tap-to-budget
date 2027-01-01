import test from 'node:test';
import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import { runInNewContext } from 'node:vm';

const source = await readFile(new URL('../lab/phone/post.js', import.meta.url), 'utf8');
type AlertOptions = NotificationOptions & { renotify?: boolean };

function page(permission: 'granted' | 'denied', active = false) {
  let click: (() => Promise<void>) | undefined;
  let registrations = 0;
  const notifications: { title: string; options: AlertOptions }[] = [];
  const post = {
    disabled: false, textContent: '',
    addEventListener(_event: string, handler: () => Promise<void>) { click = handler; },
  };
  const feedback = { textContent: '' };
  const registration = {
    async getNotifications() {
      return active ? notifications.map(({ options }) => ({ data: options.data })) : [];
    },
    async showNotification(title: string, options: AlertOptions) {
      notifications.push({ title, options });
    },
  };
  runInNewContext(source, {
    document: { getElementById: (id: string) => id === 'post' ? post : feedback },
    window: { isSecureContext: true, Notification: { permission } },
    Notification: { permission },
    navigator: { serviceWorker: {
      async register() { registrations++; return registration; },
      ready: Promise.resolve(registration),
    } },
    setTimeout, clearTimeout, Date,
  });
  assert.ok(click);
  return { click, post, feedback, notifications, registrations: () => registrations };
}

test('each tap requests a new alert and enables the button again', async () => {
  const app = page('granted');
  for (let i = 0; i < 2; i++) {
    await app.click();
    assert.equal(app.post.disabled, false);
    assert.equal(app.notifications.length, i + 1);
    assert.match(app.feedback.textContent, /no active test alert/);
  }
  const [first, second] = app.notifications;
  assert.ok(first.options.tag);
  assert.equal(second.options.tag, first.options.tag);
  for (const { options } of app.notifications) {
    assert.equal(options.renotify, true);
    assert.notEqual(options.silent, true);
  }
});

test('the browser reports the current test notification as active', async () => {
  const app = page('granted', true);
  await app.click();
  assert.match(app.feedback.textContent, /lists TEST MARKET as active/);
});

test('denied site permission never registers or posts', async () => {
  const app = page('denied');
  await app.click();
  assert.equal(app.registrations(), 0);
  assert.equal(app.notifications.length, 0);
  assert.equal(app.post.disabled, false);
});
