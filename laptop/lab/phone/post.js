const post = document.getElementById('post');
const feedback = document.getElementById('feedback');

// One local notification, only after a tap. No push subscription or sync request.
post.addEventListener('click', async () => {
  if (post.disabled) return;
  post.disabled = true;
  let posted = false;
  let timer;
  try {
    if (!window.isSecureContext || !('Notification' in window) || !('serviceWorker' in navigator)) {
      feedback.textContent = 'Open this private HTTPS link in a regular Chrome tab on your phone.';
      return;
    }
    const permission = Notification.permission === 'default'
      ? await Notification.requestPermission()
      : Notification.permission;
    if (permission !== 'granted') {
      feedback.textContent = 'No alert sent. Chrome needs notification permission for this site. Remove Chrome from Allowed sources if you stop here.';
      return;
    }
    feedback.textContent = 'Preparing the test alert…';
    await navigator.serviceWorker.register('/lab/phone/worker.js', { scope: '/lab/phone/' });
    const registration = await Promise.race([
      navigator.serviceWorker.ready,
      new Promise((_, reject) => { timer = setTimeout(reject, 10000); }),
    ]);
    await registration.showNotification('Card purchase: TEST MARKET', {
      body: 'Tap to Budget capture check. No money spent.',
      tag: 'tap-to-budget-capture-check',
      silent: true,
    });
    posted = true;
    post.textContent = 'Alert requested';
    feedback.textContent = 'Check your notification shade for TEST MARKET. Remove Chrome from Allowed sources, then check Purchases.';
  } catch {
    feedback.textContent = 'Chrome could not post the alert. Check site notification permissions. Remove Chrome from Allowed sources when finished.';
  } finally {
    clearTimeout(timer);
    post.disabled = posted;
  }
});
