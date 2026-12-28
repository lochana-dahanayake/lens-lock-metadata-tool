import { useState } from 'react';
import { Circle, CircleMarker, MapContainer, Polyline, TileLayer, Tooltip } from 'react-leaflet';

const LAYERS = {
    satellite: {
        url: 'https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/{z}/{y}/{x}',
        attribution: 'Tiles &copy; Esri',
        // Closer imagery is missing outside cities; stretch the last level instead of showing blank tiles.
        maxNativeZoom: 17,
        maxZoom: 19,
    },
    street: {
        url: 'https://{s}.tile.openstreetmap.org/{z}/{x}/{y}.png',
        attribution: '&copy; OpenStreetMap contributors',
        maxZoom: 19,
    },
};

/** Place names and borders, drawn over the satellite picture. */
const LABELS = 'https://server.arcgisonline.com/ArcGIS/rest/services/Reference/World_Boundaries_and_Places/MapServer/tile/{z}/{y}/{x}';

/** Point ~80 m away along a compass bearing, to draw which way the camera faced. */
function project(lat, lng, bearing, metres = 80) {
    const rad = (bearing * Math.PI) / 180;
    return [
        lat + (metres * Math.cos(rad)) / 111320,
        lng + (metres * Math.sin(rad)) / (111320 * Math.cos((lat * Math.PI) / 180)),
    ];
}

export default function MapDisplay({ lat, lng, accuracy, direction }) {
    const [layer, setLayer] = useState('satellite');
    const [failed, setFailed] = useState(false);
    return (
        <div className="relative z-0 h-96 overflow-hidden xl:h-[31rem] rounded-lg border border-ink-700">
            <MapContainer center={[lat, lng]} zoom={17} scrollWheelZoom={false} style={{ height: '100%', width: '100%' }}>
                <TileLayer key={layer} {...LAYERS[layer]}
                    eventHandlers={{ tileerror: () => setFailed(true), tileload: () => setFailed(false) }} />
                {layer === 'satellite' && <TileLayer url={LABELS} maxNativeZoom={17} maxZoom={19} />}
                {accuracy > 0 && (
                    <Circle center={[lat, lng]} radius={accuracy} pathOptions={{ color: '#fb7185', weight: 1, fillOpacity: 0.12 }} />
                )}
                {direction != null && (
                    <Polyline positions={[[lat, lng], project(lat, lng, direction)]} pathOptions={{ color: '#fbbf24', weight: 3 }} />
                )}
                <CircleMarker center={[lat, lng]} radius={9} pathOptions={{ color: '#fff', weight: 2, fillColor: '#f43f5e', fillOpacity: 1 }}>
                    <Tooltip direction="top" offset={[0, -8]}>
                        {lat.toFixed(6)}, {lng.toFixed(6)}
                    </Tooltip>
                </CircleMarker>
            </MapContainer>
            {failed && (
                <p className="absolute inset-x-3 bottom-8 z-[1000] rounded-md bg-ink-950/90 px-3 py-2 text-center text-xs text-amber-200">
                    Map tiles could not be loaded. Check your internet connection, or open the position in Google Maps below.
                </p>
            )}
            <div className="absolute right-3 top-3 z-[1000] flex overflow-hidden rounded-md border border-ink-600 bg-ink-950/90 text-xs">
                {Object.keys(LAYERS).map((name) => (
                    <button
                        key={name}
                        aria-pressed={layer === name}
                        onClick={() => { setLayer(name); setFailed(false); }}
                        className={`px-2.5 py-1.5 capitalize ${layer === name ? 'bg-emerald-400 text-ink-950' : 'text-zinc-300 hover:bg-ink-800'}`}
                    >
                        {name}
                    </button>
                ))}
            </div>
        </div>
    );
}
