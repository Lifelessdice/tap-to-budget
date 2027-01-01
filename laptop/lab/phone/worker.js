// Android Chrome uses a service worker for local notifications. This worker
// only handles dismissal. It has no push subscription or fetch handler.
self.addEventListener('notificationclick', (event) => event.notification.close());
