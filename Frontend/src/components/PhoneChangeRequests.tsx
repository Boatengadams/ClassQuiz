import { useEffect, useState } from "react";
import { Button, Card } from "./Foundation";
import Modal from "./Modal";
import { showToast } from "./toast";
import {
  decidePhoneChange,
  listPhoneChanges,
  phoneChangeErrorMessage,
  reasonLabel,
} from "../api/phoneChange";
import type { PhoneChange } from "../api/types";

/**
 * F89 (B61): pending phone-change requests the signed-in staff member may decide (an admin all; a lecturer or TA
 * only their students'). Approving asks for the approver's own password; both need a reason. Shows nothing when
 * there is nothing to decide.
 */
export default function PhoneChangeRequests() {
  const [requests, setRequests] = useState<PhoneChange[]>([]);
  const [open, setOpen] = useState<{ request: PhoneChange; approve: boolean } | null>(null);
  const [reason, setReason] = useState("");
  const [password, setPassword] = useState("");
  const [busy, setBusy] = useState(false);
  const [problem, setProblem] = useState("");

  const load = () =>
    listPhoneChanges("pending")
      .then(setRequests)
      .catch(() => setRequests([]));

  useEffect(() => {
    void load();
  }, []);

  /** Every way the dialog opens or closes starts clean: no password, reason or message is kept. */
  const show = (next: { request: PhoneChange; approve: boolean } | null) => {
    setOpen(next);
    setReason("");
    setPassword("");
    setProblem("");
  };

  async function decide() {
    if (!open) return;
    setBusy(true);
    setProblem("");
    try {
      await decidePhoneChange(open.request.id, open.approve, reason, password);
      showToast(open.approve ? "Phone change approved" : "Phone change refused", {
        description: `${open.request.studentName} · ${open.request.indexNumber}`,
      });
      show(null);
      void load();
    } catch (error) {
      setPassword("");
      setProblem(phoneChangeErrorMessage(error));
    } finally {
      setBusy(false);
    }
  }

  if (!requests.length) return null;

  return (
    <Card className="phone-changes">
      <h2>Phone changes to decide</h2>
      <ul>
        {requests.map((r) => (
          <li key={r.id}>
            <div>
              <strong>{r.studentName}</strong>
              <span>
                {r.indexNumber} · {reasonLabel(r.reason)} ·{" "}
                {new Date(r.createdAt).toLocaleString(undefined, {
                  dateStyle: "medium",
                  timeStyle: "short",
                })}
              </span>
              {r.note && <p>{r.note}</p>}
            </div>
            <div className="phone-changes__actions">
              <Button size="sm" onClick={() => show({ request: r, approve: true })}>
                Approve
              </Button>
              <Button
                variant="secondary"
                size="sm"
                onClick={() => show({ request: r, approve: false })}
              >
                Refuse
              </Button>
            </div>
          </li>
        ))}
      </ul>
      <Modal
        open={open !== null}
        onClose={() => !busy && show(null)}
        title={open?.approve ? "Approve the phone change?" : "Refuse the phone change?"}
        description={
          open?.approve
            ? "Their old phone is signed out everywhere and its passkey removed. Only the phone that asked can add the new one, within a day. Check it's really them first."
            : "They keep their current phone and can ask again."
        }
        actions={
          <>
            <Button variant="secondary" onClick={() => show(null)} disabled={busy}>
              Cancel
            </Button>
            <Button
              variant={open?.approve ? "primary" : "danger"}
              loading={busy}
              disabled={busy || reason.trim().length < 3 || (open?.approve === true && !password)}
              onClick={() => void decide()}
            >
              {open?.approve ? "Approve" : "Refuse"}
            </Button>
          </>
        }
      >
        <label className="field">
          <span>Reason</span>
          <input
            value={reason}
            maxLength={300}
            placeholder={
              open?.approve ? "For example: saw their student ID" : "For example: not them"
            }
            onInput={(e) => setReason(e.currentTarget.value)}
          />
        </label>
        {open?.approve && (
          <label className="field">
            <span>Your password</span>
            <input
              type="password"
              autoComplete="current-password"
              value={password}
              onInput={(e) => setPassword(e.currentTarget.value)}
            />
          </label>
        )}
        {problem && (
          <p className="field-error" role="alert">
            {problem}
          </p>
        )}
      </Modal>
    </Card>
  );
}
