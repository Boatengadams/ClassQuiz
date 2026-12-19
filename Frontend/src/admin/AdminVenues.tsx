import { lazy, Suspense, useCallback, useEffect, useState, type FormEvent } from "react";
import { Button, Icon, TextInput } from "../components/Foundation";
import Modal from "../components/Modal";
import { SkeletonList } from "../components/Skeleton";
import { ToastItem, ToastRegion } from "../components/Toast";
import { createVenue, deleteVenue, listVenues, updateVenue } from "./venueApi";
import {
  DEFAULT_MARGIN_M,
  validateMargin,
  cornersToPolygon,
  parsePastedGeoJson,
  polygonToCorners,
  validateVenue,
  venueError,
  type Corner,
  type Venue,
  type VenueFormErrors,
} from "./venueGeo";
import { clickAttr } from "../observability/analytics";

const VenueMap = lazy(() => import("./VenueMap"));

/** `margin` is the text in the margin field (whole metres, 0–100). */
type Draft = {
  id: string | null;
  name: string;
  corners: Corner[] | null;
  margin: string;
  key: string;
};

const NEW_DRAFT = (): Draft => ({
  id: null,
  name: "",
  corners: null,
  margin: String(DEFAULT_MARGIN_M),
  key: `new-${Date.now()}`,
});

/**
 * /admin/venues: admins draw and edit venue outlines. Shown inside the admin portal (AdminApp), which signs the
 * admin in; the server checks the ADMIN role again on every change.
 */
export default function AdminVenues({ offline }: { offline: boolean }) {
  const [venues, setVenues] = useState<Venue[] | null>(null);
  const [loadError, setLoadError] = useState("");
  const [draft, setDraft] = useState<Draft>(NEW_DRAFT);
  const [errors, setErrors] = useState<VenueFormErrors & { form?: string; margin?: string }>({});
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
      margin: String(venue.marginM),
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
    const margin = validateMargin(draft.margin);
    setErrors({ ...found, margin: "error" in margin ? margin.error : undefined });
    if (found.name || found.area || !draft.corners || "error" in margin) return;
    setSaving(true);
    try {
      const body = {
        name: draft.name.trim(),
        area: cornersToPolygon(draft.corners),
        marginM: margin.margin,
      };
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
    <>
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
                    <small>
                      {venue.area.coordinates[0].length - 1} corners · {venue.marginM} m margin
                    </small>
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
              Tap the corners of the room on the map, or stand at each corner and add it where you
              stand. Drag corners to fit, then test a spot before saving.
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
          <TextInput
            label="Margin around the outline (metres)"
            inputMode="numeric"
            maxLength={3}
            value={draft.margin}
            error={errors.margin}
            hint="Phones are often 10–40 m off indoors. Check-in also accepts this distance outside the outline (shaded on the map). 20 m suits most rooms."
            onInput={(event) => {
              const margin = event.currentTarget.value;
              setDraft((d) => ({ ...d, margin }));
              setErrors((e) => ({ ...e, margin: undefined }));
            }}
          />
          <div className={`venue-map-frame ${errors.area ? "has-error" : ""}`}>
            <Suspense fallback={<div className="venue-map venue-map--loading">Loading map</div>}>
              <VenueMap
                key={draft.key}
                initial={draft.corners}
                marginM={(() => {
                  const m = validateMargin(draft.margin);
                  return "margin" in m ? m.margin : 0;
                })()}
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
            <Button
              type="submit"
              loading={saving}
              disabled={saving || offline}
              {...clickAttr("venue.save")}
            >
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
    </>
  );
}
