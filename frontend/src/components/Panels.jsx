import { useEffect, useMemo, useState } from 'react';
import { ChevronRight } from 'lucide-react';
import { analyze, describeError, download, errorLevels, reverseGeocode, sanitize, weatherAt } from '../api';
import { cleanSource, needsConversion, phone } from '../viewable';
import MapDisplay from './MapDisplay';
import { Badge, Empty, ErrorNote, Field, Panel, RiskScale, Spinner } from './ui';
import { formatSize } from './theme';

// ---- Location ---------------------------------------------------------------------------------

export function LocationPanel({ report, item, patch }) {
    const loc = report.location;
    const geo = item.geo;

    useEffect(() => {
        // Not cancelled on unmount: the answer is stored on the item, so it must arrive even after switching tabs.
        if (!loc || geo) return;
        patch(item.id, { geo: { status: 'loading' } });
        Promise.allSettled([
            reverseGeocode(loc.latitude, loc.longitude),
            weatherAt(loc.latitude, loc.longitude, report.capture.takenAt),
        ]).then(([place, weather]) => {
            patch(item.id, { geo: { status: 'done', place: place.value, failed: place.status === 'rejected', weather: weather.value } });
        });
        // eslint-disable-next-line react-hooks/exhaustive-deps
    }, [item.id]);

    if (!loc) {
        return (
            <Panel>
                <Empty title={report.locationRemoved ? 'The location was removed from this photo' : 'No coordinates are stored in this file'}>
                    {report.locationRemoved
                        ? `The photo had a GPS position, but it was blanked before it got here. Android does this when a photo is picked from Photos or Gallery. ${phone === 'android' ? 'Add it again and choose it with Files instead: Internal storage › DCIM › Camera.' : 'Copy the photo from the phone by cable, or choose it with the Files app.'}`
                        : 'Either location tagging was off, or a platform removed it. That cannot be recovered from the file.'}
                    {report.origin.filenameDate && ` The filename still leaks a date: ${report.origin.filenameDate}.`}
                </Empty>
            </Panel>
        );
    }

    const maps = `https://www.google.com/maps/search/?api=1&query=${loc.latitude},${loc.longitude}`;
    const street = `https://www.google.com/maps/@?api=1&map_action=pano&viewpoint=${loc.latitude},${loc.longitude}`;
    return (
        <div className="grid gap-x-12 gap-y-10 lg:grid-cols-[minmax(0,1.5fr)_minmax(0,1fr)]">
            <Panel title="Where this photo was taken"
                >
                <MapDisplay lat={loc.latitude} lng={loc.longitude} accuracy={loc.accuracyMeters} direction={loc.direction} />
                <div className="mt-3 flex flex-wrap items-center justify-between gap-3 text-sm text-mute">
                    <span>
                        Red dot: recorded position{loc.accuracyMeters ? `, circle: ±${Math.round(loc.accuracyMeters)} m` : ''}
                        {loc.direction != null ? ', yellow line: camera direction' : ''}.
                    </span>
                    <span className="flex gap-3">
                        <a href={maps} target="_blank" rel="noopener noreferrer" className="link">
                            Google Maps </a>
                        <a href={street} target="_blank" rel="noopener noreferrer" className="link">
                            Street View
                        </a>
                    </span>
                </div>
            </Panel>

            <div className="space-y-10">
                <Panel title="Address">
                    {!geo || geo.status === 'loading' ? <Spinner label="Looking up address…" /> : (
                        <p className="text-sm leading-relaxed text-alarm">{geo.place?.address || (geo.failed ? 'The address lookup could not be reached. The coordinates below are still exact.' : 'No address found for these coordinates.')}</p>
                    )}
                    <div className="mt-4 grid grid-cols-2 gap-4">
                        <Field label="Latitude" value={loc.latitude.toFixed(6)} danger />
                        <Field label="Longitude" value={loc.longitude.toFixed(6)} danger />
                    </div>
                </Panel>

                <Panel title="Also recorded">
                    <div className="grid grid-cols-2 gap-4">
                        <Field label="Altitude" value={loc.altitude != null ? `${loc.altitude.toFixed(1)} m` : null} />
                        <Field label="Camera facing" value={loc.direction != null ? `${loc.direction.toFixed(0)}° ${compass(loc.direction)}` : null} />
                        <Field label="Speed" value={loc.speed} />
                        <Field label="GPS accuracy" value={loc.accuracyMeters != null ? `±${loc.accuracyMeters.toFixed(1)} m` : null} />
                        <Field label="Satellite time (UTC)" value={loc.gpsTimestampUtc} />
                        <Field label="Source" value={loc.source} />
                    </div>
                </Panel>

                {geo?.weather && (
                    <Panel title="Weather at that moment">
                        <p className="text-sm text-ink">
                            <span className="text-2xl text-ink">{geo.weather.temperature}°C</span>
                            <span className="ml-3">{geo.weather.conditions}</span>
                        </p>
                        <p className="mt-2 text-sm leading-relaxed text-mute">
                            Reconstructed from public weather archives using only the coordinates and time in this file.
                        </p>
                    </Panel>
                )}
                <p className="text-sm leading-relaxed text-mute">
                    Map tiles, address and weather come from Esri, OpenStreetMap and Open-Meteo, which receive these coordinates.
                </p>
            </div>
        </div>
    );
}

