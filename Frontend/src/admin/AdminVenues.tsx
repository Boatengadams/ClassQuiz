import { lazy, Suspense, useCallback, useEffect, useState, type FormEvent } from "react";
import { Button, EmptyState, Icon, OfflineBanner, TextInput } from "../components/Foundation";
import Modal from "../components/Modal";
import { SkeletonList } from "../components/Skeleton";
import { ToastItem, ToastRegion } from "../components/Toast";
import ClassQuizLogo from "../components/ClassQuizLogo";
import { restoreSession, type StaffUser } from "../api/auth";
import { createVenue, deleteVenue, listVenues, updateVenue } from "./venueApi";
import {
  cornersToPolygon,
  parsePastedGeoJson,
  polygonToCorners,
  validateVenue,
  venueError,
  type Corner,
  type Venue,
  type VenueFormErrors,
} from "./venueGeo";
import "./admin.css";

const VenueMap = lazy(() => import("./VenueMap"));

function useOnline(): boolean {
  const [online, setOnline] = useState(() => navigator.onLine);
  useEffect(() => {
    const on = () => setOnline(true);
    const off = () => setOnline(false);
    window.addEventListener("online", on);
    window.addEventListener("offline", off);
    return () => {
      window.removeEventListener("online", on);
      window.removeEventListener("offline", off);
    };
  }, []);
  return online;
}

type Gate =
  | { state: "checking" }
  | { state: "signed-out" }
  | { state: "not-admin"; user: StaffUser }
  | { state: "admin"; user: StaffUser };

/** /admin/venues: admins draw and edit venue outlines. Everyone else is refused (the server checks again). */
export default function AdminVenues() {
  const [gate, setGate] = useState<Gate>({ state: "checking" });
  const offline = !useOnline();

  useEffect(() => {
    void restoreSession().then((user) => {
      if (!user) setGate({ state: "signed-out" });
      else setGate(user.role === "ADMIN" ? { state: "admin", user } : { state: "not-admin", user });
    });
  }, []);

  if (gate.state === "checking") {
    return (
      <AdminShell offline={offline}>
        <SkeletonList rows={4} label="Checking your account" />
      </AdminShell>
    );
  }
  if (gate.state !== "admin") {
    return (
      <AdminShell offline={offline}>
        <div className="admin-refused">
          <EmptyState
            icon="warning"
            title={
              gate.state === "signed-out" ? "Sign in as an admin" : "Only admins can manage venues"
            }
            description={
              gate.state === "signed-out"
                ? "Venues are managed by ClassQuiz admins. Sign in with your admin account."
                : "Your account is a lecturer account. Ask an admin to add or change a venue."
            }
            action={
              <Button
                onClick={() =>
                  window.location.assign(gate.state === "signed-out" ? "/login" : "/lecturer")
                }
              >
                {gate.state === "signed-out" ? "Sign in" : "Back to my courses"}
              </Button>
            }
          />
        </div>
      </AdminShell>
    );
  }
  return <VenueManager offline={offline} user={gate.user} />;
}

function AdminShell({
  children,
  offline,
  user,
}: {
  children: React.ReactNode;
  offline: boolean;
  user?: StaffUser;
}) {
  return (
    <div className="admin-shell">
      {offline && <OfflineBanner />}
      <header className="admin-header">
        <a className="admin-brand" href="/lecturer">
          <span className="app-mark app-mark--small">
            <ClassQuizLogo />
          </span>
          <strong>Class Quiz</strong>
          <span className="admin-badge">Admin</span>
        </a>
        {user && <span className="admin-user">{user.name}</span>}
      </header>
      <main className="admin-main">{children}</main>
    </div>
  );
}

type Draft = { id: string | null; name: string; corners: Corner[] | null; key: string };

const NEW_DRAFT = (): Draft => ({ id: null, name: "", corners: null, key: `new-${Date.now()}` });

