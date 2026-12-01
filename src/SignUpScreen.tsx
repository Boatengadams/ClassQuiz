import { useState, type FormEvent } from "react";
import { Button, Icon, TextInput } from "./components/Foundation";
import ClassQuizLogo from "./components/ClassQuizLogo";
import GoogleLogo from "./components/GoogleLogo";
import { storeUser } from "./auth";
import "./lecturer.css";

export function SignUpScreen() {
  const [username, setUsername] = useState("");
  const [email, setEmail] = useState("");
  const [password, setPassword] = useState("");
  const [confirmPassword, setConfirmPassword] = useState("");
  const [showPassword, setShowPassword] = useState(false);
  const [loading, setLoading] = useState(false);
  const [googleLoading, setGoogleLoading] = useState(false);
  const [errors, setErrors] = useState<Record<string, string>>({});

  function submit(event: FormEvent) {
    event.preventDefault();
    const next: Record<string, string> = {};
    if (username.trim().length < 2) next.username = "Username must contain at least 2 characters.";
    if (!email.trim()) next.email = "Email is required.";
    if (password.length < 8) next.password = "Use at least 8 characters.";
    if (!confirmPassword) next.confirmPassword = "Confirm your password.";
    else if (confirmPassword !== password) next.confirmPassword = "Passwords do not match.";
    if (email.trim().toLowerCase() === "demo@example.edu") next.email = "Email already in use.";
    setErrors(next);
    if (Object.keys(next).length) return;
    setLoading(true);
    window.setTimeout(() => {
      storeUser({ name: username.trim(), email: email.trim(), provider: "email" });
      window.location.href = "/";
    }, 700);
  }

  function continueWithGoogle() {
    setGoogleLoading(true);
    window.setTimeout(() => {
      storeUser({ name: "Google User", email: "user@gmail.com", provider: "google" });
      window.location.href = "/";
    }, 700);
  }

  return (
    <main className="lecturer-login signup-screen">
      <div className="login-panel">
        <a href="/" className="prototype-return">Back to home</a>
        <span className="lecturer-brand-mark login-mark"><ClassQuizLogo /></span>
        <span className="screen-kicker">One account for every quiz</span>
        <h1>Sign up</h1>
        <p>Join quizzes, keep your results and create your own.</p>
        {errors.email === "Email already in use." && <div className="login-error" role="alert"><Icon name="warning" /><span><strong>Email already in use</strong><small>Try another email or sign in instead.</small></span></div>}
        <Button variant="secondary" visualState={googleLoading ? "loading" : "default"} onClick={continueWithGoogle} disabled={googleLoading}><GoogleLogo />{googleLoading ? "Continuing" : "Continue with Google"}</Button>
        <div className="auth-divider"><span>or create with email</span></div>
        <form onSubmit={submit} noValidate>
          <div><TextInput label="Email" type="email" value={email} onChange={(event) => { setEmail(event.currentTarget.value); setErrors((current) => ({ ...current, email: "" })); }} state={errors.email ? "error" : "default"} />{errors.email && errors.email !== "Email already in use." && <p className="signup-error"><Icon name="warning" size={15} />{errors.email}</p>}</div>
          <div><TextInput label="Username" value={username} onChange={(event) => { setUsername(event.currentTarget.value); setErrors((current) => ({ ...current, username: "" })); }} state={errors.username ? "error" : "default"} placeholder="Username" />{errors.username && <p className="signup-error"><Icon name="warning" size={15} />{errors.username}</p>}</div>
          <div className="signup-password"><div className="signup-password-label"><span>Password</span><button type="button" onClick={() => setShowPassword((current) => !current)}>{showPassword ? "Hide" : "Show"}</button></div><input type={(showPassword ? "text" : "password") as unknown as "password"} value={password} onChange={(event) => { setPassword(event.currentTarget.value); setErrors((current) => ({ ...current, password: "" })); }} placeholder="Password" aria-invalid={Boolean(errors.password)} /><p className="password-hint">At least 8 characters</p>{errors.password && <p className="signup-error"><Icon name="warning" size={15} />{errors.password}</p>}</div>
          <div className="signup-password"><div className="signup-password-label"><span>Confirm password</span></div><input type={(showPassword ? "text" : "password") as unknown as "password"} value={confirmPassword} onChange={(event) => { setConfirmPassword(event.currentTarget.value); setErrors((current) => ({ ...current, confirmPassword: "" })); }} placeholder="Confirm password" aria-invalid={Boolean(errors.confirmPassword)} />{errors.confirmPassword && <p className="signup-error"><Icon name="warning" size={15} />{errors.confirmPassword}</p>}</div>
          <Button type="submit" visualState={loading ? "loading" : "default"} disabled={loading}>{loading ? "Creating account" : "Create account"}</Button>
        </form>
        <p className="signup-terms">By signing up, you accept our <span>Terms and Conditions</span> and <span>Privacy Policy</span>.</p>
        <a className="account-link" href="/login">Already have an account? Sign in</a>
        <a className="account-link account-cancel" href="/">Cancel</a>
      </div>
    </main>
  );
}

export default SignUpScreen;