const compass = (deg) => ['N', 'NE', 'E', 'SE', 'S', 'SW', 'W', 'NW'][Math.round(deg / 45) % 8];

// ---- Metadata explorer --------------------------------------------------------------------------

const SOURCES = [
    { id: 'embedded', label: 'Embedded' },
    { id: 'exiftool', label: 'ExifTool' },
    { id: 'color', label: 'Colour profile' },
    { id: 'structure', label: 'File structure' },
];

export function MetadataPanel({ report }) {
    const [query, setQuery] = useState('');
    const [source, setSource] = useState('all');
    const q = query.trim().toLowerCase();

    const groups = useMemo(() => report.metadataGroups
        .filter((g) => source === 'all' || g.source === source)
        .map((g) => ({
            ...g,
            tags: q ? g.tags.filter((t) => t.name.toLowerCase().includes(q) || t.value.toLowerCase().includes(q) || g.name.toLowerCase().includes(q)) : g.tags,
        }))
        .filter((g) => g.tags.length > 0), [report, source, q]);

    const total = groups.reduce((n, g) => n + g.tags.length, 0);
    const available = SOURCES.filter((s) => report.metadataGroups.some((g) => g.source === s.id));

    return (
        <Panel>
            <div className="mb-4 flex flex-wrap items-center gap-3">
                <label className="relative min-w-[220px] flex-1">
                                        <input
                        value={query} onChange={(e) => setQuery(e.target.value)}
                        placeholder="Search, for example gps, serial or date"
                        className="w-full rounded-[3px] border border-line bg-tray px-3 py-2.5 text-base text-ink placeholder:text-mute"
                    />
                </label>
                <div className="flex flex-wrap gap-1.5 text-sm">
                    {[{ id: 'all', label: 'All' }, ...available].map((s) => (
                        <button key={s.id} onClick={() => setSource(s.id)}
                            className={`px-2 py-1 ${source === s.id ? 'font-bold text-ink underline decoration-accent decoration-[3px] underline-offset-8' : 'text-soft hover:text-ink'}`}>
                            {s.label}
                        </button>
                    ))}
                </div>
                <span className="text-sm text-mute">{total} tags</span>
            </div>

            {groups.length === 0 ? (
                <Empty title={q ? 'No tags match that search' : 'This file contains no metadata'}>
                    {!q && 'It was stripped before it reached you. The Overview tab shows what can still be inferred.'}
                </Empty>
            ) : (
                <div className="space-y-2">
                    {groups.map((g) => (
                        <details key={g.name} open={!!q || g.source === 'embedded' || groups.length <= 3} className="group border-b border-line">
                            <summary className="flex cursor-pointer select-none items-center gap-2 py-3 font-semibold text-ink">
                                <ChevronRight size={16} className="text-mute transition-transform group-open:rotate-90" />
                                {g.name}
                                <span className="font-normal text-mute">{g.tags.length}</span>
                            </summary>
                            <dl className="divide-y divide-line/60 pb-3 pl-6">
                                {g.tags.map((t, i) => (
                                    <div key={i} className="grid gap-x-4 gap-y-0.5 py-1.5 text-[15px] sm:grid-cols-[minmax(0,240px)_minmax(0,1fr)]">
                                        <dt className="break-words text-mute">{t.name}</dt>
                                        <dd className="break-words text-ink">{t.value}</dd>
                                    </div>
                                ))}
                            </dl>
                        </details>
                    ))}
                </div>
            )}
        </Panel>
    );
}

