import { useId, useState, type CSSProperties, type FormEvent } from "react";
import {
  QUICK_MARK_REASON,
  lookUpRegisterStudent,
  lookupStatusText,
  markPresent,
  quickMarkErrorMessage,
  quickReasonProblem,
  type RegisterLookup,
} from "../api/lecture";
import { Button, Card, Icon, TextInput } from "../components/Foundation";
import { showToast } from "../components/toast";
import { clickAttr } from "../observability/analytics";

/** Layout only: this task adds no stylesheet, so the few rules live here and use the design tokens. */
const stack: CSSProperties = { display: "grid", gap: "var(--space-3)" };
const row: CSSProperties = {
  display: "flex",
  flexWrap: "wrap",
  alignItems: "flex-end",
  gap: "var(--space-2)",
};
const grow: CSSProperties = { flex: "1 1 12rem", minWidth: 0 };
const heading: CSSProperties = { margin: 0, font: "var(--type-label)" };
const muted: CSSProperties = { margin: 0, color: "var(--color-text-muted)" };

/**
 * F65: mark one student present by hand, for someone in the room whose check-in didn't work. Look them up by
 * exact index number on this lecture's register, then Mark present with a reason (audited). The headcount above
 * updates from the live stream, so nothing here polls.
 */
export default function QuickMark({
  lectureSessionId,
  offline = false,
}: {
  lectureSessionId: string;
  offline?: boolean;
}) {
  const titleId = useId();
  const [index, setIndex] = useState("");
  const [indexError, setIndexError] = useState("");
  const [found, setFound] = useState<RegisterLookup | null>(null);
  const [reason, setReason] = useState(QUICK_MARK_REASON);
  const [reasonError, setReasonError] = useState("");
  const [problem, setProblem] = useState("");
  const [busy, setBusy] = useState<"lookup" | "mark" | null>(null);

  async function lookUp(event: FormEvent) {
    event.preventDefault();
    if (busy) return;
    const typed = index.trim();
    setProblem("");
    setFound(null);
    if (!typed) {
      setIndexError("Type the student's index number.");
      return;
    }
    if (typed.length > 30) {
      setIndexError("An index number has at most 30 characters.");
      return;
    }
    setBusy("lookup");
    try {
      setFound(await lookUpRegisterStudent(lectureSessionId, typed));
      setReason(QUICK_MARK_REASON);
      setReasonError("");
    } catch (error) {
      setProblem(quickMarkErrorMessage(error));
    } finally {
      setBusy(null);
    }
  }

  async function mark() {
    if (!found || busy) return;
    const reasonProblem = quickReasonProblem(reason);
    setReasonError(reasonProblem);
    if (reasonProblem) return;
    setBusy("mark");
    setProblem("");
    try {
      await markPresent(lectureSessionId, found, reason);
      showToast(`${found.name} marked present`, { description: `Index ${found.indexNumber}.` });
      setFound(null);
      setIndex("");
    } catch (error) {
      setProblem(quickMarkErrorMessage(error));
    } finally {
      setBusy(null);
    }
  }

  return (
    <Card className="quick-mark">
      <section aria-labelledby={titleId} style={stack}>
        <h2 id={titleId} style={heading}>
          Mark a student present
        </h2>
        <p style={muted}>
          For someone in the room whose check-in didn't work. Recorded as marked by hand.
        </p>
        <form style={row} onSubmit={(event) => void lookUp(event)} noValidate>
          <div style={grow}>
            <TextInput
              label="Student index number"
              autoComplete="off"
              autoCapitalize="characters"
              spellcheck={false}
              maxLength={30}
              value={index}
              error={indexError || undefined}
              onInput={(event) => {
                setIndex(event.currentTarget.value);
                setIndexError("");
              }}
            />
          </div>
          <Button
            type="submit"
            variant="secondary"
            loading={busy === "lookup"}
            disabled={offline || busy !== null}
          >
            Find
          </Button>
        </form>

        {problem && (
          <p className="live-lecture__message" role="alert">
            <Icon name="warning" size={18} /> {problem}
          </p>
        )}

        {found && (
          <div style={stack} role="status">
            <p style={{ margin: 0 }}>
              <strong>{found.name}</strong>
              <span className="numeric"> · {found.indexNumber}</span>
            </p>
            <p style={muted}>{lookupStatusText(found.status)}</p>
            {found.status === "present" ? (
              <p style={{ margin: 0 }}>Already marked present. Nothing to do.</p>
            ) : (
              <>
                <TextInput
                  label="Reason (kept in the audit log)"
                  maxLength={500}
                  value={reason}
                  error={reasonError || undefined}
                  onInput={(event) => {
                    setReason(event.currentTarget.value);
                    setReasonError("");
                  }}
                />
                <Button
                  onClick={() => void mark()}
                  {...clickAttr("attendance.manual")}
                  loading={busy === "mark"}
                  disabled={offline || busy !== null}
                >
                  Mark present
                </Button>
              </>
            )}
          </div>
        )}
      </section>
    </Card>
  );
}
