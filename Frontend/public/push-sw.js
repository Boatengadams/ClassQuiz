const PUSH_ICON = "/icons/icon-192.png";

self.addEventListener("push", (event) => {
  let payload;
  try {
    payload = event.data ? event.data.json() : null;
  } catch {
    return;
  }
  if (
    !payload ||
    typeof payload.kind !== "string" ||
    typeof payload.title !== "string" ||
    typeof payload.body !== "string" ||
    typeof payload.url !== "string" ||
    !payload.url.startsWith("/") || payload.url.startsWith("//")
  ) return;

  event.waitUntil(self.registration.showNotification(payload.title, {
    body: payload.body,
    icon: PUSH_ICON,
    ...(typeof payload.tag === "string" ? { tag: payload.tag } : {}),
    data: { url: payload.url },
  }));
});

self.addEventListener("notificationclick", (event) => {
  event.notification.close();
  const url = event.notification.data?.url;
  if (typeof url !== "string" || !url.startsWith("/") || url.startsWith("//")) return;
  const target = new URL(url, self.location.origin).href;
  event.waitUntil(self.clients.matchAll({ type: "window", includeUncontrolled: true }).then((clients) => {
    const client = clients.find((candidate) => new URL(candidate.url).origin === self.location.origin);
    if (client) {
      // a student's notifications open "/": the open app already shows the right screen, so just bring it forward
      // (navigating would reload it, mid-quiz too)
      if (url === "/") return client.focus();
      return client.navigate(target).then((opened) => (opened || client).focus());
    }
    return self.clients.openWindow(target);
  }));
});
