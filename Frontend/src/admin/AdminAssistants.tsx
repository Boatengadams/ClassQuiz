import { useEffect, useState } from "react";
import {
  adminRemoveAssistant,
  assistantErrorMessage,
  courseCodes,
  listAllAssistants,
} from "../api/assistants";
import { ApiError } from "../api/client";
import type { Assistant } from "../api/types";
import { Button, EmptyState, Icon } from "../components/Foundation";
import Modal from "../components/Modal";
import { SkeletonList } from "../components/Skeleton";
import { showToast } from "../components/toast";

type List =
  | { state: "loading" }
  | { state: "error"; message: string }
  | { state: "ready"; items: Assistant[] };

const date = (iso: string) => new Date(iso).toLocaleDateString(undefined, { dateStyle: "medium" });

/** The admin's wording: the shared messages, except that the admin may remove anyone. */
function message(error: unknown): string {
  if (error instanceof ApiError && error.code === "forbidden")
    return "Only admins can do this. Sign in with the admin account.";
  return assistantErrorMessage(error);
}

/** F66: /admin/assistants. Every teaching assistant, their lecturer and courses; remove any of them (B46). */
export default function AdminAssistants() {
  const [list, setList] = useState<List>({ state: "loading" });
  const [removing, setRemoving] = useState<Assistant | null>(null);
  const [busy, setBusy] = useState(false);
  const [removeError, setRemoveError] = useState("");

  function load() {
    setList({ state: "loading" });
    listAllAssistants()
      .then((items) => setList({ state: "ready", items }))
      .catch((error: unknown) => setList({ state: "error", message: message(error) }));
  }

  useEffect(load, []);

  async function remove() {
    if (!removing) return;
    setBusy(true);
    setRemoveError("");
    try {
      await adminRemoveAssistant(removing.id);
      setRemoving(null);
      showToast("Assistant removed", {
        tone: "success",
        description: "They are signed out on every device.",
      });
      load();
    } catch (error) {
      setRemoveError(message(error));
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className="admin-page">
      <header className="admin-page__head">
        <h1>Teaching assistants</h1>
        <p>
          Lecturers invite their own assistants and choose the courses they help on. You can see all
          of them here and remove any.
        </p>
      </header>

      <section aria-labelledby="assistants-list-title">
        <div className="admin-section-head">
          <h2 id="assistants-list-title">
            Assistants{list.state === "ready" ? ` (${list.items.length})` : ""}
          </h2>
          <Button variant="secondary" size="sm" onClick={load}>
            <Icon name="refresh" size={18} /> Reload
          </Button>
        </div>
        {list.state === "loading" && <SkeletonList rows={3} label="Loading assistants" />}
        {list.state === "error" && (
          <EmptyState
            icon="warning"
            title="Couldn't load the assistants"
            description={list.message}
            action={
              <Button variant="secondary" onClick={load}>
                Try again
              </Button>
            }
          />
        )}
        {list.state === "ready" && list.items.length === 0 && (
          <p className="admin-muted">
            No teaching assistants yet. Lecturers invite them from their own Assistants page.
          </p>
        )}
        {list.state === "ready" && list.items.length > 0 && (
          <ul className="admin-list">
            {list.items.map((assistant) => (
              <li key={assistant.id} className="admin-list__item">
                <div>
                  <strong>{assistant.name}</strong>
                  <small>{assistant.email}</small>
                  <small>
                    Assistant to {assistant.lecturer.name} · {courseCodes(assistant.courses)}
                  </small>
                  <small>Joined {date(assistant.createdAt)}</small>
                </div>
                <Button
                  variant="ghost"
                  size="sm"
                  onClick={() => {
                    setRemoveError("");
                    setRemoving(assistant);
                  }}
                >
                  Remove
                </Button>
              </li>
            ))}
          </ul>
        )}
      </section>

      <Modal
        open={removing !== null}
        onClose={() => {
          if (!busy) setRemoving(null);
        }}
        icon={<Icon name="warning" />}
        title={removing ? `Remove ${removing.name}?` : ""}
        description="They are signed out everywhere and lose these courses."
        actions={
          <>
            <Button variant="secondary" onClick={() => setRemoving(null)} disabled={busy}>
              Keep assistant
            </Button>
            <Button variant="danger" loading={busy} onClick={() => void remove()}>
              Remove assistant
            </Button>
          </>
        }
      >
        {removeError && (
          <p className="form-error" role="alert">
            {removeError}
          </p>
        )}
      </Modal>
    </div>
  );
}
