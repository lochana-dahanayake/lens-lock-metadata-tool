import { useCallback, useEffect, useRef, useState } from 'react';
import { useDropzone } from 'react-dropzone';
import { AlertTriangle, Aperture, EyeOff, FileSearch, ImagePlus, MapPin, ShieldCheck, Trash2, X } from 'lucide-react';
import { analyze, describeError, download, getCapabilities, sanitize } from './api';
import { cleanSource, displayUrl, needsConversion, phone, toJpeg } from './viewable';
import Report from './components/Report';
import { Badge, Spinner } from './components/ui';
import { formatSize } from './components/theme';

const ACCEPT = { 'image/*': ['.jpg', '.jpeg', '.png', '.webp', '.heic', '.heif', '.avif', '.tif', '.tiff', '.gif', '.bmp', '.jxl', '.jp2', '.psd',
    '.dng', '.cr2', '.cr3', '.crw', '.nef', '.nrw', '.arw', '.sr2', '.raf', '.rw2', '.rwl', '.orf', '.pef', '.srw', '.mrw', '.x3f', '.iiq', '.gpr'] };
// Chrome on Android opens the photo picker, which blanks the GPS position, when a page asks for images only. Asking for
// a general type as well makes it open the file chooser, which hands over the original file.
if (phone === 'android') ACCEPT['application/octet-stream'] = [];
const MAX_SIZE = 100 * 1024 * 1024;
const PARALLEL = 3;

