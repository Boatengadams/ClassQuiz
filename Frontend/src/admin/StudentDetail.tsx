import { useCallback, useEffect, useState } from "react";
import {
  adminErrorMessage,
  getStudentDetail,
  historyText,
  issueLinkCode,
  linkCodeValidText,
  pendingLinkCodeText,
  percentText,
  removeStudentPasskey,
  resetStudentPasskeys,
  spacedCode,
  unlinkStudent,
} from "../api/admin";
import { FLAG_TEXT } from "../api/lecture";
import type { LinkCode, Passkey, StudentDetail as Detail } from "../api/types";
import { Button, EmptyState, Icon } from "../components/Foundation";
import Modal from "../components/Modal";
import { SkeletonList } from "../components/Skeleton";
import { showToast } from "../components/toast";
import PasswordConfirm from "./PasswordConfirm";

type Load =
  | { state: "loading" }
  | { state: "error"; message: string }
  | { state: "ready"; detail: Detail; refreshing: boolean };

type Action =
  | { kind: "remove"; device: Passkey }
  | { kind: "reset" }
  | { kind: "unlink" }
  | { kind: "code" };

const when = (iso: string | null | undefined): string =>
  iso
    ? new Date(iso).toLocaleString(undefined, { dateStyle: "medium", timeStyle: "short" })
    : "Never";

const flagText = (flag: string): string => (FLAG_TEXT as Record<string, string>)[flag] ?? flag;

const STATUS_TEXT = { present: "Present", absent: "Absent", excused: "Excused" } as const;

function actionText(action: Action, index: string, linked: boolean) {
  switch (action.kind) {
    case "remove":
      return {
        title: `Remove "${action.device.label}" for ${index}?`,
        description:
          "The student can no longer sign in with this device and every device of theirs signs in again. Their other device keeps working.",
        button: "Remove device",
        done: `Removed "${action.device.label}".`,
      };
    case "reset":
      return {
        title: `Reset all devices for ${index}?`,
        description:
          "Deletes every passkey and turns off their notifications, and signs the student out. They sign in with Google and add a new passkey.",
        button: "Reset all",
        done: `All devices reset for ${index}.`,
      };
    case "code":
      return {
        title: `Give ${index} a link code?`,
        description:
          "The code lets this student link their Google account with their index number instead of the ref number. It works once, for 24 hours, and replaces any code given before.",
        button: "Make code",
        done: "",
      };
    case "unlink":
      return linked
        ? {
            title: `Unlink the Google account for ${index}?`,
            description:
              "Removes the Google link, clears every link lock on this index and signs the student out. They link again with Google, their index number and ref number.",
            button: "Unlink",
            done: `Unlinked ${index}. The student can link again.`,
          }
        : {
            title: `Clear the link locks for ${index}?`,
            description:
              "Clears every Google account's link lock and failed attempts on this index, so the student can try linking again.",
            button: "Clear locks",
            done: `Link locks cleared for ${index}.`,
          };
  }
}

