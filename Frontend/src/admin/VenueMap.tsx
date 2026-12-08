import { useEffect, useRef, useState } from "react";
import L from "leaflet";
import "leaflet/dist/leaflet.css";
import { Icon } from "../components/Foundation";
import { addBaseLayers, DEFAULT_CENTER, MAX_ZOOM, NATIVE_ZOOM } from "../components/mapLayers";
import { bestFix, watchLocation, type TimedFix } from "../api/checkin";
import { checkVenuePoint } from "./venueApi";
import {
  bestInsertIndex,
  boxAround,
  commit,
  cornersToPolygon,
  insertCorner,
  locationProblem,
  marginStrokePx,
  midpoints,
  moveCorner,
  pointResultText,
  redo,
  removeCorner,
  startHistory,
  undo,
  venueError,
  type Corner,
  type History,
  type VenuePointResult,
} from "./venueGeo";

/** "Add corner where I stand" uses the best reading of the last few seconds, so walking on doesn't pick an old spot. */
const STAND_WINDOW_MS = 5_000;
const FIRST_FIX_WAIT_MS = 15_000;

type Test =
  | { state: "idle" }
  | { state: "checking"; at: Corner }
  | { state: "done"; at: Corner; result: VenuePointResult }
  | { state: "failed"; message: string };

const cornerIcon = (n: number, selected: boolean) =>
  L.divIcon({
    className: `venue-corner${selected ? " is-selected" : ""}`,
    html: `<span>${n}</span>`,
    iconSize: [44, 44],
  });

const addIcon = L.divIcon({
  className: "venue-midpoint",
  html: "<span>+</span>",
  iconSize: [44, 44],
});

/**
 * The venue outline editor (F39): a satellite map where the corners are always draggable, "+" handles between corners
 * add one, a selected corner can be removed, and every change can be undone. Tapping the empty map adds corners
 * until there are three. "Add corner where I stand" drops one at the admin's live location. "Test a spot" asks the
 * server whether check-in would count a tapped point (or the admin's location) as inside, with the margin.
 * Remount it (key) to load another venue.
 */