export default function App() {
    const [items, setItems] = useState([]);
    const [activeId, setActiveId] = useState(null);
    const [caps, setCaps] = useState(null);
    const [serverDown, setServerDown] = useState(false);
    const [bulk, setBulk] = useState(null);
    const [rejected, setRejected] = useState(null);
    const nextId = useRef(1);
    const queue = useRef([]);
    const running = useRef(0);

    useEffect(() => {
        getCapabilities().then(setCaps).catch(() => setServerDown(true));
    }, []);

    const patch = useCallback((id, changes) => {
        setItems((list) => list.map((it) => (it.id === id ? { ...it, ...changes } : it)));
    }, []);

    const onDrop = useCallback((files, rejections) => {
        if (!rejections?.length) setRejected(null);
        if (!files.length) return;
        const added = files.map((file) => ({
            id: nextId.current++, file, url: URL.createObjectURL(file), status: 'analyzing',
        }));
        setItems((list) => [...list, ...added]);
        setActiveId((current) => current ?? added[0].id);
        const process = async (item) => {
            try {
                const report = await analyze(item.file);
                setServerDown(false);
                const convert = needsConversion(report.file.format);
                patch(item.id, { status: 'done', report, ...(convert && { view: { status: 'loading' } }) });
                if (convert) {
                    const blob = await toJpeg(item.file, report.file.format);
                    patch(item.id, { view: blob ? { status: 'done', blob, url: URL.createObjectURL(blob) } : { status: 'none' } });
                }
            } catch (err) {
                patch(item.id, { status: 'error', error: await describeError(err) });
            }
        };
        // A few at a time: fifty photos at once would only make each of them slower.
        const next = () => {
            while (running.current < PARALLEL && queue.current.length) {
                running.current++;
                process(queue.current.shift()).finally(() => { running.current--; next(); });
            }
        };
        queue.current.push(...added);
        next();
    }, [patch]);

    const onDropRejected = useCallback((list) => {
        const big = list.filter((r) => r.errors.some((e) => e.code === 'file-too-large'));
        const names = list.slice(0, 3).map((r) => r.file.name).join(', ') + (list.length > 3 ? ` and ${list.length - 3} more` : '');
        setRejected(`Skipped ${names}: ${big.length === list.length ? 'larger than 100 MB' : 'not a supported image'}.`);
    }, []);

    const remove = (id) => {
        setItems((list) => {
            const gone = list.find((it) => it.id === id);
            if (gone) release(gone);
            const rest = list.filter((it) => it.id !== id);
            if (id === activeId) setActiveId(rest[0]?.id ?? null);
            return rest;
        });
    };

    const cleanAll = async () => {
        const ready = items.filter((it) => it.status === 'done');
        let failed = 0;
        for (let i = 0; i < ready.length; i++) {
            setBulk(`Cleaning ${i + 1} of ${ready.length}…`);
            try {
                const result = await sanitize(cleanSource(ready[i]), { keepOrientation: true, keepColorProfile: true });
                download(result.blob, result.name);
            } catch {
                failed++;
            }
        }
        setBulk(failed ? `${failed} file(s) could not be cleaned` : `${ready.length} clean copies downloaded`);
        setTimeout(() => setBulk(null), 4000);
    };

    const { getRootProps, getInputProps, isDragActive, open } = useDropzone({ onDrop, onDropRejected, accept: ACCEPT, maxSize: MAX_SIZE, noClick: true, noKeyboard: true });
    const active = items.find((it) => it.id === activeId);

    return (
        <div {...getRootProps()} className="min-h-screen">
            <input {...getInputProps()} />
            {isDragActive && (
                <div className="pointer-events-none fixed inset-0 z-[2000] flex items-center justify-center bg-ink-950/80 backdrop-blur-sm">
                    <div className="rounded-2xl border-2 border-dashed border-emerald-400 px-16 py-12 text-lg font-medium text-emerald-300">
                        Drop to analyse
                    </div>
                </div>
            )}

            <header className="border-b border-ink-700/70 bg-ink-950/70 backdrop-blur">
                <div className="mx-auto flex max-w-7xl items-center justify-between gap-4 px-5 py-3.5">
                    <div className="flex items-center gap-3">
                        <div className="flex h-9 w-9 items-center justify-center rounded-lg bg-emerald-400/10 ring-1 ring-emerald-400/30">
                            <Aperture size={19} className="text-emerald-400" />
                        </div>
                        <div>
                            <h1 className="text-[15px] font-semibold leading-tight text-white">Lens-Lock</h1>
                            <p className="text-xs text-zinc-500">Image privacy forensics</p>
                        </div>
                    </div>
                    <div className="flex items-center gap-2 text-xs">
                        {caps && (
                            <>
                                <EngineChip on label="Metadata engine" hint="EXIF, maker notes, XMP, IPTC, ICC" />
                                <EngineChip on={caps.exiftool} label={caps.exiftool ? `ExifTool ${caps.exiftoolVersion}` : 'ExifTool'}
                                    hint={caps.exiftool ? 'Deep maker-note decoding is active' : 'Not installed. Install ExifTool for deeper maker-note decoding.'} />
                            </>
                        )}
                    </div>
                </div>
            </header>

            {serverDown && (
                <div className="border-b border-rose-500/30 bg-rose-500/10 px-5 py-2 text-center text-sm text-rose-200">
                    Cannot reach the Lens-Lock server on port 8080. Start the Spring Boot app, then drop your image again.
                </div>
            )}

            {rejected && (
                <div role="alert" className="flex items-center justify-center gap-3 border-b border-amber-500/30 bg-amber-500/10 px-5 py-2 text-sm text-amber-200">
                    <span className="min-w-0 break-words">{rejected}</span>
                    <button aria-label="Dismiss" onClick={() => setRejected(null)} className="rounded p-1 hover:bg-amber-500/20"><X size={14} /></button>
                </div>
            )}

            {items.length === 0 ? (
                <Landing open={open} />
            ) : (
                <main className="mx-auto grid max-w-7xl gap-5 px-5 py-6 lg:grid-cols-[260px_minmax(0,1fr)]">
                    <aside className="space-y-3 lg:sticky lg:top-6 lg:self-start">
                        <button onClick={open} className="btn-ghost w-full border-dashed py-3">
                            <ImagePlus size={16} /> Add images
                        </button>
                        <ul className="max-h-[60vh] space-y-1.5 overflow-y-auto pr-1">
                            {items.map((it) => (
                                <li key={it.id}>
                                    <div
                                        role="button" tabIndex={0}
                                        onClick={() => setActiveId(it.id)}
                                        onKeyDown={(e) => e.key === 'Enter' && setActiveId(it.id)}
                                        className={`group flex cursor-pointer items-center gap-3 rounded-lg border p-2 transition-colors ${it.id === activeId ? 'border-emerald-400/50 bg-ink-800' : 'border-transparent hover:bg-ink-850'}`}
                                    >
                                        <Thumb key={displayUrl(it)} src={displayUrl(it)} />
                                        <div className="min-w-0 flex-1">
                                            <p className="truncate text-sm text-zinc-100">{it.file.name}</p>
                                            <div className="mt-0.5 flex items-center gap-2 text-xs text-zinc-500">
                                                {it.status === 'analyzing' && <Spinner label="Analysing" />}
                                                {it.status === 'error' && <span className="text-rose-300">Failed</span>}
                                                {it.status === 'done' && (
                                                    <>
                                                        <Badge level={it.report.riskLevel}>{it.report.riskScore}</Badge>
                                                        <span>{formatSize(it.file.size)}</span>
                                                    </>
                                                )}
                                            </div>
                                        </div>
                                        <button
                                            aria-label={`Remove ${it.file.name}`}
                                            onClick={(e) => { e.stopPropagation(); remove(it.id); }}
                                            className="rounded p-1 text-zinc-600 opacity-0 hover:bg-ink-700 hover:text-zinc-200 focus:opacity-100 group-hover:opacity-100 [@media(hover:none)]:opacity-100"
                                        >
                                            <X size={14} />
                                        </button>
                                    </div>
                                </li>
                            ))}
                        </ul>
                        {items.filter((it) => it.status === 'done').length > 1 && (
                            <button onClick={cleanAll} disabled={!!bulk} className="btn-primary w-full">
                                <ShieldCheck size={16} /> {bulk || 'Clean & download all'}
                            </button>
                        )}
                        {items.length > 1 && (
                            <button onClick={() => { items.forEach(release); setItems([]); setActiveId(null); }}
                                className="btn w-full text-zinc-500 hover:text-zinc-200">
                                <Trash2 size={14} /> Clear list
                            </button>
                        )}
                    </aside>

                    <section className="min-w-0">
                        {active?.status === 'analyzing' && <Analysing item={active} />}
                        {active?.status === 'error' && (
                            <div className="panel p-10 text-center">
                                <p className="text-base font-medium text-white">This file could not be analysed</p>
                                <p className="mt-2 text-sm text-rose-200">{active.error}</p>
                            </div>
                        )}
                        {active?.status === 'done' && <Report key={active.id} item={active} patch={patch} />}
                    </section>
                </main>
            )}
        </div>
    );
}

