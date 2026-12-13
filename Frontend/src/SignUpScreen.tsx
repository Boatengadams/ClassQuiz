import { useEffect, useState, type FormEvent } from "react";
import { Button, Icon, TextInput } from "./components/Foundation";
import ClassQuizLogo from "./components/ClassQuizLogo";
import { readInviteToken, serverErrors, signup, type SignupField } from "./api/auth";
import { inviteHeadline, previewInvite } from "./api/assistants";
import type { InvitePreview } from "./api/types";
import "./lecturer.css";

const MIN_PASSWORD = 10;

/**
 * Lecturer sign-up is invite-only. The admin's invite link is /signup#invite=<token>. F66: a lecturer's link for a
 * teaching assistant uses the same screen; the invite preview says which it is.
 */
type Field = SignupField;

export function SignUpScreen() {
  const [inviteToken] = useState(() => readInviteToken(window.location.hash));
  const [name, setName] = useState("");
  const [email, setEmail] = useState("");
  const [password, setPassword] = useState("");
  const [confirmPassword, setConfirmPassword] = useState("");
  const [showPassword, setShowPassword] = useState(false);
  const [loading, setLoading] = useState(false);
  const [errors, setErrors] = useState<Partial<Record<Field, string>>>({});
  const [preview, setPreview] = useState<InvitePreview | null>(null);

  useEffect(() => {
    if (!inviteToken) return;
    let alive = true;
    void previewInvite(inviteToken).then((result) => {
      if (alive) setPreview(result);
    });
    return () => {
      alive = false;
    };
  }, [inviteToken]);

  const clear = (field: Field) => setErrors((current) => ({ ...current, [field]: "", form: "" }));

  function submit(event: FormEvent) {
    event.preventDefault();
    const next: Partial<Record<Field, string>> = {};
    if (name.trim().length < 2) next.name = "Your name must contain at least 2 characters.";
    if (!email.trim()) next.email = "Email is required.";
    if (password.length < MIN_PASSWORD) next.password = `Use at least ${MIN_PASSWORD} characters.`;
    if (!confirmPassword) next.confirmPassword = "Confirm your password.";
    else if (confirmPassword !== password) next.confirmPassword = "Passwords do not match.";
    setErrors(next);
    if (Object.values(next).some(Boolean)) return;

    setLoading(true);
    // The invite token is never put in the URL path or query, and is cleared from the page once used.
    void signup({ inviteToken, name: name.trim(), email: email.trim(), password })
      .then(() => {
        history.replaceState(null, "", "/signup");
        window.location.href = "/lecturer/quizzes";
      })
      .catch((error: unknown) => setErrors(serverErrors(error)))
      .finally(() => setLoading(false));
  }

  if (!inviteToken) {
    return (
      <main className="lecturer-login signup-screen">
        <div className="login-panel">
          <a href="/" className="prototype-return">
            Back to home
          </a>
          <span className="lecturer-brand-mark login-mark">
            <ClassQuizLogo />
          </span>
          <h1>Sign up by invite</h1>
          <p role="alert">
            Lecturer accounts are created from an invite link. Ask your ClassQuiz admin to send you
            one, then open it on this device.
          </p>
          <a className="account-link" href="/login">
            Already have an account? Sign in
          </a>
        </div>
      </main>
    );
  }

  return (
    <main className="lecturer-login signup-screen">
      <div className="login-panel">
        <a href="/" className="prototype-return">
          Back to home
        </a>
        <span className="lecturer-brand-mark login-mark">
          <ClassQuizLogo />
        </span>
        <span className="screen-kicker">
          {preview?.kind === "TA" ? "Teaching assistant account" : "Lecturer account"}
        </span>
        <h1>Sign up</h1>
        {preview?.kind === "TA" && <p className="signup-assistant">{inviteHeadline(preview)}.</p>}
        <p>Use the email address your invite was sent to.</p>
        <div className="auth-divider">
          <span>Create with email</span>
        </div>
        <form onSubmit={submit} noValidate>
          <div>
            <TextInput
              label="Email"
              type="email"
              value={email}
              autoComplete="email"
              onChange={(event) => {
                setEmail(event.currentTarget.value);
                clear("email");
              }}
              state={errors.email ? "error" : "default"}
              placeholder="you@school.edu"
            />
            {errors.email && <FieldError message={errors.email} />}
          </div>
          <div>
            <TextInput
              label="Full name"
              value={name}
              autoComplete="name"
              onChange={(event) => {
                setName(event.currentTarget.value);
                clear("name");
              }}
              state={errors.name ? "error" : "default"}
              placeholder="Dr Ama Mensah"
            />
            {errors.name && <FieldError message={errors.name} />}
          </div>
          <div className="signup-password">
            <div className="signup-password-label">
              <label for="signup-password">Password</label>
              <button type="button" onClick={() => setShowPassword((current) => !current)}>
                {showPassword ? "Hide" : "Show"}
              </button>
            </div>
            <input
              id="signup-password"
              type={(showPassword ? "text" : "password") as unknown as "password"}
              value={password}
              autoComplete="new-password"
              onChange={(event) => {
                setPassword(event.currentTarget.value);
                clear("password");
              }}
              placeholder="Password"
              aria-invalid={Boolean(errors.password)}
            />
            <p className="password-hint">At least {MIN_PASSWORD} characters</p>
            {errors.password && <FieldError message={errors.password} />}
          </div>
          <div className="signup-password">
            <div className="signup-password-label">
              <label for="signup-confirm-password">Confirm password</label>
            </div>
            <input
              id="signup-confirm-password"
              type={(showPassword ? "text" : "password") as unknown as "password"}
              value={confirmPassword}
              autoComplete="new-password"
              onChange={(event) => {
                setConfirmPassword(event.currentTarget.value);
                clear("confirmPassword");
              }}
              placeholder="Confirm password"
              aria-invalid={Boolean(errors.confirmPassword)}
            />
            {errors.confirmPassword && <FieldError message={errors.confirmPassword} />}
          </div>
          {errors.form && (
            <p role="alert" className="signup-error">
              <Icon name="warning" size={15} />
              {errors.form}
            </p>
          )}
          <Button type="submit" visualState={loading ? "loading" : "default"} disabled={loading}>
            {loading ? "Creating account" : "Create account"}
          </Button>
        </form>
        <p className="signup-terms">
          By signing up, you accept our <span>Terms and Conditions</span> and{" "}
          <span>Privacy Policy</span>.
        </p>
        <a className="account-link" href="/login">
          Already have an account? Sign in
        </a>
        <a className="account-link account-cancel" href="/">
          Cancel
        </a>
      </div>
    </main>
  );
}

function FieldError({ message }: { message: string }) {
  return (
    <p className="signup-error">
      <Icon name="warning" size={15} />
      {message}
    </p>
  );
}

export default SignUpScreen;
