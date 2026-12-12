export type InstallEnvironment = {
  userAgent: string;
  maxTouchPoints: number;
  standalone?: boolean;
  hasPromptEvent?: boolean;
};

export type InstallMode = "installed" | "prompt" | "ios" | "safari-mac" | "firefox" | "unsupported";

export function installMode(env: InstallEnvironment): InstallMode {
  if (env.standalone) return "installed";
  const ua = env.userAgent;
  const ios = /iPhone|iPad|iPod/i.test(ua) || (/Macintosh/i.test(ua) && env.maxTouchPoints > 1);
  if (ios) return "ios";
  if (env.hasPromptEvent) return "prompt";
  if (/Firefox\//i.test(ua)) return "firefox";
  if (
    /Macintosh|Mac OS X/i.test(ua) &&
    /Safari\//i.test(ua) &&
    !/Chrome|Chromium|Edg\//i.test(ua)
  ) {
    return "safari-mac";
  }
  return "unsupported";
}