/** Stays an empty square while a HEIC or RAW file is being converted. */
function Thumb({ src }) {
    const [ok, setOk] = useState(true);
    return ok ? <img src={src} alt="" onError={() => setOk(false)} className="h-11 w-11 shrink-0 rounded-md bg-ink-800 object-cover" />
        : <span className="h-11 w-11 shrink-0 rounded-md bg-ink-800" />;
}

function release(item) {
    URL.revokeObjectURL(item.url);
    if (item.view?.url) URL.revokeObjectURL(item.view.url);
}

function EngineChip({ on, label, hint }) {
    return (
        <span title={hint} className={`hidden items-center gap-1.5 rounded-full border px-2.5 py-1 sm:inline-flex ${on ? 'border-emerald-400/30 text-emerald-300' : 'border-ink-700 text-zinc-500'}`}>
            <span className={`h-1.5 w-1.5 rounded-full ${on ? 'bg-emerald-400' : 'bg-zinc-600'}`} />
            {label}
        </span>
    );
}

function Analysing({ item }) {
    return (
        <div className="panel flex flex-col items-center gap-5 p-12">
            <div className="relative h-48 w-72 overflow-hidden rounded-lg bg-ink-800">
                <img src={item.url} alt="" className="h-full w-full object-cover opacity-60" />
                <div className="absolute inset-x-0 top-0 h-1/4 animate-scan bg-gradient-to-b from-transparent via-emerald-400/30 to-transparent" />
            </div>
            <Spinner label="Reading metadata, scanning for hidden data, fingerprinting the source…" />
        </div>
    );
}

