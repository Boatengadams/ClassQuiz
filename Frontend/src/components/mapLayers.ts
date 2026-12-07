import L from "leaflet";

/** Where a map opens when it has nothing to show yet: KNUST, Kumasi. */
export const DEFAULT_CENTER: L.LatLngTuple = [6.6745, -1.5716];

/** Both tile sets have photos/tiles up to 19; past that Leaflet enlarges them, so corners can be placed closer. */
export const NATIVE_ZOOM = 19;
export const MAX_ZOOM = 22;

const ESRI = "https://server.arcgisonline.com/ArcGIS/rest/services";
const ESRI_CREDIT =
  'Imagery &copy; <a href="https://www.esri.com/">Esri</a>, Maxar, Earthstar Geographics and the GIS User Community';

function esri(service: string): L.TileLayer {
  return L.tileLayer(`${ESRI}/${service}/MapServer/tile/{z}/{y}/{x}`, {
    maxZoom: MAX_ZOOM,
    maxNativeZoom: NATIVE_ZOOM,
    attribution: ESRI_CREDIT,
  });
}

/**
 * Satellite photos with road and place names on top (like a satellite map view), and a switch to the plain street
 * map. No key or account is needed. Satellite is shown first.
 */
export function addBaseLayers(map: L.Map): void {
  const satellite = L.layerGroup([
    esri("World_Imagery"),
    esri("Reference/World_Transportation"),
    esri("Reference/World_Boundaries_and_Places"),
  ]);
  const street = L.tileLayer("https://tile.openstreetmap.org/{z}/{x}/{y}.png", {
    maxZoom: MAX_ZOOM,
    maxNativeZoom: NATIVE_ZOOM,
    attribution:
      '&copy; <a href="https://www.openstreetmap.org/copyright">OpenStreetMap</a> contributors',
  });
  satellite.addTo(map);
  L.control
    .layers({ Satellite: satellite, Map: street }, undefined, { position: "bottomright" })
    .addTo(map);
}
