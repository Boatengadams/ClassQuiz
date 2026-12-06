import { useEffect, useRef, useState } from "react";
import L from "leaflet";
import "@geoman-io/leaflet-geoman-free";
import "leaflet/dist/leaflet.css";
import "@geoman-io/leaflet-geoman-free/dist/leaflet-geoman.css";
import { locationProblem, type Corner } from "./venueGeo";

/** KNUST, Kumasi: where the map opens when there is no outline yet. */
const DEFAULT_CENTER: L.LatLngExpression = [6.6745, -1.5716];

/** OpenStreetMap has tiles up to 19; past that Leaflet enlarges them, so corners can be placed more precisely. */
const NATIVE_ZOOM = 19;
const MAX_ZOOM = 22;

type Locating = "off" | "waiting" | "on";

function cornersOf(layer: L.Polygon): Corner[] {
  const rings = layer.getLatLngs() as L.LatLng[][];
  return (rings[0] ?? []).map(({ lat, lng }) => ({ lat, lng }));
}

/**
 * A Leaflet map (OpenStreetMap tiles) with Geoman tools for one outline: draw a polygon or rectangle, drag its
 * corners, move it or remove it. Drawing a new shape replaces the old one. Remount it (key) to load another venue.
 */
export default function VenueMap({
  initial,
  onChange,
  label,
}: {
  initial: Corner[] | null;
  onChange: (corners: Corner[] | null) => void;
  label: string;
}) {
  const container = useRef<HTMLDivElement>(null);
  const changeRef = useRef(onChange);
  changeRef.current = onChange;
  const [locating, setLocating] = useState<Locating>("off");
  const [locationNote, setLocationNote] = useState("");

  useEffect(() => {
    if (!container.current) return;
    const map = L.map(container.current, {
      center: DEFAULT_CENTER,
      zoom: 16,
      maxZoom: MAX_ZOOM,
      zoomControl: true,
    });
    L.tileLayer("https://tile.openstreetmap.org/{z}/{x}/{y}.png", {
      maxZoom: MAX_ZOOM,
      maxNativeZoom: NATIVE_ZOOM,
      attribution:
        '&copy; <a href="https://www.openstreetmap.org/copyright">OpenStreetMap</a> contributors',
    }).addTo(map);

    let outline: L.Polygon | null = null;
    const report = () => changeRef.current(outline ? cornersOf(outline) : null);
    const watch = (layer: L.Polygon) => {
      layer.on("pm:edit pm:dragend pm:rotateend", report);
      layer.on("pm:remove", () => {
        if (outline === layer) outline = null;
        report();
      });
    };

    if (initial && initial.length >= 3) {
      outline = L.polygon(initial.map((c) => [c.lat, c.lng] as L.LatLngTuple)).addTo(map);
      watch(outline);
      map.fitBounds(outline.getBounds(), { padding: [32, 32], maxZoom: 18 });
    }

    map.pm.setGlobalOptions({ allowSelfIntersection: false, snappable: true });
    map.pm.addControls({
      position: "topleft",
      drawMarker: false,
      drawCircleMarker: false,
      drawPolyline: false,
      drawCircle: false,
      drawText: false,
      cutPolygon: false,
      rotateMode: false,
      drawPolygon: true,
      drawRectangle: true,
      editMode: true,
      dragMode: true,
      removalMode: true,
    });

    map.on("pm:create", (event) => {
      const layer = event.layer as L.Polygon;
      if (outline) map.removeLayer(outline);
      outline = layer;
      watch(layer);
      report();
    });

    // Live location: a dot that follows the admin while they walk the building. It stays in this browser.
    let watchId: number | null = null;
    let dot: L.CircleMarker | null = null;
    let ring: L.Circle | null = null;
    let centred = false;
    const stopWatching = () => {
      if (watchId !== null) navigator.geolocation.clearWatch(watchId);
      watchId = null;
      dot?.remove();
      ring?.remove();
      dot = null;
      ring = null;
      setLocating("off");
    };
    const startWatching = () => {
      if (!("geolocation" in navigator)) {
        setLocationNote("This browser can't share its location.");
        return;
      }
      centred = false;
      setLocating("waiting");
      setLocationNote("Finding you…");
      watchId = navigator.geolocation.watchPosition(
        ({ coords }) => {
          const here: L.LatLngTuple = [coords.latitude, coords.longitude];
          if (!dot || !ring) {
            ring = L.circle(here, {
              radius: coords.accuracy,
              className: "venue-map-accuracy",
              interactive: false,
            }).addTo(map);
            dot = L.circleMarker(here, {
              radius: 7,
              className: "venue-map-you",
              interactive: false,
            }).addTo(map);
          } else {
            dot.setLatLng(here);
            ring.setLatLng(here).setRadius(coords.accuracy);
          }
          if (!centred) {
            map.setView(here, Math.max(map.getZoom(), NATIVE_ZOOM));
            centred = true;
          }
          setLocating("on");
          setLocationNote(`You are here, to within ${Math.round(coords.accuracy)} m.`);
        },
        (error) => {
          stopWatching();
          setLocationNote(locationProblem(error.code));
        },
        { enableHighAccuracy: true, timeout: 20_000, maximumAge: 0 },
      );
    };

    const LocateControl = L.Control.extend({
      onAdd() {
        const button = L.DomUtil.create("button", "venue-map-locate");
        button.type = "button";
        button.title = "Show my live location";
        button.setAttribute("aria-label", "Show my live location");
        button.setAttribute("aria-pressed", "false");
        button.innerHTML =
          '<svg viewBox="0 0 24 24" width="18" height="18" aria-hidden="true" fill="none" stroke="currentColor" ' +
          'stroke-width="2" stroke-linecap="round"><circle cx="12" cy="12" r="4"/><path d="M12 2v3M12 19v3M2 12h3M19 12h3"/></svg>';
        L.DomEvent.disableClickPropagation(button);
        L.DomEvent.on(button, "click", () => {
          const on = watchId !== null;
          if (on) {
            stopWatching();
            setLocationNote("");
          } else {
            startWatching();
          }
          button.setAttribute("aria-pressed", on ? "false" : "true");
        });
        return button;
      },
    });
    new LocateControl({ position: "topright" }).addTo(map);

    // the container may still be sizing when the map starts
    const resize = new ResizeObserver(() => map.invalidateSize());
    resize.observe(container.current);
    return () => {
      if (watchId !== null) navigator.geolocation.clearWatch(watchId);
      resize.disconnect();
      map.remove();
    };
    // initial is read once per mount; the parent remounts with a key to load another venue
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  return (
    <>
      {/* The class never changes: Leaflet adds its own classes to this element, and a re-render would drop them. */}
      <div ref={container} className="venue-map" role="region" aria-label={label} />
      <p className={`venue-map-note ${locating === "on" ? "is-on" : ""}`} role="status">
        {locationNote ||
          "Tip: stand at the building and press the target button to see your live location. Zoom in close to place the corners."}
      </p>
    </>
  );
}
