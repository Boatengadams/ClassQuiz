import { track } from "../observability/analytics";
import { useState, type FormEvent } from "react";
import { Button, TextInput } from "../components/Foundation";
import { ApiError } from "../api/client";
import { CONSENT_VERSION, USAGE_PARAGRAPH, linkAccount, linkErrorMessage, type StudentUser } from "../api/student";
import {
  afterLinkError,
  cleanLinkCode,
  linkMessage,
  validateLinkForm,
  type LinkFormErrors,
  type SignInStep,
} from "../api/studentSignIn";
import { SetupSteps, SignInLayout, SignInMessage } from "./SignInParts";

/**
 * First sign-in: the index number picks the student, the ref number (or a one-time code from the admin, B47)
 * proves it. The data notice (Act 843) must
 * be accepted; its version is stored with the consent.
 */
export default function LinkAccount({
  offline,
  message,
  onLinked,
  onStep,
}: {
  offline: boolean;
  message?: string;
  onLinked: (user: StudentUser) => void;
  onStep: (step: SignInStep) => void;
}) {
  const [indexNumber, setIndexNumber] = useState("");
  const [refNumber, setRefNumber] = useState("");
  const [useCode, setUseCode] = useState(false);
  const [linkCode, setLinkCode] = useState("");
  const [consent, setConsent] = useState(false);
  const [errors, setErrors] = useState<LinkFormErrors>({});
  const [sending, setSending] = useState(false);

  async function submit(event: FormEvent) {
    event.preventDefault();
    const found = validateLinkForm({ indexNumber, refNumber, consent, useCode, linkCode });
    setErrors(found);
    if (Object.keys(found).length) return;
    setSending(true);
    try {
      const linked = await linkAccount({
          indexNumber: indexNumber.trim(),
          ...(useCode ? { linkCode: linkCode.trim() } : { refNumber: refNumber.trim() }),
          consent: true,
          consentVersion: CONSENT_VERSION,
        });
      track("student.linked");
      onLinked(linked);
    } catch (error) {
      const code = error instanceof ApiError ? error.code : undefined;
      onStep(afterLinkError(code, linkMessage(code, linkErrorMessage(error), useCode)));
    } finally {
      setSending(false);
    }
  }

  return (
    <SignInLayout
      offline={offline}
      action={
        <Button type="submit" form="link-form" loading={sending} disabled={sending || offline}>
          {sending ? "Linking" : "Link my account"}
        </Button>
      }
    >
      <SetupSteps current={2} />
      <div className="screen-heading">
        <h1>Find yourself on the register</h1>
        <p>
          {useCode
            ? "You only do this once. Use your index number and the code the admin gave you."
            : "You only do this once. Use the index number and ref number from your student ID or admission letter."}
        </p>
      </div>
      {message && <SignInMessage>{message}</SignInMessage>}
      <form id="link-form" className="signin-form" onSubmit={submit} noValidate>
        <TextInput
          label="Index number"
          name="indexNumber"
          autoComplete="off"
          autoCapitalize="characters"
          spellcheck={false}
          maxLength={30}
          value={indexNumber}
          error={errors.indexNumber}
          onInput={(event) => {
            setIndexNumber(event.currentTarget.value);
            setErrors((e) => ({ ...e, indexNumber: undefined }));
          }}
        />
        {useCode ? (
          <TextInput
            key="linkCode"
            label="Code from the admin"
            name="linkCode"
            autoComplete="one-time-code"
            autoCapitalize="characters"
            spellcheck={false}
            maxLength={20}
            value={linkCode}
            error={errors.linkCode}
            hint="8 letters and digits. It works once, for 24 hours."
            onInput={(event) => {
              setLinkCode(cleanLinkCode(event.currentTarget.value));
              setErrors((e) => ({ ...e, linkCode: undefined }));
            }}
          />
        ) : (
          <TextInput
            key="refNumber"
            label="Ref number"
            name="refNumber"
            autoComplete="off"
            autoCapitalize="characters"
            spellcheck={false}
            maxLength={30}
            value={refNumber}
            error={errors.refNumber}
            hint="Your reference number, not your index number."
            onInput={(event) => {
              setRefNumber(event.currentTarget.value);
              setErrors((e) => ({ ...e, refNumber: undefined }));
            }}
          />
        )}
        <Button
          variant="ghost"
          size="sm"
          type="button"
          onClick={() => {
            setUseCode((on) => !on);
            setErrors((e) => ({ ...e, refNumber: undefined, linkCode: undefined }));
          }}
        >
          {useCode ? "Use my ref number instead" : "I have a code from the admin"}
        </Button>
        <section className="signin-notice" aria-labelledby="notice-title">
          <h2 id="notice-title">What ClassQuiz keeps about you</h2>
          <ul>
            <li>
              Your index number, the name on your course register and a scrambled copy of your ref
              number.
            </li>
            <li>
              An ID for your Google account. Not your email, contacts or anything in your Google
              account.
            </li>
            <li>
              When you check in to a lecture: whether you were inside the venue, how accurate your
              location was, a location rounded to about 100 m, and your network address. Never a
              track of where you go.
            </li>
          </ul>
          <p>
            It is used only to record attendance and quiz scores for your courses. Under the Ghana
            Data Protection Act, 2012 (Act 843) you can ask the admin to see or correct it.
          </p>
          <p>{USAGE_PARAGRAPH}</p>
          <p>
            If you turn on notifications, ClassQuiz keeps a delivery address for this device so it
            can tell you when check-in opens and results are ready. You can turn them off in
            Profile.
          </p>
          <label className={`signin-consent ${errors.consent ? "has-error" : ""}`}>
            <input
              type="checkbox"
              checked={consent}
              aria-invalid={errors.consent ? true : undefined}
              aria-describedby={errors.consent ? "consent-error" : undefined}
              onChange={(event) => {
                setConsent(event.currentTarget.checked);
                setErrors((e) => ({ ...e, consent: undefined }));
              }}
            />
            <span>I have read this notice and agree.</span>
          </label>
          {errors.consent && (
            <p id="consent-error" className="field-message" role="alert">
              {errors.consent}
            </p>
          )}
        </section>
      </form>
    </SignInLayout>
  );
}
