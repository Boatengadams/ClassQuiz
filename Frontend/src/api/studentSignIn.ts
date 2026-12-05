import type { GoogleResult, StudentUser } from "./student";

/** At most this many passkeys per student (the contract's `passkeyCount` maximum). */
export const PASSKEY_LIMIT = 2;

/**
 * Which student sign-in screen to show. Pure, so the order of the flow is unit-tested:
 * Google → (first time) link with index + ref + consent → passkey → ready. Later visits restore the session
 * from the refresh cookie; a session that didn't come from a passkey asks for one.
 */
export type SignInStep =
  | { name: "checking" }
  | { name: "start"; message?: string }
  | { name: "link"; message?: string }
  | { name: "passkey-register"; user: StudentUser; message?: string }
  | { name: "passkey-signin"; user: StudentUser | null; message?: string }
  | { name: "ready"; user: StudentUser };

export const GOOGLE_ERROR_MESSAGE = "Google sign-in didn't finish. Try again.";
export const SESSION_LOST_MESSAGE = "Your sign-in didn't stick. Continue with Google again.";

/** The first step, from the `#result=` Google put in the address. */
export function initialStep(result: GoogleResult): SignInStep {
  if (result === "link_required") return { name: "link" };
  if (result === "error") return { name: "start", message: GOOGLE_ERROR_MESSAGE };
  return { name: "checking" };
}

/** Where a signed-in student goes: check-in needs a passkey-verified session. */
export function stepForUser(user: StudentUser): SignInStep {
  if (user.passkeyVerified) return { name: "ready", user };
  if (user.passkeyCount === 0) return { name: "passkey-register", user };
  return { name: "passkey-signin", user };
}

/** After trying the refresh cookie. Coming back from Google as signed_in, a missing session is an error. */
export function afterRestore(result: GoogleResult, user: StudentUser | null): SignInStep {
  if (user) return stepForUser(user);
  return result === "signed_in"
    ? { name: "start", message: SESSION_LOST_MESSAGE }
    : { name: "start" };
}

/** A student whose passkey isn't on this device can add this device too, up to the limit. */
export function canAddDevice(user: StudentUser | null): boolean {
  return user !== null && user.passkeyCount < PASSKEY_LIMIT;
}

/** A failed link: the session-missing case sends the student back to Google; the rest stay on the form. */
export function afterLinkError(code: string | undefined, message: string): SignInStep {
  if (code === "link_session_missing") return { name: "start", message };
  return { name: "link", message };
}

/** Client-side check of the link form, for fast feedback only (the server decides). */
export type LinkForm = { indexNumber: string; refNumber: string; consent: boolean };
export type LinkFormErrors = Partial<Record<keyof LinkForm, string>>;

export function validateLinkForm(form: LinkForm): LinkFormErrors {
  const errors: LinkFormErrors = {};
  const index = form.indexNumber.trim();
  const ref = form.refNumber.trim();
  if (!index) errors.indexNumber = "Enter your index number.";
  else if (index.length > 30) errors.indexNumber = "An index number has at most 30 characters.";
  if (!ref) errors.refNumber = "Enter your ref number.";
  else if (ref.length > 30) errors.refNumber = "A ref number has at most 30 characters.";
  if (!form.consent) errors.consent = "Accept the data notice to continue.";
  return errors;
}
