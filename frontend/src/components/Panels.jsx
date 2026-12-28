import { useEffect, useMemo, useState } from 'react';
import {
    Archive, ArrowRight, Binary, CheckCircle2, CloudSun, Compass, Download, ExternalLink, EyeOff, FileText, Film,
    Fingerprint, Image as ImageIcon, MapPin, MapPinOff, Microscope, Mountain, ScanEye, Search, ShieldCheck, Sparkles,
    Stamp, Type,
} from 'lucide-react';
import { analyze, describeError, download, errorLevels, insight, reverseGeocode, sanitize, weatherAt } from '../api';
import { cleanSource, needsConversion, workingFile } from '../viewable';
import MapDisplay from './MapDisplay';
import { Badge, Empty, ErrorNote, Field, Panel, RiskGauge, Spinner } from './ui';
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
                <Empty icon={MapPinOff} title="No coordinates are stored in this file">
                    Either location tagging was off, or a platform removed it. That cannot be recovered from the file.
                    {report.origin.filenameDate && ` The filename still leaks a date: ${report.origin.filenameDate}.`}
                    {' '}The picture itself may still show where it was taken — run AI vision to check.
                </Empty>
            </Panel>
        );
    }

    const maps = `https://www.google.com/maps/search/?api=1&query=${loc.latitude},${loc.longitude}`;
    const street = `https://www.google.com/maps/@?api=1&map_action=pano&viewpoint=${loc.latitude},${loc.longitude}`;
    return (
        <div className="grid gap-5 xl:grid-cols-[minmax(0,1.5fr)_minmax(0,1fr)]">
            <Panel title="Where this photo was taken" icon={MapPin}
                action={<Badge level="CRITICAL">EXPOSED</Badge>}>
                <MapDisplay lat={loc.latitude} lng={loc.longitude} accuracy={loc.accuracyMeters} direction={loc.direction} />
                <div className="mt-3 flex flex-wrap items-center justify-between gap-3 text-xs text-zinc-500">
                    <span>
                        Red dot: recorded position{loc.accuracyMeters ? `, circle: ±${Math.round(loc.accuracyMeters)} m` : ''}
                        {loc.direction != null ? ', yellow line: camera direction' : ''}.
                    </span>
                    <span className="flex gap-3">
                        <a href={maps} target="_blank" rel="noopener noreferrer" className="inline-flex items-center gap-1 text-emerald-400 hover:text-emerald-300">
                            Google Maps <ExternalLink size={12} />
                        </a>
                        <a href={street} target="_blank" rel="noopener noreferrer" className="inline-flex items-center gap-1 text-emerald-400 hover:text-emerald-300">
                            Street View <ExternalLink size={12} />
                        </a>
                    </span>
                </div>
            </Panel>

            <div className="space-y-5">
                <Panel title="Resolved address" icon={MapPin}>
                    {!geo || geo.status === 'loading' ? <Spinner label="Looking up address…" /> : (
                        <p className="text-sm leading-relaxed text-rose-200">{geo.place?.address || (geo.failed ? 'The address lookup could not be reached. The coordinates below are still exact.' : 'No address found for these coordinates.')}</p>
                    )}
                    <div className="mt-4 grid grid-cols-2 gap-4">
                        <Field label="Latitude" value={loc.latitude.toFixed(6)} danger />
                        <Field label="Longitude" value={loc.longitude.toFixed(6)} danger />
                    </div>
                </Panel>

                <Panel title="Also recorded" icon={Compass}>
                    <div className="grid grid-cols-2 gap-4">
                        <Field label="Altitude" value={loc.altitude != null ? `${loc.altitude.toFixed(1)} m` : null} />
                        <Field label="Camera facing" value={loc.direction != null ? `${loc.direction.toFixed(0)}° ${compass(loc.direction)}` : null} />
                        <Field label="Speed" value={loc.speed} />
                        <Field label="GPS accuracy" value={loc.accuracyMeters != null ? `±${loc.accuracyMeters.toFixed(1)} m` : null} />
                        <Field label="Satellite time (UTC)" value={loc.gpsTimestampUtc} />
                        <Field label="Source" value={loc.source} mono={false} />
                    </div>
                </Panel>

                {geo?.weather && (
                    <Panel title="Weather at that moment" icon={CloudSun}>
                        <p className="text-sm text-zinc-200">
                            <span className="font-mono text-2xl text-white">{geo.weather.temperature}°C</span>
                            <span className="ml-3">{geo.weather.conditions}</span>
                        </p>
                        <p className="mt-2 text-xs leading-relaxed text-zinc-500">
                            Reconstructed from public weather archives using only the coordinates and timestamp in this file —
                            the kind of cross-referencing location data makes possible.
                        </p>
                    </Panel>
                )}
                <p className="flex items-start gap-2 px-1 text-xs leading-relaxed text-zinc-600">
                    <Mountain size={13} className="mt-0.5 shrink-0" />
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
                    <Search size={15} className="absolute left-3 top-1/2 -translate-y-1/2 text-zinc-500" />
                    <input
                        value={query} onChange={(e) => setQuery(e.target.value)}
                        placeholder="Search every tag — try gps, serial, date, software…"
                        className="w-full rounded-lg border border-ink-700 bg-ink-950 py-2 pl-9 pr-3 text-sm text-zinc-100 placeholder:text-zinc-600"
                    />
                </label>
                <div className="flex flex-wrap gap-1.5 text-xs">
                    {[{ id: 'all', label: 'All' }, ...available].map((s) => (
                        <button key={s.id} onClick={() => setSource(s.id)}
                            className={`rounded-full border px-2.5 py-1 ${source === s.id ? 'border-emerald-400/50 bg-emerald-400/10 text-emerald-300' : 'border-ink-700 text-zinc-400 hover:text-zinc-200'}`}>
                            {s.label}
                        </button>
                    ))}
                </div>
                <span className="font-mono text-xs text-zinc-500">{total} tags</span>
            </div>

            {groups.length === 0 ? (
                <Empty icon={Search} title={q ? 'No tags match that search' : 'This file contains no metadata'}>
                    {!q && 'It was stripped before it reached you. The Overview tab shows what can still be inferred.'}
                </Empty>
            ) : (
                <div className="space-y-2">
                    {groups.map((g) => (
                        <details key={g.name} open={!!q || g.source === 'embedded' || groups.length <= 3} className="group rounded-lg border border-ink-700 bg-ink-850">
                            <summary className="flex cursor-pointer select-none items-center gap-2 px-3.5 py-2.5 text-sm font-medium text-zinc-100">
                                <ArrowRight size={14} className="text-zinc-500 transition-transform group-open:rotate-90" />
                                {g.name}
                                <span className="rounded-full bg-ink-700 px-1.5 text-[11px] font-normal text-zinc-400">{g.tags.length}</span>
                            </summary>
                            <dl className="divide-y divide-ink-700/60 border-t border-ink-700">
                                {g.tags.map((t, i) => (
                                    <div key={i} className="grid gap-x-4 gap-y-0.5 px-3.5 py-1.5 text-[13px] sm:grid-cols-[minmax(0,240px)_minmax(0,1fr)]">
                                        <dt className="break-words text-zinc-500">{t.name}</dt>
                                        <dd className="break-words font-mono text-zinc-200">{t.value}</dd>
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

const HIDDEN_ICONS = { image: ImageIcon, video: Film, archive: Archive, text: Type, 'ai-prompt': Sparkles, tracking: Fingerprint, credentials: Stamp, binary: Binary };

export function HiddenPanel({ report, imageUrl }) {
    const { thumbnail, hidden } = report;
    if (!thumbnail && hidden.length === 0) {
        return (
            <Panel>
                <Empty icon={EyeOff} title="Nothing is hiding in this file">
                    No embedded previews, secondary images, appended data, text chunks or generation prompts were found.
                </Empty>
            </Panel>
        );
    }
    return (
        <div className="space-y-5">
            {thumbnail && (
                <Panel title="Embedded preview" icon={ImageIcon}
                    action={thumbnail.differsFromImage ? <Badge level="HIGH">DOES NOT MATCH</Badge> : <Badge level="INFO">MATCHES IMAGE</Badge>}>
                    <div className="grid gap-5 sm:grid-cols-2">
                        <figure>
                            <div className="flex h-48 items-center justify-center overflow-hidden rounded-lg bg-ink-950">
                                <img src={imageUrl} alt="" className="max-h-48 object-contain" />
                            </div>
                            <figcaption className="label mt-2">What viewers show</figcaption>
                        </figure>
                        <figure>
                            <div className={`flex h-48 items-center justify-center overflow-hidden rounded-lg bg-ink-950 ${thumbnail.differsFromImage ? 'ring-2 ring-orange-400/60' : ''}`}>
                                <img src={thumbnail.dataUrl} alt="" className="max-h-48 object-contain" style={{ imageRendering: 'pixelated' }} />
                            </div>
                            <figcaption className="label mt-2">
                                Stored inside the metadata · {thumbnail.width} × {thumbnail.height} · {formatSize(thumbnail.sizeBytes)}
                            </figcaption>
                        </figure>
                    </div>
                    <p className="mt-4 text-sm leading-relaxed text-zinc-400">
                        {thumbnail.differsFromImage
                            ? 'The hidden preview differs from the visible picture. Software that crops or blurs an image without regenerating this preview leaves the original in the file for anyone to extract.'
                            : 'Cameras store a small copy of each photo in the EXIF block. If an editor crops or redacts the image without regenerating it, this copy keeps showing the original.'}
                    </p>
                </Panel>
            )}

            {hidden.map((h, i) => {
                const Icon = HIDDEN_ICONS[h.type] || FileText;
                return (
                    <Panel key={i} title={h.title} icon={Icon}
                        action={h.sizeBytes > 0 && <span className="font-mono text-xs text-zinc-500">{formatSize(h.sizeBytes)}</span>}>
                        <div className={h.previewDataUrl ? 'grid gap-5 sm:grid-cols-[220px_minmax(0,1fr)]' : ''}>
                            {h.previewDataUrl && <img src={h.previewDataUrl} alt="" className="max-h-56 rounded-lg bg-ink-950 object-contain" />}
                            <div className="min-w-0">
                                <p className="text-sm leading-relaxed text-zinc-400">{h.detail}</p>
                                {h.text && (
                                    <pre className="mt-3 max-h-64 overflow-auto whitespace-pre-wrap break-words rounded-lg border border-ink-700 bg-ink-950 p-3 font-mono text-xs text-zinc-200">{h.text}</pre>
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
        <div className="grid gap-5 xl:grid-cols-[minmax(0,1.5fr)_minmax(0,1fr)]">
            <Panel title="Error level analysis" icon={Microscope}
                action={ela?.status === 'done' && (
                    <label className="flex items-center gap-2 text-xs text-zinc-400">
                        Overlay
                        <input type="range" min="0" max="100" value={opacity} onChange={(e) => setOpacity(Number(e.target.value))} className="accent-emerald-400" />
                    </label>
                )}>
                {ela?.status === 'done' ? (
                    <div className="relative overflow-hidden rounded-lg bg-ink-950">
                        <img src={item.url} alt="" className="w-full" />
                        <img src={ela.url} alt="Error level map" className="absolute inset-0 h-full w-full" style={{ opacity: opacity / 100 }} />
                    </div>
                ) : (
                    <div className="flex flex-col items-center gap-4 rounded-lg border border-dashed border-ink-600 px-6 py-10 text-center">
                        <p className="max-w-md text-sm leading-relaxed text-zinc-400">
                            Re-saves the image at a known quality and amplifies the difference. An untouched photo looks evenly
                            noisy. Regions that were pasted in, retouched or added after the last save stand out brighter.
                        </p>
                        {needsConversion(report.file.format) ? (
                            <p className="text-sm text-amber-200">Not available for {report.file.format} files. It only works on the format a photo was last saved in as JPEG, PNG or WebP.</p>
                        ) : ela?.status === 'loading' ? <Spinner label="Computing error levels…" /> : (
                            <button onClick={run} className="btn-primary"><Microscope size={16} /> Run analysis</button>
                        )}
                        <ErrorNote>{ela?.error}</ErrorNote>
                    </div>
                )}
                {ela?.status === 'done' && (
                    <p className="mt-3 text-xs leading-relaxed text-zinc-500">
                        Read it as a hint, not proof: sharp edges and text are always brighter. Look for a region whose brightness
                        does not fit its surroundings. Works best on JPEGs that have not been re-saved many times.
                    </p>
                )}
            </Panel>

            <Panel title="File fingerprint" icon={Fingerprint}>
                <div className="space-y-4">
                    <Field label="SHA-256" value={report.file.sha256} />
                    <div className="grid grid-cols-2 gap-4">
                        <Field label="Container" value={`${report.file.format} · ${report.file.mimeType}`} />
                        <Field label="Megapixels" value={report.file.width ? ((report.file.width * report.file.height) / 1e6).toFixed(1) : null} />
                        <Field label="JPEG quality (est.)" value={report.origin.jpegQuality} />
                        <Field label="Encoding" value={report.origin.progressive == null ? null : report.origin.progressive ? 'Progressive' : 'Baseline'} mono={false} />
                        <Field label="EXIF orientation" value={report.capture.orientation} />
                        <Field label="Source verdict" value={report.origin.platform} mono={false} />
                    </div>
                </div>
            </Panel>
        </div>
    );
}

// ---- AI vision ----------------------------------------------------------------------------------

export function InsightPanel({ item, patch, caps }) {
    const state = item.insight;

    const run = async () => {
        patch(item.id, { insight: { status: 'loading' } });
        try {
            patch(item.id, { insight: { status: 'done', data: await insight(workingFile(item)) } });
        } catch (err) {
            patch(item.id, { insight: { status: 'error', error: await describeError(err) } });
        }
    };

    if (state?.status === 'done') return <InsightResult data={state.data} />;

    return (
        <Panel>
            <div className="mx-auto flex max-w-xl flex-col items-center gap-4 py-8 text-center">
                <ScanEye size={30} className="text-emerald-400" />
                <h3 className="text-base font-semibold text-white">What does the picture itself reveal?</h3>
                <p className="text-sm leading-relaxed text-zinc-400">
                    Removing metadata does nothing about a street sign, a landmark or a letter on the table. This pass reads the
                    visible content and reports where the photo was probably taken, any legible text, and anything in frame worth
                    cropping out before you share it.
                </p>
                {caps?.ai ? (
                    <>
                        {item.view?.status === 'loading' ? <Spinner label="Preparing the picture…" /> : state?.status === 'loading' ? <Spinner label="Examining the image… this can take a little while" /> : (
                            <button onClick={run} className="btn-primary"><Sparkles size={16} /> Analyse visible content</button>
                        )}
                        <p className="text-xs text-zinc-600">This sends a downscaled copy of the image to the Claude API. Nothing is sent until you click.</p>
                    </>
                ) : (
                    <div className="w-full rounded-lg border border-ink-600 bg-ink-850 p-4 text-left text-sm text-zinc-400">
                        <p className="font-medium text-zinc-200">Not enabled on this server</p>
                        <p className="mt-1">Set an Anthropic API key before starting the backend, then reload:</p>
                        <pre className="mt-2 overflow-x-auto rounded bg-ink-950 p-2 font-mono text-xs text-emerald-300">$env:ANTHROPIC_API_KEY = "sk-ant-…"{'\n'}./mvnw spring-boot:run</pre>
                    </div>
                )}
                <ErrorNote>{state?.error}</ErrorNote>
            </div>
        </Panel>
    );
}

function InsightResult({ data }) {
    const guess = data.locationEstimate;
    return (
        <div className="grid gap-5 xl:grid-cols-2">
            <Panel title="Scene" icon={ScanEye} action={<Badge level={data.exposureLevel === 'HIGH' ? 'HIGH' : data.exposureLevel === 'MEDIUM' ? 'MEDIUM' : 'LOW'}>{data.exposureLevel} EXPOSURE</Badge>}>
                <p className="text-sm leading-relaxed text-zinc-300">{data.sceneSummary}</p>
                <div className="mt-4 grid grid-cols-2 gap-4">
                    <Field label="Setting" value={data.settingType} mono={false} />
                    <Field label="People visible" value={String(data.peopleCount)} />
                    <div className="col-span-2"><Field label="Time estimate" value={data.timeEstimate} mono={false} /></div>
                </div>
            </Panel>

            <Panel title="Location from visual clues" icon={MapPin} action={guess && <Badge level={guess.confidence === 'HIGH' ? 'CRITICAL' : guess.confidence === 'MEDIUM' ? 'MEDIUM' : 'INFO'}>{guess.confidence} CONFIDENCE</Badge>}>
                <p className="text-lg font-medium text-white">{guess?.bestGuess || 'Unknown'}</p>
                <p className="mt-1 text-sm text-zinc-400">{guess?.reasoning}</p>
                {data.locationClues?.length > 0 && (
                    <ul className="mt-4 space-y-2">
                        {data.locationClues.map((c, i) => (
                            <li key={i} className="rounded-lg bg-ink-850 p-2.5 text-sm">
                                <span className="text-zinc-100">{c.clue}</span>
                                <span className="text-zinc-500"> → {c.inference}</span>
                            </li>
                        ))}
                    </ul>
                )}
            </Panel>

            <Panel title={`Sensitive items in frame (${data.sensitiveItems?.length || 0})`} icon={EyeOff}>
                {data.sensitiveItems?.length ? (
                    <ul className="space-y-2">
                        {data.sensitiveItems.map((s, i) => (
                            <li key={i} className="rounded-lg bg-ink-850 p-3">
                                <div className="flex items-center gap-2">
                                    <Badge level={s.risk === 'HIGH' ? 'HIGH' : s.risk === 'MEDIUM' ? 'MEDIUM' : 'LOW'} />
                                    <span className="text-sm font-medium text-zinc-100">{s.item}</span>
                                </div>
                                <p className="mt-1 text-sm text-zinc-400">{s.why}</p>
                            </li>
                        ))}
                    </ul>
                ) : <p className="text-sm text-zinc-500">Nothing sensitive spotted in the visible content.</p>}
            </Panel>

            <div className="space-y-5">
                <Panel title="Legible text" icon={Type}>
                    {data.visibleText?.length ? (
                        <ul className="flex flex-wrap gap-2">
                            {data.visibleText.map((t, i) => <li key={i} className="rounded border border-ink-600 bg-ink-950 px-2 py-1 font-mono text-xs text-zinc-200">{t}</li>)}
                        </ul>
                    ) : <p className="text-sm text-zinc-500">No readable text.</p>}
                </Panel>
                <Panel title="Before you share" icon={ShieldCheck}>
                    <ul className="space-y-2 text-sm text-zinc-300">
                        {(data.recommendations || []).map((r, i) => (
                            <li key={i} className="flex gap-2"><CheckCircle2 size={15} className="mt-0.5 shrink-0 text-emerald-400" />{r}</li>
                        ))}
                    </ul>
                </Panel>
            </div>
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
        <div className="grid gap-5 xl:grid-cols-[minmax(0,1fr)_minmax(0,1.3fr)]">
            <Panel title="Create a clean copy" icon={ShieldCheck}>
                <p className="text-sm leading-relaxed text-zinc-400">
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
                    <p className="mt-4 text-sm leading-relaxed text-amber-200">
                        {report.file.format} files cannot be edited in place, so the clean copy is saved as a high-quality JPEG.
                    </p>
                )}
                <button onClick={run} disabled={state?.status === 'loading' || item.view?.status === 'loading'} className="btn-primary mt-5 w-full">
                    {state?.status === 'loading' ? <Spinner label="Cleaning and verifying…" /> : <><ShieldCheck size={16} /> Clean this image</>}
                </button>
                <div className="mt-3"><ErrorNote>{state?.error}</ErrorNote></div>
            </Panel>

            <Panel title="Result" icon={CheckCircle2}>
                {state?.status !== 'done' ? (
                    <Empty icon={ShieldCheck} title="Nothing cleaned yet">
                        The cleaned file is scanned again with the same engine, so you can see exactly what is left.
                    </Empty>
                ) : (
                    <div className="space-y-5">
                        <div className="flex items-center justify-center gap-4 sm:gap-8">
                            <div className="text-center">
                                <RiskGauge score={report.riskScore} level={report.riskLevel} size={108} />
                                <p className="label mt-2">Before · {report.tagCount} tags</p>
                            </div>
                            <ArrowRight className="text-zinc-600" />
                            <div className="text-center">
                                <RiskGauge score={state.after.riskScore} level={state.after.riskLevel} size={108} />
                                <p className="label mt-2">After · {state.after.tagCount} tags</p>
                            </div>
                        </div>

                        <div className="rounded-lg border border-emerald-500/30 bg-emerald-500/10 p-3 text-sm text-emerald-100">
                            <p className="flex items-center gap-2 font-medium">
                                <CheckCircle2 size={16} />
                                {state.after.riskScore === 0 ? 'Verified clean on re-scan' : 'Cleaned — review what remains below'}
                            </p>
                            <p className="mt-1 text-emerald-200/80">
                                {converted ? 'Converted to JPEG. ' : state.result.lossless ? 'Pixels untouched (lossless). ' : 'Pixels re-encoded as PNG. '}
                                {formatSize(item.file.size)} → {formatSize(state.result.blob.size)}
                                {state.after.tagCount > 0 && ` · ${state.after.tagCount} tag kept (orientation)`}
                            </p>
                        </div>

                        {state.result.removed.length > 0 ? (
                            <div>
                                <p className="label mb-2">Removed</p>
                                <ul className="space-y-1 font-mono text-xs text-zinc-300">
                                    {state.result.removed.map((r, i) => <li key={i} className="flex gap-2"><span className="text-rose-400">−</span>{r}</li>)}
                                </ul>
                            </div>
                        ) : (
                            <p className="text-sm text-zinc-500">
                                {converted ? 'The new JPEG was made from the pixels alone, so none of the original metadata was carried over.'
                                    : 'There was nothing to remove — this file was already clean.'}
                            </p>
                        )}

                        {state.after.findings.filter((f) => f.points > 0).length > 0 && (
                            <div>
                                <p className="label mb-2">Still detectable</p>
                                <ul className="space-y-1 text-sm text-zinc-400">
                                    {state.after.findings.filter((f) => f.points > 0).map((f, i) => <li key={i}>{f.title} — {f.detail}</li>)}
                                </ul>
                            </div>
                        )}

                        <button onClick={() => download(state.result.blob, state.result.name)} className="btn-primary w-full">
                            <Download size={16} /> Download {state.result.name}
                        </button>
                    </div>
                )}
            </Panel>
        </div>
    );
}

function Toggle({ checked, onChange, title, hint }) {
    return (
        <label className="flex cursor-pointer items-start gap-3 rounded-lg border border-ink-700 bg-ink-850 p-3">
            <input type="checkbox" checked={checked} onChange={(e) => onChange(e.target.checked)} className="mt-0.5 h-4 w-4 accent-emerald-400" />
            <span>
                <span className="block text-sm font-medium text-zinc-100">{title}</span>
                <span className="block text-xs text-zinc-500">{hint}</span>
            </span>
        </label>
    );
}
