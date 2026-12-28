import { useState } from 'react';
import {
    Camera, Clock, FileQuestion, ImageOff, Download, EyeOff, Fingerprint, Layers, ListTree, MapPin, Microscope, Route, ScanEye,
    ShieldAlert, ShieldCheck, Sparkles,
} from 'lucide-react';
import { displayUrl, phone } from '../viewable';
import { Badge, Field, Panel, RiskGauge, Spinner } from './ui';
import { formatSize, SEVERITY } from './theme';
import { CleanPanel, ForensicsPanel, HiddenPanel, InsightPanel, LocationPanel, MetadataPanel } from './Panels';

export default function Report({ item, patch, caps }) {
    const { report, file } = item;
    const url = displayUrl(item);
    const [unshowable, setUnshowable] = useState(null);
    const [tab, setTab] = useState('overview');
    const hiddenCount = report.hidden.length + (report.thumbnail ? 1 : 0);
    const tabs = [
        { id: 'overview', label: 'Overview', icon: ShieldAlert },
        { id: 'location', label: 'Location', icon: MapPin, flag: !!report.location },
        { id: 'metadata', label: 'Metadata', icon: ListTree, count: report.tagCount },
        { id: 'hidden', label: 'Hidden data', icon: EyeOff, count: hiddenCount },
        { id: 'forensics', label: 'Forensics', icon: Microscope },
        { id: 'insight', label: 'AI vision', icon: ScanEye },
        { id: 'clean', label: 'Clean', icon: ShieldCheck },
    ];

    return (
        <div className="animate-rise space-y-5">
            <div className="panel grid gap-6 p-5 md:grid-cols-[minmax(0,280px)_minmax(0,1fr)]">
                <div className="flex max-h-72 items-center justify-center overflow-hidden rounded-lg bg-ink-950">
                    {item.view?.status === 'loading' ? <Spinner label="Preparing preview…" /> : unshowable === url ? (
                        <p className="flex flex-col items-center gap-2 p-6 text-center text-sm text-zinc-500">
                            <ImageOff size={24} /> No preview for this {report.file.format} file. The analysis is not affected.
                        </p>
                    ) : (
                        <img src={url} alt={file.name} className="max-h-72 w-full object-contain" onError={() => setUnshowable(url)} />
                    )}
                </div>
                <div className="flex min-w-0 flex-col gap-4">
                    <div className="flex items-start gap-5">
                        <RiskGauge score={report.riskScore} level={report.riskLevel} />
                        <div className="min-w-0 flex-1">
                            <h2 className="truncate text-lg font-semibold text-white" title={file.name}>{file.name}</h2>
                            <p className="mt-1 text-sm leading-relaxed text-zinc-300">{report.summary}</p>
                            <p className="mt-3 flex flex-wrap items-center gap-2 text-sm">
                                <span className="text-zinc-200">
                                    <Route size={15} className="mr-2 inline-block align-[-2px] text-zinc-500" />
                                    {report.origin.verdict}
                                </span>
                                <span className="rounded border border-ink-600 px-1.5 py-0.5 text-[10px] font-medium tracking-wider text-zinc-500">
                                    {report.origin.confidence} CONFIDENCE
                                </span>
                            </p>
                        </div>
                    </div>
                    <div className="grid gap-2 sm:grid-cols-3">
                        <Fact icon={MapPin} label="Location" onClick={() => setTab('location')} danger
                            value={report.location && `${report.location.latitude.toFixed(5)}, ${report.location.longitude.toFixed(5)}`} />
                        <Fact icon={Clock} label={/created/.test(report.capture.takenAtSource) ? 'Created' : 'Taken'} onClick={() => setTab('overview')}
                            value={report.capture.takenAt || report.origin.filenameDate}
                            note={!report.capture.takenAt && report.origin.filenameDate ? 'from the filename' : null} />
                        <Fact icon={Camera} label="Device" onClick={() => setTab('metadata')}
                            value={deviceName(report.device)} />
                    </div>
                    <div className="mt-auto flex flex-wrap items-center justify-between gap-3 border-t border-ink-700 pt-4">
                        <dl className="flex flex-wrap gap-x-6 gap-y-1 font-mono text-xs text-zinc-400">
                            <span>{report.file.format}</span>
                            {report.file.width && <span>{report.file.width} × {report.file.height}</span>}
                            <span>{formatSize(report.file.size)}</span>
                            <span>{report.tagCount} embedded tags</span>
                        </dl>
                        <button onClick={() => setTab('clean')} className="btn-primary">
                            <Download size={16} /> Get clean copy
                        </button>
                    </div>
                </div>
            </div>

            <nav className="flex gap-1 overflow-x-auto overflow-y-hidden border-b border-ink-700" role="tablist">
                {tabs.map(({ id, label, icon: Icon, count, flag }) => (
                    <button
                        key={id} role="tab" aria-selected={tab === id} onClick={() => setTab(id)}
                        className={`-mb-px flex shrink-0 items-center gap-2 border-b-2 px-3.5 py-2.5 text-sm transition-colors ${tab === id ? 'border-emerald-400 text-white' : 'border-transparent text-zinc-500 hover:text-zinc-200'}`}
                    >
                        <Icon size={15} />
                        {label}
                        {count > 0 && <span className="rounded-full bg-ink-700 px-1.5 text-[11px] text-zinc-300">{count}</span>}
                        {flag && <span className="h-1.5 w-1.5 rounded-full bg-rose-400" />}
                    </button>
                ))}
            </nav>

            <div key={tab} className="animate-rise">
                {tab === 'overview' && <Overview report={report} goTo={setTab} />}
                {tab === 'location' && <LocationPanel report={report} item={item} patch={patch} />}
                {tab === 'metadata' && <MetadataPanel report={report} />}
                {tab === 'hidden' && <HiddenPanel report={report} imageUrl={url} />}
                {tab === 'forensics' && <ForensicsPanel report={report} item={item} patch={patch} />}
                {tab === 'insight' && <InsightPanel item={item} patch={patch} caps={caps} />}
                {tab === 'clean' && <CleanPanel report={report} item={item} patch={patch} />}
            </div>
        </div>
    );
}