const FEATURES = [
    { icon: MapPin, title: 'Everything the file says', text: 'GPS, device, serial numbers, owner names, edit history and every maker-note tag, grouped and searchable.' },
    { icon: FileSearch, title: 'What survives stripping', text: 'When metadata is gone, filename patterns, compression fingerprints and platform tags still show where a file has been.' },
    { icon: EyeOff, title: 'What viewers never show', text: 'Embedded previews of the uncropped original, motion-photo videos, AI prompts and data appended after the image.' },
    { icon: ShieldCheck, title: 'Lossless cleaning', text: 'Metadata is cut out at the container level. Pixels are copied byte-for-byte, then the result is re-scanned to prove it.' },
];

function Landing({ open }) {
    return (
        <main className="mx-auto max-w-5xl px-5 pb-16 pt-14">
            <div className="mx-auto max-w-2xl text-center">
                <h2 className="text-4xl font-semibold tracking-tight text-white sm:text-5xl">
                    See what your photos <span className="text-emerald-400">give away</span>
                </h2>
                <p className="mt-4 text-base text-zinc-400">
                    A photo carries more than pixels. Lens-Lock reads everything inside the file, infers what it can when
                    the metadata has been removed, and hands back a clean copy.
                </p>
            </div>

            <button
                onClick={open}
                className="group mx-auto mt-10 flex w-full max-w-2xl flex-col items-center gap-3 rounded-2xl border-2 border-dashed border-ink-600 bg-ink-900/60 px-6 py-14 transition-colors hover:border-emerald-400/60 hover:bg-ink-850"
            >
                <span className="flex h-14 w-14 items-center justify-center rounded-full bg-emerald-400/10 text-emerald-400 transition-transform group-hover:scale-105">
                    <ImagePlus size={26} />
                </span>
                <span className="text-lg font-medium text-white">Drop images here or click to browse</span>
                <span className="text-sm text-zinc-500">JPEG, PNG, WebP, HEIC, TIFF and RAW · several at once · up to 100 MB each</span>
            </button>
            {phone && (
                <div className="mx-auto mt-4 flex max-w-2xl items-start gap-2.5 rounded-lg border border-amber-500/30 bg-amber-500/10 p-3 text-left text-sm leading-relaxed text-amber-100">
                    <AlertTriangle size={16} className="mt-0.5 shrink-0 text-amber-300" />
                    {phone === 'android' ? (
                        <p>
                            <span className="font-medium text-amber-50">To include the location, choose the photo with Files.</span> Open
                            Internal storage › DCIM › Camera. Android removes the location from photos picked in Photos or Gallery.
                        </p>
                    ) : (
                        <p>To include the location, tap Options in the photo picker and make sure Location is on.</p>
                    )}
                </div>
            )}
            <p className="mt-3 text-center text-xs text-zinc-600">
                Files are processed in memory by your own local server and never stored.
            </p>

            <div className="mt-14 grid gap-4 sm:grid-cols-2">
                {FEATURES.map(({ icon: Icon, title, text }) => (
                    <div key={title} className="panel p-5">
                        <Icon size={18} className="text-emerald-400" />
                        <h3 className="mt-3 text-sm font-semibold text-white">{title}</h3>
                        <p className="mt-1.5 text-sm leading-relaxed text-zinc-400">{text}</p>
                    </div>
                ))}
            </div>
        </main>
    );
}
