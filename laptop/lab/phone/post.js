const post = document.getElementById('post');
const feedback = document.getElementById('feedback');
const tag = 'tap-to-budget-capture-check';

// One local notification, only after a tap. No push subscription or sync request.
post.addEventListener('click', async () => {
  if (post.disabled) return;
  post.disabled = true;
  let timer;
  let stage = 'prepare notifications';
  try {
    if (!window.isSecureContext || !('Notification' in window) || !('serviceWorker' in navigator)) {
      feedback.textContent = 'Open this private HTTPS link in a regular Chrome tab on your phone.';
      return;
    }
    const permission = Notification.permission === 'default'
      ? await Notification.requestPermission()
      : Notification.permission;
    if (permission !== 'granted') {
      feedback.textContent = permission === 'denied'
        ? 'No alert sent. Chrome blocked notifications for this site. Check the permissions below.'
        : 'No alert sent. Permission was skipped. Tap again to allow notifications for this site.';
      return;
    }
    feedback.textContent = 'Preparing the test alert…';
    stage = 'start the notification service';
    const ready = navigator.serviceWorker.register('/lab/phone/worker.js', { scope: '/lab/phone/' })
      .then(() => navigator.serviceWorker.ready);
    const registration = await Promise.race([
      ready,
      new Promise((_, reject) => { timer = setTimeout(reject, 10000); }),
    ]);
    clearTimeout(timer);
    stage = 'send the alert';
    const attempt = Date.now();
    await registration.showNotification('Card purchase: TEST MARKET', {
      body: 'Tap to Budget capture check. No money spent.',
      tag,
      renotify: true,
      data: { attempt },
    });
    post.textContent = 'Send again';
    feedback.textContent = 'Chrome accepted the request. Swipe down to check for TEST MARKET.';
    if (registration.getNotifications) {
      const alerts = await registration.getNotifications({ tag }).catch(() => null);
      if (alerts) {
        feedback.textContent = alerts.some((alert) => alert.data?.attempt === attempt)
          ? 'Chrome lists TEST MARKET as active. Swipe down to confirm you can see it.'
          : 'Chrome accepted the request but found no active test alert. If you saw nothing, check the permissions below.';
      }
    }
  } catch {
    feedback.textContent = 'Chrome could not ' + stage + '. Check the site permissions and your Tailscale connection.';
  } finally {
    clearTimeout(timer);
    post.disabled = false;
  }
});