/** "Apple iPhone 7", without repeating a make the model already starts with. */
const deviceName = ({ make, model }) => (make && model?.toLowerCase().startsWith(make.toLowerCase().split(' ')[0]) ? model : [make, model].filter(Boolean).join(' '));

function Fact({ icon: Icon, label, value, note, danger, onClick }) {
    return (
        <button onClick={onClick} className="min-w-0 rounded-lg border border-ink-700 bg-ink-850 px-3 py-2 text-left transition-colors hover:border-ink-600">
            <span className="label flex items-center gap-1.5"><Icon size={12} /> {label}</span>
            <span className={`mt-1 block break-words text-sm ${!value ? 'text-zinc-500' : danger ? 'text-rose-300' : 'text-zinc-100'}`}>{value || 'Not in this file'}</span>
            {note && <span className="block text-xs text-zinc-500">{note}</span>}
        </button>
    );
}

/** Explains an empty report, which otherwise looks like the tool failed. */
function MissingNote({ report }) {
    const screenshot = report.origin.platform === 'Screenshot';
    return (
        <Panel title={screenshot ? 'Screenshots have no camera details' : 'This file has no location, date or camera details'} icon={FileQuestion} className="xl:col-span-2">
            <p className="max-w-3xl text-sm leading-relaxed text-zinc-300">
                {screenshot
                    ? 'A screenshot is a new picture made by the device, so it never contains the location, date or camera of what is on screen.'
                    : 'Cameras and phones write these into every photo, so they were most likely deleted along the way. WhatsApp, Facebook, Instagram and many websites do this automatically. Once deleted they are not in the file any more, and no tool can read them back.'}
            </p>
            {!screenshot && (
                <ul className="mt-3 list-disc space-y-1.5 pl-5 text-sm text-zinc-400 marker:text-emerald-400">
                    <li>Ask the sender for the original, sent as a <span className="text-zinc-200">document or file</span> instead of a photo.</li>
                    <li>If it is your own photo, take it from the phone&apos;s gallery by cable or cloud backup, not from a chat.</li>
                    {phone && <li>Phones can also remove the location during upload. Try again from a computer.</li>}
                </ul>
            )}
        </Panel>
    );
}

const CATEGORY_TAB = { Location: 'location', 'Hidden data': 'hidden', Tracking: 'hidden', Provenance: 'hidden' };

