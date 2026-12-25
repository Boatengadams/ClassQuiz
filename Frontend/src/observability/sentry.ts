import * as Sentry from "@sentry/browser";

type ErrorEvent = Sentry.ErrorEvent;
type Breadcrumb = Sentry.Breadcrumb;

function withoutQuery(value: string): string {
  try {
    const url = new URL(value, window.location.origin);
    url.search = "";
    url.hash = "";
    return value.startsWith("/") ? `${url.pathname}${url.hash}` : `${url.origin}${url.pathname}`;
  } catch {
    return value.split(/[?#]/, 1)[0];
  }
}

function scrubRequestUrl(value: string): string {
  const clean = withoutQuery(value);
  try {
    const url = new URL(clean, window.location.origin);
    url.pathname = url.pathname.replace(/\/(?:\d+)(?=\/|$)/g, "/{id}");
    return clean.startsWith("/") ? url.pathname : `${url.origin}${url.pathname}`;
  } catch {
    return clean.replace(/\/(?:\d+)(?=\/|$)/g, "/{id}");
  }
}

export function scrubEvent(event: ErrorEvent): ErrorEvent {
  const requestUrl = event.request?.url;
  event.user = undefined;
  event.extra = undefined;
  event.request = requestUrl ? { url: scrubRequestUrl(requestUrl) } : undefined;
  event.breadcrumbs = event.breadcrumbs
    ?.filter((breadcrumb) => breadcrumb.category !== "console")
    .map((breadcrumb) => {
      if (breadcrumb.category === "fetch") {
        const url = breadcrumb.data?.url;
        return typeof url === "string"
          ? { ...breadcrumb, data: { ...breadcrumb.data, url: withoutQuery(url) } }
          : breadcrumb;
      }
      if (breadcrumb.category === "ui.click") {
        const { message: _message, ...safeBreadcrumb } = breadcrumb;
        return safeBreadcrumb;
      }
      return breadcrumb;
    });
  return event;
}

function beforeBreadcrumb(breadcrumb: Breadcrumb): Breadcrumb | null {
  if (breadcrumb.category === "console") return null;
  if (breadcrumb.category !== "fetch") return breadcrumb;
  const url = breadcrumb.data?.url;
  return typeof url === "string"
    ? { ...breadcrumb, data: { ...breadcrumb.data, url: withoutQuery(url) } }
    : breadcrumb;
}

export function initSentry(dsn: string = import.meta.env.VITE_SENTRY_DSN): boolean {
  if (!dsn) return false;
  Sentry.init({
    dsn,
    // Sentry 11 dropped sendDefaultPii and collects user info, cookies, headers, bodies and URL queries by default:
    // turn every category off at the source (scrubEvent below still removes them as a second layer).
    dataCollection: {
      userInfo: false,
      cookies: false,
      httpHeaders: false,
      httpBodies: [],
      urlQueryParams: false,
    },
    tracesSampleRate: 0,
    beforeSend: scrubEvent,
    beforeBreadcrumb,
  });
  return true;
}

/** F83: errors that happened before Sentry loaded, sent once it has started. */
export function captureEarly(errors: readonly unknown[]): void {
  for (const error of errors) Sentry.captureException(error);
}