// ---- Hidden data --------------------------------------------------------------------------------

export function HiddenPanel({ report, imageUrl }) {
    const { thumbnail, hidden } = report;
    if (!thumbnail && hidden.length === 0) {
        return (
            <Panel>
                <Empty title="Nothing is hiding in this file">
                    No embedded previews, secondary images, appended data, text chunks or generation prompts were found.
                </Empty>
            </Panel>
        );
    }
    return (
        <div className="space-y-10">
            {thumbnail && (
                <Panel title="Embedded preview"
                    action={thumbnail.differsFromImage ? <Badge level="HIGH">Does not match the photo</Badge> : <Badge level="INFO">Matches the photo</Badge>}>
                    <div className="grid gap-5 sm:grid-cols-2">
                        <figure>
                            <div className="flex h-48 items-center justify-center overflow-hidden rounded-[3px] bg-tray">
                                <img src={imageUrl} alt="" className="max-h-48 object-contain" />
                            </div>
                            <figcaption className="label mt-2">What viewers show</figcaption>
                        </figure>
                        <figure>
                            <div className={`flex h-48 items-center justify-center overflow-hidden rounded-[3px] bg-tray ${thumbnail.differsFromImage ? 'ring-2 ring-alarm' : ''}`}>
                                <img src={thumbnail.dataUrl} alt="" className="max-h-48 object-contain" style={{ imageRendering: 'pixelated' }} />
                            </div>
                            <figcaption className="label mt-2">
                                Stored in the metadata, {thumbnail.width} × {thumbnail.height}, {formatSize(thumbnail.sizeBytes)}
                            </figcaption>
                        </figure>
                    </div>
                    <p className="mt-4 text-sm leading-relaxed text-soft">
                        {thumbnail.differsFromImage
                            ? 'The hidden preview differs from the visible picture. Software that crops or blurs an image without regenerating this preview leaves the original in the file for anyone to extract.'
                            : 'Cameras store a small copy of each photo in the EXIF block. If an editor crops or redacts the image without regenerating it, this copy keeps showing the original.'}
                    </p>
                </Panel>
            )}

            {hidden.map((h, i) => {
                return (
                    <Panel key={i} title={h.title}
                        action={h.sizeBytes > 0 && <span className="text-sm text-mute">{formatSize(h.sizeBytes)}</span>}>
                        <div className={h.previewDataUrl ? 'grid gap-5 sm:grid-cols-[220px_minmax(0,1fr)]' : ''}>
                            {h.previewDataUrl && <img src={h.previewDataUrl} alt="" className="max-h-56 rounded-[3px] bg-tray object-contain" />}
                            <div className="min-w-0">
                                <p className="text-sm leading-relaxed text-soft">{h.detail}</p>
                                {h.text && (
                                    <pre className="mt-3 max-h-64 overflow-auto whitespace-pre-wrap break-words rounded-[3px] border border-line bg-tray p-3 text-sm text-ink">{h.text}</pre>
                                )}
                            </div>
                        </div>
                    </Panel>
                );
            })}
        </div>
    );
}

// ---- Forensics ----------------------------------------------------------------------------------

