import { useState } from 'react';
import { X } from 'lucide-react';
import { displayUrl, phone } from '../viewable';
import { Badge, Field, Panel, RiskDot, Spinner } from './ui';
import { formatDate, formatSize } from './theme';
import { CleanPanel, ForensicsPanel, HiddenPanel, LocationPanel, MetadataPanel } from './Panels';

export default function Report({ item, patch, onRemove }) {
    const { report, file } = item;
    const url = displayUrl(item);
    const [unshowable, setUnshowable] = useState(null);
    const [tab, setTab] = useState('overview');
    const { location, capture, origin } = report;
    const tabs = [
        { id: 'overview', label: 'Overview' },
        { id: 'location', label: 'Location' },
        { id: 'metadata', label: 'All metadata', count: report.tagCount },
        { id: 'hidden', label: 'Hidden data', count: report.hidden.length + (report.thumbnail ? 1 : 0) },
        { id: 'forensics', label: 'Edit check' },
        { id: 'clean', label: 'Clean copy' },
    ];

    return (
        <div>
            <div className="grid items-start gap-8 md:grid-cols-[minmax(0,340px)_minmax(0,1fr)]">
                <figure className="print mounted mx-auto w-fit max-w-full md:mx-0">
                    {item.view?.status === 'loading' || unshowable === url ? (
                        <div className="flex h-56 w-72 max-w-full items-center justify-center bg-tray p-6 text-center text-soft">
                            {item.view?.status === 'loading' ? <Spinner label="Preparing preview" />
                                : `Your browser cannot show this ${report.file.format} file. The results are not affected.`}
                        </div>
                    ) : (
                        <img src={url} alt={file.name} className="max-h-80 max-w-full object-contain" onError={() => setUnshowable(url)} />
                    )}
                    <figcaption className="px-1 pb-1 pt-3 text-sm text-mute">
                        {report.file.format}{report.file.width ? `, ${report.file.width} × ${report.file.height}` : ''}, {formatSize(report.file.size)}
                    </figcaption>
                </figure>

                <div className="min-w-0">
                    <div className="flex items-center justify-between gap-4">
                        <div className="flex min-w-0 items-center gap-2.5">
                            <RiskDot level={report.riskLevel} />
                            <h2 className="min-w-0 truncate text-soft" title={file.name}>{file.name}</h2>
                        </div>
                        <button onClick={onRemove} className="btn -my-2 -mr-3 shrink-0 px-3 py-2 text-soft hover:text-ink"><X size={18} /> Remove</button>
                    </div>
                    <p className="mt-1 max-w-2xl text-balance text-2xl font-bold leading-snug sm:text-[28px]">{report.summary}</p>
                    <dl className="mt-6 space-y-3">
                        <Fact label="Taken at" danger value={location && `${location.latitude.toFixed(5)}, ${location.longitude.toFixed(5)}`}
                            note={report.locationRemoved ? 'It was removed before upload' : null}
                            action={location && <button onClick={() => setTab('location')} className="link">Show on map</button>} />
                        <Fact label={/created/.test(capture.takenAtSource) ? 'Created on' : 'Taken on'} value={formatDate(capture.takenAt || origin.filenameDate)}
                            note={!capture.takenAt && origin.filenameDate ? 'From the file name' : null} />
                        <Fact label="Taken with" value={deviceName(report.device)} />
                    </dl>
                    {report.riskScore > 0 && <button onClick={() => setTab('clean')} className="btn-primary mt-7">Make a clean copy</button>}
                </div>
            </div>

            <div className="mt-10 bg-paper">
                <nav className="flex gap-6 overflow-x-auto overflow-y-hidden border-b border-line px-5 sm:px-7" role="tablist">
                    {tabs.map(({ id, label, count }) => (
                        <button
                            key={id} role="tab" aria-selected={tab === id} onClick={() => setTab(id)}
                            className={`shrink-0 border-b-[3px] pb-3 pt-4 ${tab === id ? 'border-accent font-bold text-ink' : 'border-transparent text-soft hover:text-ink'}`}
                        >
                            {label}{count > 0 && <span className="ml-1.5 font-normal text-mute">{count}</span>}
                        </button>
                    ))}
                </nav>
                <div className="px-5 py-7 sm:px-7">
                    {tab === 'overview' && <Overview report={report} goTo={setTab} />}
                    {tab === 'location' && <LocationPanel report={report} item={item} patch={patch} />}
                    {tab === 'metadata' && <MetadataPanel report={report} />}
                    {tab === 'hidden' && <HiddenPanel report={report} imageUrl={url} />}
                    {tab === 'forensics' && <ForensicsPanel report={report} item={item} patch={patch} />}
                    {tab === 'clean' && <CleanPanel report={report} item={item} patch={patch} />}
                </div>
            </div>
        </div>
    );
}

/** "Apple iPhone 7", without repeating a make the model already starts with. */
const deviceName = ({ make, model }) => (make && model?.toLowerCase().startsWith(make.toLowerCase().split(' ')[0]) ? model : [make, model].filter(Boolean).join(' '));

function Fact({ label, value, note, danger, action }) {
    return (
        <div className="grid gap-x-4 sm:grid-cols-[6.5rem_minmax(0,1fr)] sm:items-baseline">
            <dt className="text-mute">{label}</dt>
            <dd className="flex flex-wrap items-baseline gap-x-4">
                <span className={`break-words text-xl ${!value ? 'text-mute' : danger ? 'font-semibold text-alarm' : 'font-semibold'}`}>{value || 'Not in this file'}</span>
                {note && <span className="text-sm text-mute">{note}</span>}
                {action}
            </dd>
        </div>
    );
}