export default function VenueMap({
  initial,
  marginM,
  onChange,
  label,
}: {
  initial: Corner[] | null;
  /** Metres round the outline that count as inside: drawn as a shaded band. */
  marginM: number;
  onChange: (corners: Corner[] | null) => void;
  label: string;
}) {
  const container = useRef<HTMLDivElement>(null);
  const mapRef = useRef<L.Map | null>(null);
  const layers = useRef<L.LayerGroup | null>(null);
  const changeRef = useRef(onChange);
  changeRef.current = onChange;

  const [history, setHistory] = useState<History>(() => startHistory(initial ?? []));
  const [selected, setSelected] = useState<number | null>(null);
  const [testing, setTesting] = useState(false);
  const [test, setTest] = useState<Test>({ state: "idle" });
  const [tracking, setTracking] = useState(false);
  const [live, setLive] = useState<TimedFix | null>(null);
  const [note, setNote] = useState("");
  const corners = history.present;

  // the latest values for Leaflet's handlers, which are bound once
  const state = useRef({ corners, testing, marginM });
  state.current = { corners, testing, marginM };

  function change(next: Corner[], select: number | null = selected) {
    setHistory((h) => commit(h, next));
    setSelected(select !== null && select < next.length ? select : null);
    setTest({ state: "idle" });
    changeRef.current(next.length ? next : null);
  }

  function step(to: (h: History) => History) {
    const next = to(history);
    if (next === history) return;
    setHistory(next);
    setSelected(null);
    setTest({ state: "idle" });
    changeRef.current(next.present.length ? next.present : null);
  }

  // ── the map, once per mount ──
  useEffect(() => {
    if (!container.current) return;
    const map = L.map(container.current, { center: DEFAULT_CENTER, zoom: 16, maxZoom: MAX_ZOOM });
    addBaseLayers(map);
    mapRef.current = map;
    layers.current = L.layerGroup().addTo(map);
    if (initial && initial.length >= 3) {
      map.fitBounds(L.latLngBounds(initial.map((c) => [c.lat, c.lng] as L.LatLngTuple)), {
        padding: [48, 48],
        maxZoom: 19,
      });
    }
    map.on("click", (event: L.LeafletMouseEvent) => {
      const at = { lat: event.latlng.lat, lng: event.latlng.lng };
      const { corners: now, testing: isTesting } = state.current;
      if (isTesting) void runTest(at);
      else if (now.length < 3) change(insertCorner(now, now.length, at), now.length);
      else setSelected(null);
    });
    const resize = new ResizeObserver(() => map.invalidateSize());
    resize.observe(container.current);
    return () => {
      resize.disconnect();
      map.remove();
      mapRef.current = null;
    };
    // initial is read once per mount; the parent remounts with a key to load another venue
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  // ── the outline, its margin, the handles, the test pin and the live dot ──
  useEffect(() => {
    const map = mapRef.current;
    const group = layers.current;
    if (!map || !group) return;
    group.clearLayers();
    const points = corners.map((c) => [c.lat, c.lng] as L.LatLngTuple);

    let band: L.Polygon | null = null;
    let shape: L.Polygon | L.Polyline | null = null;
    if (points.length >= 3) {
      if (marginM > 0) {
        band = L.polygon(points, {
          className: "venue-margin",
          fill: false,
          lineJoin: "round",
          interactive: false,
        }).addTo(group);
      }
      shape = L.polygon(points, { className: "venue-outline", interactive: false }).addTo(group);
    } else if (points.length === 2) {
      shape = L.polyline(points, { className: "venue-outline", interactive: false }).addTo(group);
    }
    const sizeBand = () =>
      band?.setStyle({ weight: marginStrokePx(marginM, map.getCenter().lat, map.getZoom()) });
    sizeBand();
    map.on("zoomend", sizeBand);

    const handles: L.Marker[] = [];
    for (const mid of midpoints(corners)) {
      const handle = L.marker([mid.lat, mid.lng], {
        icon: addIcon,
        title: `Add a corner between ${mid.index} and ${(mid.index % corners.length) + 1}`,
        alt: "Add a corner here",
        zIndexOffset: -100,
      }).addTo(group);
      handle.on("click", () => change(insertCorner(corners, mid.index, mid), mid.index));
      handles.push(handle);
    }

    corners.forEach((corner, index) => {
      const marker = L.marker([corner.lat, corner.lng], {
        icon: cornerIcon(index + 1, index === selected),
        draggable: true,
        autoPan: true,
        title: `Corner ${index + 1}. Drag to move, tap to select.`,
        alt: `Corner ${index + 1}`,
        zIndexOffset: 100,
      }).addTo(group);
      marker.on("click", () => setSelected(index));
      // no state change until release: a re-render would redraw the layers and drop the marker mid-drag
      marker.on("dragstart", () => handles.forEach((h) => h.setOpacity(0)));
      marker.on("drag", () => {
        // the shape follows the finger; the change is committed once, on release
        const moved = points.map((p, i) => (i === index ? marker.getLatLng() : L.latLng(p)));
        shape?.setLatLngs(moved);
        band?.setLatLngs(moved);
      });
      marker.on("dragend", () => {
        const { lat, lng } = marker.getLatLng();
        change(moveCorner(corners, index, { lat, lng }), index);
      });
    });

    if (test.state === "checking" || test.state === "done") {
      L.circleMarker([test.at.lat, test.at.lng], {
        radius: 9,
        className: `venue-test-pin is-${test.state === "done" ? test.result.result : "checking"}`,
        interactive: false,
      }).addTo(group);
    }
    if (live) {
      L.circle([live.lat, live.lng], {
        radius: live.accuracy,
        className: "venue-map-accuracy",
        interactive: false,
      }).addTo(group);
      L.circleMarker([live.lat, live.lng], {
        radius: 7,
        className: "venue-map-you",
        interactive: false,
      }).addTo(group);
    }
    return () => {
      map.off("zoomend", sizeBand);
    };
    // change() is recreated each render; it is only called from handlers bound here
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [corners, selected, marginM, test, live]);

  // ── live location ──
  const fixes = useRef<TimedFix[]>([]);
  const stopWatch = useRef<(() => void) | null>(null);
  const waiters = useRef<Array<(fix: TimedFix | null) => void>>([]);
  const centred = useRef(false);

  function startTracking() {
    if (stopWatch.current) return;
    fixes.current = [];
    centred.current = false;
    setTracking(true);
    setNote("Finding you…");
    stopWatch.current = watchLocation(
      (fix) => {
        fixes.current = [...fixes.current.filter((f) => fix.at - f.at <= 30_000), fix];
        setLive(fix);
        setNote(`Live location, to within ${Math.round(fix.accuracy)} m.`);
        if (!centred.current && mapRef.current) {
          centred.current = true;
          mapRef.current.setView(
            [fix.lat, fix.lng],
            Math.max(mapRef.current.getZoom(), NATIVE_ZOOM),
          );
        }
        const waiting = waiters.current;
        waiters.current = [];
        waiting.forEach((w) => w(fix));
      },
      (error) => {
        // indoors a reading is sometimes slow or briefly lost: keep tracking unless location is blocked
        if (error.problem !== "denied" && fixes.current.length) return;
        stopTracking();
        setNote(
          locationProblem(error.problem === "denied" ? 1 : error.problem === "timeout" ? 3 : 2),
        );
      },
    );
  }

  function stopTracking() {
    stopWatch.current?.();
    stopWatch.current = null;
    setTracking(false);
    setLive(null);
    const waiting = waiters.current;
    waiters.current = [];
    waiting.forEach((w) => w(null));
  }

  useEffect(() => () => stopWatch.current?.(), []);

  /** The best reading of the last few seconds, starting tracking and waiting for one if needed. */
  function standingFix(): Promise<TimedFix | null> {
    const recent = bestFix(fixes.current, Date.now(), STAND_WINDOW_MS);
    if (recent) return Promise.resolve(recent);
    startTracking();
    return new Promise((done) => {
      waiters.current.push(done);
      window.setTimeout(() => {
        if (!waiters.current.includes(done)) return;
        waiters.current = waiters.current.filter((w) => w !== done);
        done(null);
      }, FIRST_FIX_WAIT_MS);
    });
  }

  const [standing, setStanding] = useState(false);

  async function addCornerHere() {
    setStanding(true);
    const fix = await standingFix();
    setStanding(false);
    if (!fix) {
      setNote(
        "Couldn't get your location. Allow location, move near a window or outside, and try again.",
      );
      return;
    }
    const now = state.current.corners;
    const here = { lat: fix.lat, lng: fix.lng };
    // after the selected corner (walking round the room), else into the nearest edge
    const at = selected !== null ? selected + 1 : bestInsertIndex(now, here);
    change(insertCorner(now, at, here), at);
    setNote(`Corner ${at + 1} added where you stand (to within ${Math.round(fix.accuracy)} m).`);
  }

  // ── test a spot ──
  async function runTest(at: Corner) {
    const { corners: now, marginM: margin } = state.current;
    if (now.length < 3) {
      setTest({ state: "failed", message: "Draw the outline first: it needs at least 3 corners." });
      return;
    }
    setTest({ state: "checking", at });
    try {
      const result = await checkVenuePoint({
        area: cornersToPolygon(now),
        marginM: margin,
        lat: at.lat,
        lng: at.lng,
      });
      setTest({ state: "done", at, result });
    } catch (error) {
      setTest({ state: "failed", message: venueError(error).message });
    }
  }

  async function testWhereIStand() {
    setStanding(true);
    const fix = await standingFix();
    setStanding(false);
    if (fix) void runTest({ lat: fix.lat, lng: fix.lng });
    else setTest({ state: "failed", message: "Couldn't get your location to test." });
  }

  function startWithBox() {
    const map = mapRef.current;
    if (!map) return;
    const centre = map.getCenter();
    // zoom in without animating: the layers are redrawn straight after, and a redraw during the zoom animation
    // leaves Leaflet's panes stuck half-zoomed
    map.setView(centre, Math.max(map.getZoom(), 19), { animate: false });
    change(boxAround({ lat: centre.lat, lng: centre.lng }, 20), null);
  }

  const hint = testing
    ? "Test a spot: tap the map, or test where you stand."
    : corners.length === 0
      ? "Tap the map at each corner of the room, or start with a box and drag its corners."
      : corners.length < 3
        ? `Tap the map to add corner ${corners.length + 1}.`
        : "Drag a corner to move it. Tap + to add one between two corners. Tap a corner to select it.";

  return (
    <div className={`venue-editor-map${testing ? " is-testing" : ""}`}>
      <div className="venue-tools" role="toolbar" aria-label="Outline tools">
        <button
          type="button"
          onClick={() => step(undo)}
          disabled={!history.past.length}
          aria-label="Undo"
          title="Undo"
        >
          <ToolIcon d="M9 14 4 9l5-5M4 9h11a5 5 0 0 1 0 10h-3" />
        </button>
        <button
          type="button"
          onClick={() => step(redo)}
          disabled={!history.future.length}
          aria-label="Redo"
          title="Redo"
        >
          <ToolIcon d="m15 14 5-5-5-5M20 9H9a5 5 0 0 0 0 10h3" />
        </button>
        <span className="venue-tools__gap" aria-hidden="true" />
        <button type="button" onClick={() => void addCornerHere()} disabled={standing || testing}>
          <Icon name="location" size={18} />{" "}
          {standing ? "Finding you…" : "Add corner where I stand"}
        </button>
        <button
          type="button"
          onClick={() => selected !== null && change(removeCorner(corners, selected), null)}
          disabled={selected === null || testing}
        >
          <ToolIcon d="M4 7h16M10 11v6M14 11v6M6 7l1 13h10l1-13M9 7V4h6v3" />
          {selected !== null ? `Remove corner ${selected + 1}` : "Remove corner"}
        </button>
        {corners.length === 0 ? (
          <button type="button" onClick={startWithBox} disabled={testing}>
            <ToolIcon d="M4 4h16v16H4z" /> Start with a box
          </button>
        ) : (
          <button type="button" onClick={() => change([], null)} disabled={testing}>
            <Icon name="close" size={18} /> Clear outline
          </button>
        )}
        <span className="venue-tools__gap" aria-hidden="true" />
        <button
          type="button"
          aria-pressed={testing}
          className={testing ? "is-on" : ""}
          onClick={() => {
            setTesting((t) => !t);
            setTest({ state: "idle" });
            setSelected(null);
          }}
        >
          <Icon name="check" size={18} /> Test a spot
        </button>
        {testing && (
          <button type="button" onClick={() => void testWhereIStand()} disabled={standing}>
            <Icon name="location" size={18} /> {standing ? "Finding you…" : "Test where I stand"}
          </button>
        )}
        <button
          type="button"
          aria-pressed={tracking}
          className={tracking ? "is-on" : ""}
          onClick={() => (tracking ? stopTracking() : startTracking())}
        >
          <ToolIcon d="M12 8a4 4 0 1 0 0 8 4 4 0 0 0 0-8zM12 2v3M12 19v3M2 12h3M19 12h3" />
          {tracking ? "Hide my location" : "Show my location"}
        </button>
      </div>

      {/* The class never changes: Leaflet adds its own classes to this element, and a re-render would drop them. */}
      <div ref={container} className="venue-map" role="region" aria-label={label} />

      <div className="venue-map-note" role="status" aria-live="polite">
        {test.state === "checking" ? (
          <span>Checking that spot…</span>
        ) : test.state === "done" ? (
          <span className={`venue-test is-${test.result.result}`}>
            {pointResultText(test.result)}
          </span>
        ) : test.state === "failed" ? (
          <span className="venue-test is-outside">{test.message}</span>
        ) : (
          <span>{note || hint}</span>
        )}
      </div>
    </div>
  );
}

function ToolIcon({ d }: { d: string }) {
  return (
    <svg
      viewBox="0 0 24 24"
      width="18"
      height="18"
      aria-hidden="true"
      fill="none"
      stroke="currentColor"
      stroke-width="2"
      stroke-linecap="round"
      stroke-linejoin="round"
    >
      <path d={d} />
    </svg>
  );
}
