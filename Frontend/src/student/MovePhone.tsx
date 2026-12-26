import { useEffect, useState } from "react";
import { Button } from "../components/Foundation";
import {
  askForPhoneChange,
  myPhoneChange,
  PHONE_CHANGE_REASONS,
  phoneChangeErrorMessage,
} from "../api/phoneChange";
import type { PhoneChange, PhoneChangeReason } from "../api/types";
import { SignInMessage } from "./SignInParts";

/**
 * F89 (B61): on a phone the account isn't signed in on, the student asks to move their account here. An admin, or
 * a lecturer or TA of their course, decides. Once approved, this same browser adds the new passkey (within a day).
 */
export default function MovePhone({
  offline,
  onApproved,
}: {
  offline: boolean;
  onApproved: () => void;
}) {
  const [latest, setLatest] = useState<PhoneChange | null | undefined>(undefined);
  const [reason, setReason] = useState<PhoneChangeReason>("lost");
  const [note, setNote] = useState("");
  const [busy, setBusy] = useState(false);
  const [problem, setProblem] = useState("");

  const load = () =>
    myPhoneChange()
      .then(setLatest)
      .catch((error) => {
        setLatest(null);
        setProblem(phoneChangeErrorMessage(error));
      });

  useEffect(() => {
    void load();
  }, []);

  async function submit() {
    setBusy(true);
    setProblem("");
    try {
      setLatest(await askForPhoneChange(reason, note));
    } catch (error) {
      setProblem(phoneChangeErrorMessage(error));
    } finally {
      setBusy(false);
    }
  }

  if (latest === undefined) return <p className="field-helper">Checking for a request…</p>;

  if (latest?.status === "pending") {
    return (
      <div className="move-phone" role="status">
        <strong>Request sent</strong>
        <p>
          Your lecturer or admin will check it. Come back here once they have approved it to add
          your passkey on this phone.
        </p>
        <Button variant="secondary" size="sm" disabled={offline} onClick={() => void load()}>
          Check again
        </Button>
      </div>
    );
  }

  if (latest?.status === "approved") {
    return (
      <div className="move-phone" role="status">
        <strong>Approved</strong>
        <p>Add your passkey on this phone now. It works here for a day after the approval.</p>
        <Button onClick={onApproved}>Add my passkey here</Button>
      </div>
    );
  }

  return (
    <form
      className="move-phone"
      onSubmit={(event) => {
        event.preventDefault();
        void submit();
      }}
    >
      <strong>Move my account to this phone</strong>
      {latest?.status === "refused" && (
        <SignInMessage>
          Your last request was refused{latest.decisionReason ? `: ${latest.decisionReason}` : "."}
        </SignInMessage>
      )}
      <label className="field">
        <span>Why</span>
        <select
          value={reason}
          onChange={(e) => setReason(e.currentTarget.value as PhoneChangeReason)}
        >
          {PHONE_CHANGE_REASONS.map((r) => (
            <option key={r.value} value={r.value}>
              {r.label}
            </option>
          ))}
        </select>
      </label>
      <label className="field">
        <span>Anything your lecturer should know (optional)</span>
        <textarea
          maxLength={300}
          rows={2}
          value={note}
          onInput={(e) => setNote(e.currentTarget.value)}
        />
      </label>
      {problem && <SignInMessage>{problem}</SignInMessage>}
      <Button type="submit" variant="secondary" loading={busy} disabled={busy || offline}>
        Ask to move my account
      </Button>
      <p className="field-helper">Your old phone is signed out once it is approved.</p>
    </form>
  );
}
