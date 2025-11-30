import React from 'react';
import { MapContainer, TileLayer, Marker, Popup } from 'react-leaflet';

const MapDisplay = ({ lat, lng }) => {
    // Create a link to open in the real Google Maps
    const googleMapsUrl = `https://www.google.com/maps/search/?api=1&query=${lat},${lng}`;

    return (
        <div className="mt-4">
            <div className="h-64 w-full rounded-lg overflow-hidden border border-red-900 relative z-0">
                <MapContainer center={[lat, lng]} zoom={18} style={{ height: '100%', width: '100%' }}>

                    {/* SATELLITE VIEW (Esri World Imagery) */}
                    <TileLayer
                        url="https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/{z}/{y}/{x}"
                        attribution='Tiles &copy; Esri'
                    />

                    <Marker position={[lat, lng]}>
                        <Popup>
                            DETECTED LOCATION <br /> ({lat.toFixed(5)}, {lng.toFixed(5)})
                        </Popup>
                    </Marker>
                </MapContainer>
            </div>

            <div className="mt-2 flex justify-between items-start">
                <p className="text-[10px] text-gray-500 max-w-[70%]">
                    * Note: Smartphone GPS is often inaccurate indoors (5-50m margin of error).
                    This is raw data from the device sensor.
                </p>
                <a
                    href={googleMapsUrl}
                    target="_blank"
                    rel="noopener noreferrer"
                    className="text-xs text-red-400 hover:text-red-300 underline font-mono whitespace-nowrap"
                >
                    OPEN IN GOOGLE MAPS ↗
                </a>
            </div>
        </div>
    );
};

export default MapDisplay;