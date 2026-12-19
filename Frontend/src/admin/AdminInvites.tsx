import { useEffect, useState, type FormEvent } from "react";
import {
  adminErrorMessage,
  createInvite,
  inviteLink,
  listInvites,
  revokeInvite,
} from "../api/admin";
import { ApiError } from "../api/client";
import { listLecturerAccounts } from "../api/courses";
import type { Invite, InviteCreated, LecturerAccount } from "../api/types";
import { Button, EmptyState, Icon, TextInput } from "../components/Foundation";
import Modal from "../components/Modal";
import { SkeletonList } from "../components/Skeleton";
import { clickAttr } from "../observability/analytics";

type List =
  | { state: "loading" }
  | { state: "error"; message: string }
  | { state: "ready"; items: Invite[]; nextCursor: string | null; loadingMore: boolean };

const STATUS_TEXT: Record<Invite["status"], string> = {
  pending: "Waiting",
  used: "Used",
  revoked: "Revoked",
  expired: "Expired",
};

const dateTime = (iso: string) =>
  new Date(iso).toLocaleString(undefined, { dateStyle: "medium", timeStyle: "short" });

/** /admin/invites: invite a lecturer by email and pass the one-time sign-up link on. */
export default function AdminInvites() {
  const [email, setEmail] = useState("");
  const [emailError, setEmailError] = useState("");
  const [creating, setCreating] = useState(false);
  const [created, setCreated] = useState<InviteCreated | null>(null);
  const [copied, setCopied] = useState(false);
  const [list, setList] = useState<List>({ state: "loading" });
  const [revoking, setRevoking] = useState<Invite | null>(null);
  const [revokeBusy, setRevokeBusy] = useState(false);
  const [revokeError, setRevokeError] = useState("");
  const [joined, setJoined] = useState<
    | { state: "loading" }
    | { state: "error"; message: string }
    | { state: "ready"; items: LecturerAccount[] }
  >({ state: "loading" });

  function load() {
    setList({ state: "loading" });
    setJoined({ state: "loading" });
    listLecturerAccounts()
      .then((items) => setJoined({ state: "ready", items }))
      .catch((error: unknown) => setJoined({ state: "error", message: adminErrorMessage(error) }));
    listInvites()
      .then((page) =>
        setList({
          state: "ready",
          items: page.items,
          nextCursor: page.nextCursor,
          loadingMore: false,
        }),
      )
      .catch((error: unknown) => setList({ state: "error", message: adminErrorMessage(error) }));
  }

  useEffect(load, []);

  function loadMore() {
    if (list.state !== "ready" || !list.nextCursor) return;
    const current = list;
    setList({ ...current, loadingMore: true });
    listInvites({ cursor: current.nextCursor })
      .then((page) =>
        setList({
          state: "ready",
          items: [...current.items, ...page.items],
          nextCursor: page.nextCursor,
          loadingMore: false,
        }),
      )
      .catch(() => setList({ ...current, loadingMore: false }));
  }

  async function submit(event: FormEvent) {
    event.preventDefault();
    const value = email.trim();
    if (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(value)) {
      setEmailError("Enter the lecturer's email address.");
      return;
    }
    setCreating(true);
    setEmailError("");
    setCreated(null);
    setCopied(false);
    try {
      const invite = await createInvite(value);
      setCreated(invite);
      setEmail("");
      load();
    } catch (error) {
      const fields =
        error instanceof ApiError && error.code === "validation_failed"
          ? (error.body as { fields?: Record<string, string> } | undefined)?.fields
          : undefined;
      setEmailError(fields?.email ?? adminErrorMessage(error));
    } finally {
      setCreating(false);
    }
  }

  async function copy(link: string) {
    try {
      await navigator.clipboard.writeText(link);
      setCopied(true);
    } catch {
      setCopied(false);
    }
  }

  async function revoke() {
    if (!revoking) return;
    setRevokeBusy(true);
    setRevokeError("");
    try {
      await revokeInvite(revoking.id);
      setRevoking(null);
      load();
    } catch (error) {
      setRevokeError(adminErrorMessage(error));
    } finally {
      setRevokeBusy(false);
    }
  }

  const link = created ? inviteLink(created.token) : "";

  return (
    <div className="admin-page">
      <header className="admin-page__head">
        <h1>Invite lecturers</h1>
        <p>
          Lecturers join by invite only. Each invite works once, only for its email, for 7 days.
          Creating a new invite for the same email cancels the old one.
        </p>
      </header>

      <form
        className="admin-card admin-invite-form"
        onSubmit={(event) => void submit(event)}
        noValidate
      >
        <TextInput
          label="Lecturer's email"
          type="email"
          autoComplete="off"
          value={email}
          error={emailError || undefined}
          onInput={(event) => {
            setEmail(event.currentTarget.value);
            setEmailError("");
          }}
        />
        <Button
          type="submit"
          loading={creating}
          disabled={creating}
          {...clickAttr("lecturer.invite")}
        >
          Create invite
        </Button>
      </form>

      {created && (
        <section className="admin-card admin-invite-link" aria-live="polite">
          <h2>Invite for {created.email}</h2>
          <p>
            Copy this link now and send it to the lecturer privately (email or WhatsApp). It is
            shown only once and works until {dateTime(created.expiresAt)}.
          </p>
          <label className="field">
            <span>Sign-up link</span>
            <input readOnly value={link} onFocus={(event) => event.currentTarget.select()} />
          </label>
          <div className="admin-row-actions">
            <Button onClick={() => void copy(link)}>{copied ? "Copied" : "Copy link"}</Button>
            <Button variant="secondary" onClick={() => setCreated(null)}>
              Done
            </Button>
          </div>
        </section>
      )}

      <section aria-labelledby="joined-title">
        <div className="admin-section-head">
          <h2 id="joined-title">
            Lecturers who have joined{joined.state === "ready" ? ` (${joined.items.length})` : ""}
          </h2>
        </div>
        {joined.state === "loading" && <SkeletonList rows={2} label="Loading lecturers" />}
        {joined.state === "error" && (
          <EmptyState
            icon="warning"
            title="Couldn't load the lecturers"
            description={joined.message}
            action={
              <Button variant="secondary" onClick={load}>
                Try again
              </Button>
            }
          />
        )}
        {joined.state === "ready" && joined.items.length === 0 && (
          <p className="admin-muted">
            No lecturers yet. They appear here as soon as they sign up with their invite link.
          </p>
        )}
        {joined.state === "ready" && joined.items.length > 0 && (
          <ul className="admin-list">
            {joined.items.map((lecturer) => (
              <li key={lecturer.id} className="admin-list__item">
                <div>
                  <strong>{lecturer.name}</strong>
                  <small>{lecturer.email}</small>
                </div>
                <span className="admin-status admin-status--used">Joined</span>
              </li>
            ))}
          </ul>
        )}
      </section>

      <section aria-labelledby="invite-list-title">
        <div className="admin-section-head">
          <h2 id="invite-list-title">Invites</h2>
          <Button variant="secondary" size="sm" onClick={load}>
            <Icon name="refresh" size={18} /> Reload
          </Button>
        </div>
        {list.state === "loading" && <SkeletonList rows={3} label="Loading invites" />}
        {list.state === "error" && (
          <EmptyState
            icon="warning"
            title="Couldn't load the invites"
            description={list.message}
            action={
              <Button variant="secondary" onClick={load}>
                Try again
              </Button>
            }
          />
        )}
        {list.state === "ready" && list.items.length === 0 && (
          <EmptyState
            icon="inbox"
            title="No invites yet"
            description="Invite your first lecturer with the form above."
            action={null}
          />
        )}
        {list.state === "ready" && list.items.length > 0 && (
          <>
            <ul className="admin-list">
              {list.items.map((invite) => (
                <li key={invite.id} className="admin-list__item">
                  <div>
                    <strong>{invite.email}</strong>
                    <small>
                      Created {dateTime(invite.createdAt)} by {invite.createdBy}
                      {invite.status === "pending" && ` · expires ${dateTime(invite.expiresAt)}`}
                      {invite.usedAt && ` · used ${dateTime(invite.usedAt)}`}
                    </small>
                  </div>
                  <span className={`admin-status admin-status--${invite.status}`}>
                    {STATUS_TEXT[invite.status]}
                  </span>
                  {invite.status === "pending" && (
                    <Button
                      variant="secondary"
                      size="sm"
                      onClick={() => {
                        setRevokeError("");
                        setRevoking(invite);
                      }}
                    >
                      Revoke
                    </Button>
                  )}
                </li>
              ))}
            </ul>
            {list.nextCursor && (
              <Button variant="secondary" loading={list.loadingMore} onClick={loadMore}>
                Load more
              </Button>
            )}
          </>
        )}
      </section>

      <Modal
        open={revoking !== null}
        onClose={() => setRevoking(null)}
        title={`Revoke the invite for ${revoking?.email ?? ""}?`}
        description="The link stops working. You can create a new invite later."
        actions={
          <>
            <Button variant="secondary" onClick={() => setRevoking(null)} disabled={revokeBusy}>
              Keep invite
            </Button>
            <Button variant="danger" loading={revokeBusy} onClick={() => void revoke()}>
              Revoke invite
            </Button>
          </>
        }
      >
        {revokeError && (
          <p className="venue-alert" role="alert">
            <Icon name="warning" size={20} /> {revokeError}
          </p>
        )}
      </Modal>
    </div>
  );
}