export function ForensicsPanel({ report, item, patch }) {
    const ela = item.ela;
    const [opacity, setOpacity] = useState(100);

    const run = async () => {
        patch(item.id, { ela: { status: 'loading' } });
        try {
            patch(item.id, { ela: { status: 'done', url: await errorLevels(item.file) } });
        } catch (err) {
            patch(item.id, { ela: { status: 'error', error: await describeError(err) } });
        }
    };

    return (
        <div className="grid gap-x-12 gap-y-10 lg:grid-cols-[minmax(0,1.5fr)_minmax(0,1fr)]">
            <Panel title="Check for edits"
                action={ela?.status === 'done' && (
                    <label className="flex items-center gap-2 text-sm text-soft">
                        Overlay
                        <input type="range" min="0" max="100" value={opacity} onChange={(e) => setOpacity(Number(e.target.value))} className="accent-accent" />
                    </label>
                )}>
                {ela?.status === 'done' ? (
                    <div className="relative overflow-hidden rounded-[3px] bg-tray">
                        <img src={item.url} alt="" className="w-full" />
                        <img src={ela.url} alt="Error level map" className="absolute inset-0 h-full w-full" style={{ opacity: opacity / 100 }} />
                    </div>
                ) : (
                    <div className="space-y-4">
                        <p className="max-w-[65ch] leading-relaxed text-soft">
                            Re-saves the image at a known quality and amplifies the difference. An untouched photo looks evenly
                            noisy. Regions that were pasted in, retouched or added after the last save stand out brighter.
                        </p>
                        {needsConversion(report.file.format) ? (
                            <p className="text-sm text-caution">Not available for {report.file.format} files. It only works on the format a photo was last saved in as JPEG, PNG or WebP.</p>
                        ) : ela?.status === 'loading' ? <Spinner label="Computing error levels…" /> : (
                            <button onClick={run} className="btn-primary">Check this photo</button>
                        )}
                        <ErrorNote>{ela?.error}</ErrorNote>
                    </div>
                )}
                {ela?.status === 'done' && (
                    <p className="mt-3 text-sm leading-relaxed text-mute">
                        Read it as a hint, not proof: sharp edges and text are always brighter. Look for a region whose brightness
                        does not fit its surroundings. Works best on JPEGs that have not been re-saved many times.
                    </p>
                )}
            </Panel>

            <Panel title="File details">
                <div className="space-y-4">
                    <Field label="SHA-256" value={report.file.sha256} />
                    <div className="grid grid-cols-2 gap-4">
                        <Field label="Container" value={`${report.file.format}, ${report.file.mimeType}`} />
                        <Field label="Megapixels" value={report.file.width ? ((report.file.width * report.file.height) / 1e6).toFixed(1) : null} />
                        <Field label="JPEG quality (est.)" value={report.origin.jpegQuality} />
                        <Field label="Encoding" value={report.origin.progressive == null ? null : report.origin.progressive ? 'Progressive' : 'Baseline'} />
                        <Field label="EXIF orientation" value={report.capture.orientation} />
                        <Field label="Source verdict" value={report.origin.platform} />
                    </div>
                </div>
            </Panel>
        </div>
    );
}

// ---- Clean --------------------------------------------------------------------------------------

