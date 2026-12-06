import { useState, type FormEvent } from "react";
import {
  authErrorMessage,
  changePassword,
  passwordChangeErrors,
  type PasswordField,
  type StaffUser,
} from "../api/auth";
import { ApiError } from "../api/client";
import { Button, Icon, TextInput } from "./Foundation";
import Modal from "./Modal";

/**
 * Change password for lecturers and admins (F18). On success the server signs out every other device; this one
 * stays signed in with the new session.
 */
export default function ChangePasswordDialog({
  open,
  onClose,
  onChanged,
}: {
  open: boolean;
  onClose: () => void;
  onChanged: (user: StaffUser) => void;
}) {
  const [current, setCurrent] = useState("");
  const [next, setNext] = useState("");
  const [confirm, setConfirm] = useState("");
  const [errors, setErrors] = useState<Partial<Record<PasswordField | "form", string>>>({});
  const [saving, setSaving] = useState(false);

  function close() {
    setCurrent("");
    setNext("");
    setConfirm("");
    setErrors({});
    onClose();
  }

  async function submit(event: FormEvent) {
    event.preventDefault();
    const found = passwordChangeErrors(current, next, confirm);
    setErrors(found);
    if (Object.keys(found).length) return;
    setSaving(true);
    try {
      const user = await changePassword({ currentPassword: current, newPassword: next });
      setCurrent("");
      setNext("");
      setConfirm("");
      setErrors({});
      onChanged(user);
    } catch (error) {
      const code = error instanceof ApiError ? error.code : undefined;
      const message = authErrorMessage(error);
      if (code === "current_password_wrong") setErrors({ currentPassword: message });
      else if (code === "password_unchanged") setErrors({ newPassword: message });
      else setErrors({ form: message });
    } finally {
      setSaving(false);
    }
  }

  return (
    <Modal
      open={open}
      onClose={close}
      title="Change password"
      description="Use at least 10 characters. Every other device you're signed in on will be signed out."
    >
      <form className="change-password-form" onSubmit={(event) => void submit(event)} noValidate>
        {errors.form && (
          <p className="change-password-alert" role="alert">
            <Icon name="warning" size={20} /> {errors.form}
          </p>
        )}
        <TextInput
          label="Current password"
          type="password"
          autoComplete="current-password"
          value={current}
          error={errors.currentPassword}
          onInput={(event) => setCurrent(event.currentTarget.value)}
        />
        <TextInput
          label="New password"
          type="password"
          autoComplete="new-password"
          maxLength={128}
          value={next}
          error={errors.newPassword}
          onInput={(event) => setNext(event.currentTarget.value)}
        />
        <TextInput
          label="Repeat the new password"
          type="password"
          autoComplete="new-password"
          maxLength={128}
          value={confirm}
          error={errors.confirmPassword}
          onInput={(event) => setConfirm(event.currentTarget.value)}
        />
        <div className="change-password-actions">
          <Button type="button" variant="secondary" onClick={close} disabled={saving}>
            Cancel
          </Button>
          <Button type="submit" loading={saving} disabled={saving}>
            Change password
          </Button>
        </div>
      </form>
    </Modal>
  );
}