/** Explains an empty report, which otherwise looks like the tool failed. */
function MissingNote({ report }) {
    const screenshot = report.origin.platform === 'Screenshot';
    const graphic = ['PNG', 'GIF', 'BMP', 'WEBP'].includes(report.file.format);
    return (
        <Panel title={screenshot ? 'Screenshots have no camera details' : 'Why there are no details'} className="lg:col-span-2">
            <p className="max-w-[70ch] leading-relaxed text-soft">
                {screenshot
                    ? 'A screenshot is a new picture made by the device, so it never contains the location, date or camera of what is on screen.'
                    : graphic ? `${report.file.format} images are usually made or converted on a computer, so they often have no location, date or camera. If this began as a photo, those details were lost in the conversion and no tool can read them back.`
                    : 'Cameras and phones write the location, date and camera into every photo, so they were most likely deleted along the way. WhatsApp, Facebook, Instagram and many websites do this automatically. Once deleted they are not in the file any more, and no tool can read them back.'}
            </p>
            {!screenshot && (
                <ul className="mt-3 max-w-[70ch] list-disc space-y-1.5 pl-5 text-soft">
                    <li>Ask the sender for the original, sent as a document or file instead of a photo.</li>
                    <li>If it is your own photo, take it from the phone&apos;s gallery by cable or cloud backup, not from a chat.</li>
                    {phone === 'android' && <li>Choose the photo with Files, not Photos or Gallery, so Android keeps the location.</li>}
                </ul>
            )}
        </Panel>
    );
}

const MORE = {
    Location: ['location', 'Show on map'],
    'Hidden data': ['hidden', 'Show hidden data'],
    Tracking: ['hidden', 'Show hidden data'],
    Provenance: ['hidden', 'Show hidden data'],
};

function Overview({ report, goTo }) {
    const { device, capture, origin, timeline, findings } = report;
    const hasDevice = [device.make, device.model, device.lens, device.software, device.serialNumber, device.lensSerialNumber,
        device.owner, device.artist, device.copyright].some(Boolean);
    const hasCapture = [capture.exposure, capture.aperture, capture.iso, capture.focalLength, capture.focalLength35mm, capture.flash].some(Boolean);
    return (
        <div className="grid gap-x-14 gap-y-10 lg:grid-cols-[minmax(0,1.2fr)_minmax(0,1fr)]">
            {!report.location && !hasDevice && !capture.takenAt && <MissingNote report={report} />}
            <Panel title="What this file reveals">
                {findings.length === 0 ? (
                    <p className="text-clean">Nothing personal is stored inside this file.</p>
                ) : (
                    <ul className="divide-y divide-line">
                        {findings.map((f, i) => (
                            <li key={i} className="py-4 first:pt-1">
                                <div className="flex items-baseline justify-between gap-4">
                                    <span className="font-semibold">{f.title}</span>
                                    <Badge level={f.severity} />
                                </div>
                                <p className="mt-1 break-words leading-relaxed text-soft">{f.detail}</p>
                                {MORE[f.category] && (
                                    <button onClick={() => goTo(MORE[f.category][0])} className="link mt-1">{MORE[f.category][1]}</button>
                                )}
                            </li>
                        ))}
                    </ul>
                )}
            </Panel>

            <div className="space-y-10">
                <Panel title="Where this file has been">
                    <p className="font-semibold">{origin.verdict}</p>
                    <p className="label">{{ HIGH: 'Strong evidence', MEDIUM: 'Likely, not certain', LOW: 'Weak evidence' }[origin.confidence]}</p>
                    <ul className="mt-3 space-y-2">
                        {origin.signals.map((s, i) => <li key={i} className="leading-relaxed text-soft">{s.detail}</li>)}
                    </ul>
                </Panel>

                {hasDevice && <Panel title="Device">
                    <div className="grid grid-cols-2 gap-4">
                        <Field label="Camera" value={deviceName(device)} />
                        <Field label="Lens" value={device.lens} />
                        <Field label="Software" value={device.software} />
                        <Field label="Serial number" value={device.serialNumber || device.lensSerialNumber} danger />
                        <Field label="Owner or artist" value={device.owner || device.artist} danger />
                        <Field label="Copyright" value={device.copyright} />
                    </div>
                </Panel>}

                {hasCapture && <Panel title="Camera settings">
                    <div className="grid grid-cols-2 gap-4 sm:grid-cols-3">
                        <Field label="Shutter" value={capture.exposure} />
                        <Field label="Aperture" value={capture.aperture} />
                        <Field label="ISO" value={capture.iso} />
                        <Field label="Focal length" value={capture.focalLength} />
                        <Field label="35 mm equivalent" value={capture.focalLength35mm} />
                        <Field label="Flash" value={capture.flash} />
                    </div>
                </Panel>}

                {timeline.length > 0 && <Panel title="Timeline">
                    <ol className="space-y-3">
                        {timeline.map((t, i) => (
                            <li key={i}>
                                <p className="font-semibold">{t.when}</p>
                                <p className="text-sm text-mute">{t.label}, from {t.source}</p>
                            </li>
                        ))}
                    </ol>
                    {capture.timezone && <p className="label mt-3">Device time zone: UTC{capture.timezone}</p>}
                </Panel>}
            </div>
        </div>
    );
}