function VenueManager({ offline, user }: { offline: boolean; user: StaffUser }) {
  const [venues, setVenues] = useState<Venue[] | null>(null);
  const [loadError, setLoadError] = useState("");
  const [draft, setDraft] = useState<Draft>(NEW_DRAFT);
  const [errors, setErrors] = useState<VenueFormErrors & { form?: string }>({});
  const [saving, setSaving] = useState(false);
  const [confirmDelete, setConfirmDelete] = useState(false);
  const [deleting, setDeleting] = useState(false);
  const [pasteOpen, setPasteOpen] = useState(false);
  const [paste, setPaste] = useState("");
  const [toast, setToast] = useState("");

  const load = useCallback(() => {
    setLoadError("");
    listVenues()
      .then(setVenues)
      .catch((error: unknown) => {
        setVenues(null);
        setLoadError(venueError(error).message);
      });
  }, []);

  useEffect(load, [load]);

  useEffect(() => {
    if (!toast) return;
    const id = window.setTimeout(() => setToast(""), 4000);
    return () => window.clearTimeout(id);
  }, [toast]);

  const open = (venue: Venue) => {
    setDraft({
      id: venue.id,
      name: venue.name,
      corners: polygonToCorners(venue.area),
      key: `${venue.id}-${venue.updatedAt}`,
    });
    setErrors({});
    setPasteOpen(false);
  };

  const startNew = () => {
    setDraft(NEW_DRAFT());
    setErrors({});
  };

  async function save(event: FormEvent) {
    event.preventDefault();
    const found = validateVenue(draft.name, draft.corners);
    setErrors(found);
    if (found.name || found.area || !draft.corners) return;
    setSaving(true);
    try {
      const body = { name: draft.name.trim(), area: cornersToPolygon(draft.corners) };
      const saved = draft.id ? await updateVenue(draft.id, body) : await createVenue(body);
      setVenues((list) => {
        const rest = (list ?? []).filter((v) => v.id !== saved.id);
        return [...rest, saved].sort((a, b) => a.name.localeCompare(b.name));
      });
      open(saved);
      setToast(draft.id ? "Venue saved" : "Venue created");
    } catch (error) {
      const { field, message } = venueError(error);
      setErrors({ [field]: message });
    } finally {
      setSaving(false);
    }
  }

  async function remove() {
    if (!draft.id) return;
    setDeleting(true);
    try {
      await deleteVenue(draft.id);
      setVenues((list) => (list ?? []).filter((v) => v.id !== draft.id));
      setConfirmDelete(false);
      startNew();
      setToast("Venue deleted");
    } catch (error) {
      setConfirmDelete(false);
      setErrors({ form: venueError(error).message });
    } finally {
      setDeleting(false);
    }
  }

  function applyPaste() {
    try {
      const corners = parsePastedGeoJson(paste);
      setDraft((d) => ({ ...d, corners, key: `${d.id ?? "new"}-paste-${Date.now()}` }));
      setErrors((e) => ({ ...e, area: undefined }));
      setPaste("");
      setPasteOpen(false);
    } catch (error) {
      setErrors((e) => ({
        ...e,
        area: error instanceof Error ? error.message : "That GeoJSON couldn't be read.",
      }));
    }
  }

  const cornerCount = draft.corners ? cornersToPolygon(draft.corners).coordinates[0].length - 1 : 0;

  return (
    <AdminShell offline={offline} user={user}>
      <div className="venue-layout">
        <aside className="venue-list" aria-label="Venues">
          <div className="venue-list__head">
            <h1>Venues</h1>
            <Button size="sm" onClick={startNew}>
              New venue
            </Button>
          </div>
          {loadError ? (
            <div className="venue-list__error" role="alert">
              <p>{loadError}</p>
              <Button variant="secondary" size="sm" onClick={load}>
                <Icon name="refresh" size={18} /> Try again
              </Button>
            </div>
          ) : venues === null ? (
            <SkeletonList rows={4} label="Loading venues" />
          ) : venues.length === 0 ? (
            <p className="venue-list__empty">
              No venues yet. Draw the first lecture hall on the map.
            </p>
          ) : (
            <ul>
              {venues.map((venue) => (
                <li key={venue.id}>
                  <button
                    type="button"
                    className={venue.id === draft.id ? "is-selected" : ""}
                    aria-current={venue.id === draft.id ? "true" : undefined}
                    onClick={() => open(venue)}
                  >
                    <span>{venue.name}</span>
                    <small>{venue.area.coordinates[0].length - 1} corners</small>
                  </button>
                </li>
              ))}
            </ul>
          )}
        </aside>

        <form className="venue-editor" onSubmit={save} noValidate>
          <div className="venue-editor__head">
            <h2>{draft.id ? "Edit venue" : "New venue"}</h2>
            <p>
              Draw the outline with the polygon or rectangle tool, then drag the corners to fit the
              building. Drawing a new shape replaces the old one.
            </p>
          </div>
          {errors.form && (
            <p className="venue-alert" role="alert">
              <Icon name="warning" size={20} /> {errors.form}
            </p>
          )}
          <TextInput
            label="Venue name"
            maxLength={120}
            value={draft.name}
            error={errors.name}
            hint="For example Great Hall or Faculty of Business, Block B."
            onInput={(event) => {
              const name = event.currentTarget.value;
              setDraft((d) => ({ ...d, name }));
              setErrors((e) => ({ ...e, name: undefined }));
            }}
          />
          <div className={`venue-map-frame ${errors.area ? "has-error" : ""}`}>
            <Suspense fallback={<div className="venue-map venue-map--loading">Loading map</div>}>
              <VenueMap
                key={draft.key}
                initial={draft.corners}
                label={`Map for ${draft.name || "the new venue"}`}
                onChange={(corners) => {
                  setDraft((d) => ({ ...d, corners }));
                  setErrors((e) => ({ ...e, area: undefined }));
                }}
              />
            </Suspense>
          </div>
          <p className="venue-status" aria-live="polite">
            {cornerCount ? `Outline with ${cornerCount} corners.` : "No outline yet."}
          </p>
          {errors.area && (
            <p className="venue-alert" role="alert">
              <Icon name="warning" size={20} /> {errors.area}
            </p>
          )}
          <details
            className="venue-paste"
            open={pasteOpen}
            onToggle={(e) => setPasteOpen(e.currentTarget.open)}
          >
            <summary>Paste GeoJSON instead</summary>
            <label>
              <span>GeoJSON Polygon (for example from geojson.io)</span>
              <textarea
                rows={5}
                value={paste}
                spellcheck={false}
                onInput={(e) => setPaste(e.currentTarget.value)}
              />
            </label>
            <Button
              type="button"
              variant="secondary"
              size="sm"
              onClick={applyPaste}
              disabled={!paste.trim()}
            >
              Use this outline
            </Button>
          </details>
          <div className="venue-actions">
            {draft.id && (
              <Button
                type="button"
                variant="danger"
                onClick={() => setConfirmDelete(true)}
                disabled={saving || offline}
              >
                Delete venue
              </Button>
            )}
            <Button type="submit" loading={saving} disabled={saving || offline}>
              {draft.id ? "Save changes" : "Create venue"}
            </Button>
          </div>
        </form>
      </div>

      <Modal
        open={confirmDelete}
        onClose={() => setConfirmDelete(false)}
        title={`Delete ${draft.name}?`}
        description="Students can no longer check in at this venue. A venue that a lecture session uses can't be deleted."
        actions={
          <>
            <Button variant="secondary" onClick={() => setConfirmDelete(false)} disabled={deleting}>
              Keep venue
            </Button>
            <Button variant="danger" loading={deleting} onClick={() => void remove()}>
              Delete venue
            </Button>
          </>
        }
      />
      {toast && (
        <ToastRegion>
          <ToastItem title={toast} onClose={() => setToast("")} />
        </ToastRegion>
      )}
    </AdminShell>
  );
}
