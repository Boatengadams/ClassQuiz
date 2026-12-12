import { useEffect, useId, useState, type FormEvent } from "react";
import { passwordConfirmError } from "../api/admin";
import { Button, Icon, TextInput } from "../components/Foundation";
import Modal from "../components/Modal";

type Props = {
  open: boolean;
  title: string;
  description: string;
  confirmLabel: string;
  onClose: () => void;
  /** Runs the action with the typed password. Throw to keep the dialog open with the error. */
  onConfirm: (password: string) => Promise<void>;
};

/**
 * The one dialog that confirms Remove device, Reset all devices and Unlink with the admin's own password.
 * The password lives only in this component's state while the dialog is open: it is cleared on close and after
 * every attempt, and never stored or logged.
 */
export default function PasswordConfirm({
  open,
  title,
  description,
  confirmLabel,
  onClose,
  onConfirm,
}: Props) {
  const formId = useId();
  const [password, setPassword] = useState("");
  const [error, setError] = useState("");
  const [busy, setBusy] = useState(false);

  useEffect(() => {
    if (!open) {
      setPassword("");
      setError("");
      setBusy(false);
    }
  }, [open]);

  async function submit(event: FormEvent) {
    event.preventDefault();
    if (busy) return;
    if (!password) {
      setError("Type your admin password.");
      return;
    }
    setBusy(true);
    setError("");
    try {
      await onConfirm(password);
    } catch (failure) {
      setError(passwordConfirmError(failure));
    } finally {
      setPassword("");
      setBusy(false);
    }
  }

  return (
    <Modal
      open={open}
      onClose={() => {
        if (!busy) onClose();
      }}
      title={title}
      description={description}
      actions={
        <>
          <Button variant="secondary" onClick={onClose} disabled={busy}>
            Cancel
          </Button>
          <Button variant="danger" type="submit" form={formId} loading={busy}>
            {confirmLabel}
          </Button>
        </>
      }
    >
      <form id={formId} onSubmit={(event) => void submit(event)} noValidate>
        <TextInput
          label="Your admin password"
          type="password"
          autoComplete="current-password"
          value={password}
          onInput={(event) => {
            setPassword(event.currentTarget.value);
            setError("");
          }}
        />
      </form>
      {error && (
        <p className="venue-alert" role="alert">
          <Icon name="warning" size={20} /> {error}
        </p>
      )}
    </Modal>
  );
}
