import { ApiError, request } from "./client";
import type { components } from "./schema";
import { decodeApplicationServerKey, pushErrorMessage, pushStateFrom } from "../push/state";

type PushKey = components["schemas"]["PushPublicKey"];
type PushSubscriptionBody = components["schemas"]["PushSubscription"];
export type PushRequester = <T>(
  path: string,
  init?: RequestInit,
  auth?: "creator" | "none",
) => Promise<T>;

export const pushPublicKey = async (): Promise<string | null> =>
  (await request<PushKey>("/push/public-key", {}, "none")).publicKey;

export async function pushState(): Promise<ReturnType<typeof pushStateFrom>> {
  if (!("serviceWorker" in navigator) || !("PushManager" in window) || !("Notification" in window))
    return pushStateFrom({
      supported: false,
      configured: false,
      permission: "unsupported",
      subscribed: false,
    });
  const publicKey = await pushPublicKey().catch(() => null);
  const registration = await navigator.serviceWorker.ready.catch(() => null);
  const subscription = await registration?.pushManager.getSubscription();
  return pushStateFrom({
    supported: true,
    configured: publicKey !== null,
    permission: Notification.permission,
    subscribed: subscription !== null && subscription !== undefined,
  });
}

export async function subscribePush(
  requester: PushRequester = request,
  permission?: Promise<NotificationPermission>,
): Promise<void> {
  if ((await (permission ?? Notification.requestPermission())) !== "granted")
    throw new ApiError("Notifications were not allowed.", 403, "permission_denied");
  const publicKey = await pushPublicKey();
  if (!publicKey)
    throw new ApiError("Notifications aren't available right now.", 409, "push_not_configured");
  const registration = await navigator.serviceWorker.ready;
  const subscription = await registration.pushManager.subscribe({
    userVisibleOnly: true,
    applicationServerKey: decodeApplicationServerKey(publicKey),
  });
  const body = subscription.toJSON() as PushSubscriptionBody;
  try {
    await requester("/push/subscriptions", { method: "POST", body: JSON.stringify(body) });
  } catch (error) {
    // the server didn't keep it: drop the browser's subscription too, so the switch shows "off" truthfully
    await subscription.unsubscribe().catch(() => undefined);
    throw error;
  }
}

export async function unsubscribePush(requester: PushRequester = request): Promise<void> {
  const registration = await navigator.serviceWorker.ready.catch(() => null);
  const subscription = await registration?.pushManager.getSubscription();
  if (!subscription) return;
  const endpoint = subscription.endpoint;
  // The browser side first: it works offline, and once the endpoint is dropped the push service answers 410, so the
  // server deletes its row on the next send even if the DELETE below never arrives (security review, F60).
  await subscription.unsubscribe().catch(() => undefined);
  await requester("/push/subscriptions", { method: "DELETE", body: JSON.stringify({ endpoint }) });
}

export async function turnOffPushBeforeSignOut(requester: PushRequester = request): Promise<void> {
  await Promise.race([
    unsubscribePush(requester).catch(() => undefined),
    new Promise<void>((resolve) => setTimeout(resolve, 2_000)),
  ]);
}

export { pushErrorMessage };