function Overview({ report, goTo }) {
    const { device, capture, origin, timeline, findings } = report;
    const hasDevice = [device.make, device.model, device.lens, device.software, device.serialNumber, device.lensSerialNumber,
        device.owner, device.artist, device.copyright].some(Boolean);
    const hasCapture = [capture.exposure, capture.aperture, capture.iso, capture.focalLength, capture.focalLength35mm, capture.flash].some(Boolean);
    return (
        <div className="grid gap-5 xl:grid-cols-[minmax(0,1.15fr)_minmax(0,1fr)]">
            {!report.location && !hasDevice && !capture.takenAt && <MissingNote report={report} />}
            <Panel title={`Findings (${findings.length})`} icon={ShieldAlert}>
                {findings.length === 0 ? (
                    <div className="flex items-center gap-3 rounded-lg border border-emerald-500/30 bg-emerald-500/10 p-4 text-sm text-emerald-200">
                        <ShieldCheck size={20} className="shrink-0" />
                        Nothing personal is stored inside this file. What is visible in the picture itself is a separate question — see AI vision.
                    </div>
                ) : (
                    <ul className="space-y-2">
                        {findings.map((f, i) => {
                            const s = SEVERITY[f.severity] || SEVERITY.INFO;
                            const target = CATEGORY_TAB[f.category];
                            return (
                                <li key={i} className={`rounded-lg border-l-2 bg-ink-850 p-3 ${s.border}`}>
                                    <div className="flex flex-wrap items-center gap-2">
                                        <Badge level={f.severity} />
                                        <span className="text-sm font-medium text-zinc-100">{f.title}</span>
                                        <span className="ml-auto text-[11px] uppercase tracking-wider text-zinc-600">{f.category}</span>
                                    </div>
                                    <p className="mt-1.5 break-words text-sm leading-relaxed text-zinc-400">{f.detail}</p>
                                    {target && (
                                        <button onClick={() => goTo(target)} className="mt-1.5 text-xs font-medium text-emerald-400 hover:text-emerald-300">
                                            Show details →
                                        </button>
                                    )}
                                </li>
                            );
                        })}
                    </ul>
                )}
            </Panel>

            <div className="space-y-5">
                <Panel title="Where this file has been" icon={Fingerprint}>
                    <ul className="space-y-3">
                        {origin.signals.map((s, i) => (
                            <li key={i} className="text-sm">
                                <span className="label">{s.label}</span>
                                <p className="mt-0.5 leading-relaxed text-zinc-300">{s.detail}</p>
                            </li>
                        ))}
                        {origin.signals.length === 0 && <p className="text-sm text-zinc-500">No signals available for this format.</p>}
                    </ul>
                </Panel>

                {hasDevice && <Panel title="Device" icon={Camera}>
                    <div className="grid grid-cols-2 gap-4">
                        <Field label="Make / model" value={[device.make, device.model].filter(Boolean).join(' ')} />
                        <Field label="Lens" value={device.lens} />
                        <Field label="Software" value={device.software} />
                        <Field label="Serial number" value={device.serialNumber || device.lensSerialNumber} danger />
                        <Field label="Owner / artist" value={device.owner || device.artist} danger />
                        <Field label="Copyright" value={device.copyright} />
                    </div>
                </Panel>}

                {hasCapture && <Panel title="Capture" icon={Layers}>
                    <div className="grid grid-cols-3 gap-4">
                        <Field label="Shutter" value={capture.exposure} />
                        <Field label="Aperture" value={capture.aperture} />
                        <Field label="ISO" value={capture.iso} />
                        <Field label="Focal length" value={capture.focalLength} />
                        <Field label="35 mm equiv." value={capture.focalLength35mm} />
                        <Field label="Flash" value={capture.flash} mono={false} />
                    </div>
                </Panel>}

                <Panel title="Timeline" icon={Clock}>
                    {timeline.length === 0 ? (
                        <p className="text-sm text-zinc-500">No timestamps could be recovered from the file or its name.</p>
                    ) : (
                        <ol className="relative space-y-4 border-l border-ink-600 pl-5">
                            {timeline.map((t, i) => (
                                <li key={i} className="relative">
                                    <span className="absolute -left-[25px] top-1.5 h-2 w-2 rounded-full bg-emerald-400 ring-4 ring-ink-900" />
                                    <p className="font-mono text-sm text-zinc-100">{t.when}</p>
                                    <p className="text-xs text-zinc-500">{t.label} · {t.source}</p>
                                </li>
                            ))}
                        </ol>
                    )}
                    {capture.timezone && <p className="mt-3 text-xs text-zinc-500">Device time zone: UTC{capture.timezone}</p>}
                </Panel>

                <button onClick={() => goTo('insight')} className="panel flex w-full items-center gap-3 p-4 text-left transition-colors hover:border-emerald-400/40">
                    <Sparkles size={18} className="shrink-0 text-emerald-400" />
                    <span className="text-sm text-zinc-300">
                        Metadata is only half the story. <span className="text-white">Check what the picture itself reveals →</span>
                    </span>
                </button>
            </div>
        </div>
    );
}