export function CleanPanel({ report, item, patch }) {
    const [keepOrientation, setKeepOrientation] = useState(true);
    const [keepColorProfile, setKeepColorProfile] = useState(true);
    const state = item.clean;
    const converted = cleanSource(item) !== item.file;

    const run = async () => {
        patch(item.id, { clean: { status: 'loading' } });
        try {
            const result = await sanitize(cleanSource(item), { keepOrientation, keepColorProfile });
            // Prove it: run the cleaned bytes back through the full analysis.
            const after = await analyze(new File([result.blob], result.name, { type: result.blob.type }));
            patch(item.id, { clean: { status: 'done', result, after } });
        } catch (err) {
            patch(item.id, { clean: { status: 'error', error: await describeError(err) } });
        }
    };

    return (
        <div className="grid gap-x-12 gap-y-10 lg:grid-cols-[minmax(0,1fr)_minmax(0,1.3fr)]">
            <Panel title="Make a clean copy">
                <p className="text-sm leading-relaxed text-soft">
                    Metadata blocks, embedded previews, comments and anything appended after the image are cut out of the file.
                    For JPEG, PNG and WebP the compressed pixels are copied byte-for-byte, so there is no quality loss.
                </p>
                <div className="mt-4 space-y-2.5">
                    <Toggle checked={keepOrientation} onChange={setKeepOrientation} title="Keep orientation"
                        hint="Keeps the single rotation flag so portrait photos do not turn sideways." />
                    <Toggle checked={keepColorProfile} onChange={setKeepColorProfile} title="Keep colour profile"
                        hint="Keeps the ICC profile so colours stay accurate. It holds no personal data." />
                </div>
                {converted && (
                    <p className="mt-4 text-sm leading-relaxed text-caution">
                        {report.file.format} files cannot be edited in place, so the clean copy is saved as a high-quality JPEG.
                    </p>
                )}
                <button onClick={run} disabled={state?.status === 'loading' || item.view?.status === 'loading'} className="btn-primary mt-5 w-full">
                    {state?.status === 'loading' ? <Spinner label="Cleaning and verifying…" /> : 'Make a clean copy'}
                </button>
                <div className="mt-3"><ErrorNote>{state?.error}</ErrorNote></div>
            </Panel>

            <Panel title="Result">
                {state?.status !== 'done' ? (
                    <Empty title="Nothing cleaned yet">
                        The cleaned file is scanned again with the same engine, so you can see exactly what is left.
                    </Empty>
                ) : (
                    <div className="space-y-5">
                        <div className="grid gap-6 sm:grid-cols-2">
                            <div>
                                <p className="mb-1 font-semibold">Before</p>
                                <RiskScale score={report.riskScore} level={report.riskLevel} />
                                <p className="label mt-2">{report.tagCount} tags</p>
                            </div>
                            <div>
                                <p className="mb-1 font-semibold">After</p>
                                <RiskScale score={state.after.riskScore} level={state.after.riskLevel} />
                                <p className="label mt-2">{state.after.tagCount} tags</p>
                            </div>
                        </div>

                        <div className="border-l-4 border-clean bg-clean/10 px-4 py-3 text-clean">
                            <p className="flex items-center gap-2 font-medium">
                                {state.after.riskScore === 0 ? 'Scanned again and nothing personal is left' : 'Cleaned. Check what is left below.'}
                            </p>
                            <p className="mt-1 text-clean">
                                {converted ? 'Converted to JPEG. ' : state.result.lossless ? 'Pixels untouched (lossless). ' : 'Pixels re-encoded as PNG. '}
                                {formatSize(item.file.size)} before, {formatSize(state.result.blob.size)} after
                                {state.after.tagCount > 0 && `. ${state.after.tagCount} tag kept, for orientation`}
                            </p>
                        </div>

                        {state.result.removed.length > 0 ? (
                            <div>
                                <p className="label mb-2">Removed</p>
                                <ul className="space-y-1 text-sm text-ink">
                                    {state.result.removed.map((r, i) => <li key={i} className="flex gap-2">{r}</li>)}
                                </ul>
                            </div>
                        ) : (
                            <p className="text-sm text-mute">
                                {converted ? 'The new JPEG was made from the pixels alone, so none of the original metadata was carried over.'
                                    : 'There was nothing to remove. This file was already clean.'}
                            </p>
                        )}

                        {state.after.findings.filter((f) => f.points > 0).length > 0 && (
                            <div>
                                <p className="label mb-2">Still detectable</p>
                                <ul className="space-y-1 text-sm text-soft">
                                    {state.after.findings.filter((f) => f.points > 0).map((f, i) => <li key={i}>{f.title}: {f.detail}</li>)}
                                </ul>
                            </div>
                        )}

                        <button onClick={() => download(state.result.blob, state.result.name)} className="btn-primary w-full">
                            <span className="truncate">Download {state.result.name}</span>
                        </button>
                    </div>
                )}
            </Panel>
        </div>
    );
}

function Toggle({ checked, onChange, title, hint }) {
    return (
        <label className="flex cursor-pointer items-start gap-3">
            <input type="checkbox" checked={checked} onChange={(e) => onChange(e.target.checked)} className="mt-0.5 h-4 w-4 accent-accent" />
            <span>
                <span className="block text-sm font-medium text-ink">{title}</span>
                <span className="block text-sm text-mute">{hint}</span>
            </span>
        </label>
    );
}