/** /admin/students/:id: everything about one student, and the password-confirmed account actions. */
export default function StudentDetail({
  studentId,
  onBack,
}: {
  studentId: string;
  onBack: () => void;
}) {
  const [load, setLoad] = useState<Load>({ state: "loading" });
  const [action, setAction] = useState<Action | null>(null);
  /** The new code: in memory only while its dialog is open, then gone. */
  const [issued, setIssued] = useState<LinkCode | null>(null);
  const [copied, setCopied] = useState(false);

  const fetchDetail = useCallback(
    (refreshing: boolean) => {
      if (!refreshing) setLoad({ state: "loading" });
      return getStudentDetail(studentId)
        .then((detail) => setLoad({ state: "ready", detail, refreshing: false }))
        .catch((error: unknown) => {
          if (refreshing) {
            setLoad((current) =>
              current.state === "ready" ? { ...current, refreshing: false } : current,
            );
            showToast("Couldn't refresh the page", { description: adminErrorMessage(error) });
            return;
          }
          setLoad({ state: "error", message: adminErrorMessage(error) });
        });
    },
    [studentId],
  );

  useEffect(() => {
    void fetchDetail(false);
  }, [fetchDetail]);

  const back = (
    <Button variant="ghost" size="sm" onClick={onBack}>
      ← All students
    </Button>
  );

  if (load.state === "loading") {
    return (
      <div className="admin-page">
        <div>{back}</div>
        <SkeletonList rows={5} label="Loading the student" />
      </div>
    );
  }
  if (load.state === "error") {
    return (
      <div className="admin-page">
        <div>{back}</div>
        <EmptyState
          icon="warning"
          title="Couldn't load this student"
          description={load.message}
          action={
            <Button variant="secondary" onClick={() => void fetchDetail(false)}>
              Try again
            </Button>
          }
        />
      </div>
    );
  }

  const { detail } = load;
  const { account } = detail;
  const name = account.names.join(" / ") || "No name on the register";
  const text = action ? actionText(action, account.indexNumber, account.linked) : null;

  async function confirm(password: string) {
    if (!action || !text) return;
    if (action.kind === "code") {
      const code = await issueLinkCode(studentId, password);
      setAction(null);
      setCopied(false);
      setIssued(code);
    } else {
      if (action.kind === "remove")
        await removeStudentPasskey(studentId, action.device.id, password);
      else if (action.kind === "reset") await resetStudentPasskeys(studentId, password);
      else await unlinkStudent(studentId, password);
      setAction(null);
      showToast(text.done);
    }
    setLoad((current) => (current.state === "ready" ? { ...current, refreshing: true } : current));
    await fetchDetail(true);
  }

  return (
    <div className="admin-page student-detail" aria-busy={load.refreshing || undefined}>
      <div>{back}</div>
      <header className="admin-page__head">
        <h1>{name}</h1>
        <p className="numeric">Index {account.indexNumber}</p>
      </header>

      <section className="admin-card" aria-labelledby="student-profile">
        <div className="admin-section-head">
          <h2 id="student-profile">Profile and link</h2>
          <div className="admin-section-head__actions">
            {!account.linked && (
              <Button variant="secondary" size="sm" onClick={() => setAction({ kind: "code" })}>
                Give link code
              </Button>
            )}
            {(account.linked || account.locked) && (
              <Button variant="secondary" size="sm" onClick={() => setAction({ kind: "unlink" })}>
                {account.linked ? "Unlink Google" : "Clear link locks"}
              </Button>
            )}
          </div>
        </div>
        {!account.linked && account.linkCodeExpiresAt && (
          <p className="link-code-pending" role="status">
            <Icon name="info" size={20} /> {pendingLinkCodeText(account.linkCodeExpiresAt)}
          </p>
        )}
        <dl className="student-facts">
          <div>
            <dt>Classes</dt>
            <dd>{detail.classes.length ? detail.classes.map((c) => c.name).join(", ") : "None"}</dd>
          </div>
          <div>
            <dt>Courses</dt>
            <dd>{account.courses.length ? account.courses.join(", ") : "None"}</dd>
          </div>
          <div>
            <dt>Google account</dt>
            <dd>
              <span className={`admin-status admin-status--${account.linked ? "used" : "pending"}`}>
                {account.linked ? `Linked ${when(account.linkedAt)}` : "Not linked"}
              </span>
            </dd>
          </div>
          <div>
            <dt>Consent notice</dt>
            <dd>{account.consentAt ? `Accepted ${when(account.consentAt)}` : "Not yet"}</dd>
          </div>
          <div>
            <dt>Link lockouts</dt>
            <dd>
              {account.locked
                ? `${account.lockedAccounts} Google ${account.lockedAccounts === 1 ? "account" : "accounts"} locked out`
                : "None"}
              {account.failedAttempts24h > 0 &&
                ` · ${account.failedAttempts24h} failed attempts in 24 h`}
            </dd>
          </div>
          {account.refConflict && (
            <div>
              <dt>Register</dt>
              <dd>
                <span className="admin-status admin-status--revoked">Ref conflict</span> Their
                register rows disagree on ref, so linking fails until a row is fixed.
              </dd>
            </div>
          )}
        </dl>
      </section>

      <section className="admin-card" aria-labelledby="student-devices">
        <div className="admin-section-head">
          <h2 id="student-devices">Devices</h2>
          {detail.devices.length > 0 && (
            <Button variant="secondary" size="sm" onClick={() => setAction({ kind: "reset" })}>
              Reset all
            </Button>
          )}
        </div>
        <p>
          Notifications are on for {detail.notificationDevices}{" "}
          {detail.notificationDevices === 1 ? "device" : "devices"}.
        </p>
        {detail.devices.length === 0 ? (
          <p>No passkeys. The student adds one the next time they sign in with Google.</p>
        ) : (
          <ul className="admin-list">
            {detail.devices.map((device) => (
              <li key={device.id} className="admin-list__item">
                <div>
                  <strong>{device.label}</strong>
                  <small>
                    Added {when(device.createdAt)} · Last used {when(device.lastUsedAt)}
                  </small>
                </div>
                <Button
                  variant="secondary"
                  size="sm"
                  aria-label={`Remove ${device.label}`}
                  onClick={() => setAction({ kind: "remove", device })}
                >
                  Remove
                </Button>
              </li>
            ))}
          </ul>
        )}
      </section>

      <section className="admin-card" aria-labelledby="student-attendance">
        <h2 id="student-attendance">Attendance per course</h2>
        {detail.attendance.length === 0 ? (
          <p>No lectures held on their courses yet.</p>
        ) : (
          <table className="detail-table">
            <thead>
              <tr>
                <th scope="col">Course</th>
                <th scope="col">Held</th>
                <th scope="col">Attended</th>
                <th scope="col">Excused</th>
                <th scope="col">%</th>
              </tr>
            </thead>
            <tbody>
              {detail.attendance.map((row) => (
                <tr key={row.courseId}>
                  <th scope="row">
                    {row.courseCode}
                    <small>{row.courseTitle}</small>
                  </th>
                  <td className="numeric">{row.held}</td>
                  <td className="numeric">{row.attended}</td>
                  <td className="numeric">{row.excused}</td>
                  <td className="numeric">{percentText(row.percent)}</td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </section>

      <section className="admin-card" aria-labelledby="student-checkins">
        <h2 id="student-checkins">Last 20 check-ins</h2>
        {detail.recentCheckIns.length === 0 ? (
          <p>No check-ins yet.</p>
        ) : (
          <ul className="admin-list">
            {detail.recentCheckIns.map((row) => (
              <li key={`${row.lectureSessionId}-${row.at}`} className="admin-list__item">
                <div>
                  <strong>
                    {row.courseCode} · {STATUS_TEXT[row.status]}
                  </strong>
                  <small>
                    {when(row.at)} · {row.source === "manual" ? "Marked by hand" : "Checked in"}
                  </small>
                  {row.flags.length > 0 && (
                    <span className="admin-tags">
                      {row.flags.map((flag) => (
                        <span key={flag} className="admin-status admin-status--revoked">
                          <Icon name="warning" size={14} /> {flagText(flag)}
                        </span>
                      ))}
                    </span>
                  )}
                </div>
              </li>
            ))}
          </ul>
        )}
      </section>

      <section className="admin-card" aria-labelledby="student-quizzes">
        <h2 id="student-quizzes">Quiz results</h2>
        {detail.quizResults.length === 0 ? (
          <p>No quizzes played yet.</p>
        ) : (
          <table className="detail-table">
            <thead>
              <tr>
                <th scope="col">Quiz</th>
                <th scope="col">When</th>
                <th scope="col">Score</th>
              </tr>
            </thead>
            <tbody>
              {detail.quizResults.map((row) => (
                <tr key={row.runId}>
                  <th scope="row">
                    {row.quizTitle}
                    <small>{row.courseCode}</small>
                  </th>
                  <td>{when(row.at)}</td>
                  <td className="numeric">
                    {row.correct} / {row.total}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </section>

      <section className="admin-card" aria-labelledby="student-history">
        <h2 id="student-history">Admin history</h2>
        {detail.history.length === 0 ? (
          <p>No staff actions on this student yet.</p>
        ) : (
          <ul className="admin-list">
            {detail.history.map((row, index) => (
              <li key={`${row.at}-${index}`} className="admin-list__item">
                <div>
                  <strong>{historyText(row.action)}</strong>
                  <small>
                    {row.actor} · {when(row.at)}
                    {row.reason ? ` · ${row.reason}` : ""}
                  </small>
                </div>
              </li>
            ))}
          </ul>
        )}
      </section>

      <Modal
        open={issued !== null}
        onClose={() => {
          setIssued(null);
          setCopied(false);
        }}
        title={`Link code for ${account.indexNumber}`}
        description="Shown only now. The student enters it with their index number on the link screen."
        actions={
          <>
            <Button
              variant="secondary"
              onClick={() => {
                if (!issued) return;
                navigator.clipboard
                  .writeText(issued.code)
                  .then(() => setCopied(true))
                  .catch(() => setCopied(false));
              }}
            >
              {copied ? "Copied" : "Copy"}
            </Button>
            <Button
              onClick={() => {
                setIssued(null);
                setCopied(false);
              }}
            >
              Done
            </Button>
          </>
        }
      >
        {issued && (
          <div className="link-code">
            <p className="link-code__value numeric" aria-label={issued.code.split("").join(" ")}>
              {spacedCode(issued.code)}
            </p>
            <p>{linkCodeValidText(issued.expiresAt)}</p>
            {copied && (
              <p className="field-hint" role="status">
                Copied to the clipboard.
              </p>
            )}
          </div>
        )}
      </Modal>

      <PasswordConfirm
        open={action !== null}
        title={text?.title ?? ""}
        description={text?.description ?? ""}
        confirmLabel={text?.button ?? ""}
        onClose={() => setAction(null)}
        onConfirm={confirm}
      />
    </div>
  );
}
