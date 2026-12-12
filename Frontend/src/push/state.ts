export type PushState = "unsupported" | "not-configured" | "denied" | "off" | "on";

export function decodeApplicationServerKey(value: string): Uint8Array<ArrayBuffer> {
  const base64 = value.replace(/-/g, "+").replace(/_/g, "/");
  const padded = base64.padEnd(Math.ceil(base64.length / 4) * 4, "=");
  const binary = atob(padded);
  const bytes = new Uint8Array(binary.length);
  for (let i = 0; i < binary.length; i++) bytes[i] = binary.charCodeAt(i);
  return bytes;
}

export function pushStateFrom(input: {
  supported: boolean;
  configured: boolean;
  permission: NotificationPermission | "unsupported";
  subscribed: boolean;
}): PushState {
  if (!input.supported || input.permission === "unsupported") return "unsupported";
  if (!input.configured) return "not-configured";
  if (input.permission === "denied") return "denied";
  return input.subscribed ? "on" : "off";
}

export function pushErrorMessage(code?: string): string {
  switch (code) {
    case "too_many_subscriptions":
      return "You have notifications on 5 devices already. Turn them off on another device first.";
    case "push_not_configured":
      return "Notifications aren't available right now.";
    case "invalid_push_endpoint":
      return "This browser can't receive ClassQuiz notifications.";
    default:
      return "Notifications couldn't be updated. Try again.";
  }
}
