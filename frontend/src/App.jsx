import { useCallback, useEffect, useRef, useState } from 'react';
import { useDropzone } from 'react-dropzone';
import { X } from 'lucide-react';
import { analyze, describeError, download, getCapabilities, sanitize } from './api';
import { cleanSource, displayUrl, needsConversion, phone, toJpeg } from './viewable';
import Report from './components/Report';
import { Badge, Spinner } from './components/ui';
import { SEVERITY } from './components/theme';

const ACCEPT = { 'image/*': ['.jpg', '.jpeg', '.png', '.webp', '.heic', '.heif', '.avif', '.tif', '.tiff', '.gif', '.bmp', '.jxl', '.jp2', '.psd',
    '.dng', '.cr2', '.cr3', '.crw', '.nef', '.nrw', '.arw', '.sr2', '.raf', '.rw2', '.rwl', '.orf', '.pef', '.srw', '.mrw', '.x3f', '.iiq', '.gpr'] };
// Chrome on Android opens the photo picker, which blanks the GPS position, when a page asks for images only. Asking for
// a general type as well makes it open the file chooser, which hands over the original file.
if (phone === 'android') ACCEPT['application/octet-stream'] = [];
const PARALLEL = 3;
const EXAMPLE = '/example-aurora.jpg';

export default function App() {
    const [items, setItems] = useState([]);
    const [activeId, setActiveId] = useState(null);
    const [caps, setCaps] = useState(null);
    const [serverDown, setServerDown] = useState(false);
    const [bulk, setBulk] = useState(null);
    const [rejected, setRejected] = useState(null);
    const [undo, setUndo] = useState(null);
    const maxMb = caps?.maxUploadMb ?? 100;
    const nextId = useRef(1);
    const queue = useRef([]);
    const running = useRef(0);
    const dropped = useRef(new Set());
    const visible = items.filter((it) => !it.removed);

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
        setActiveId(added[0].id);
        const process = async (item) => {
            if (dropped.current.has(item.id)) return;
            try {
                const report = await analyze(item.file);
                setServerDown(false);
                const convert = needsConversion(report.file.format);
                patch(item.id, { status: 'done', report, ...(convert && { view: { status: 'loading' } }) });
                if (convert) {
                    const blob = await toJpeg(item.file, report.file.format);
                    if (dropped.current.has(item.id)) return;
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

    const openExample = async () => {
        const blob = await (await fetch(EXAMPLE)).blob();
        onDrop([new File([blob], 'aurora.jpg', { type: 'image/jpeg' })]);
    };

    const onDropRejected = useCallback((list) => {
        const big = list.filter((r) => r.errors.some((e) => e.code === 'file-too-large'));
        const names = list.slice(0, 3).map((r) => r.file.name).join(', ') + (list.length > 3 ? ` and ${list.length - 3} more` : '');
        setRejected(`Skipped ${names}: ${big.length === list.length ? `larger than ${maxMb} MB` : 'not a supported image'}.`);
    }, [maxMb]);

    // Removed photos stay in the list, hidden, until the undo message goes away. An unfinished analysis can then still arrive.
    const purge = useCallback((ids) => {
        ids.forEach((id) => dropped.current.add(id));
        setItems((list) => list.filter((it) => {
            if (ids.includes(it.id)) release(it);
            return !ids.includes(it.id);
        }));
    }, []);

    const remove = (ids) => {
        if (undo) purge(undo.ids);
        const rest = visible.filter((it) => !ids.includes(it.id));
        if (ids.includes(activeId)) {
            const at = visible.findIndex((it) => it.id === activeId);
            setActiveId(rest[Math.min(at, rest.length - 1)]?.id ?? null);
        }
        setItems((list) => list.map((it) => (ids.includes(it.id) ? { ...it, removed: true } : it)));
        setUndo({ ids, activeId, text: ids.length === 1 ? `${visible.find((it) => it.id === ids[0]).file.name} removed` : `${ids.length} photos removed` });
    };

    const undoRemove = () => {
        setItems((list) => list.map((it) => (undo.ids.includes(it.id) ? { ...it, removed: false } : it)));
        setActiveId(undo.activeId);
        setUndo(null);
    };

    const finishRemove = useCallback((ids) => {
        purge(ids);
        setUndo(null);
    }, [purge]);

    const cleanAll = async () => {
        const ready = visible.filter((it) => it.status === 'done');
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

    const { getRootProps, getInputProps, isDragActive, open } = useDropzone({ onDrop, onDropRejected, accept: ACCEPT, maxSize: maxMb * 1024 * 1024, noClick: true, noKeyboard: true });
    const active = visible.find((it) => it.id === activeId);

    return (
        <div {...getRootProps()} className="min-h-screen">
            <input {...getInputProps()} />
            {isDragActive && (
                <div className="pointer-events-none fixed inset-0 z-[2000] flex items-center justify-center bg-page/95 text-3xl font-bold text-ink">
                    Drop to add
                </div>
            )}

            <header className="mx-auto flex max-w-7xl flex-wrap items-center justify-between gap-x-6 gap-y-1 px-5 py-5 sm:px-8">
                <h1 className="flex items-center gap-2.5 text-xl font-bold">
                    <img src="/favicon.svg" alt="" className="h-6 w-6" /> Lens-Lock
                </h1>
                {caps && !caps.exiftool && (
                    <p className="text-sm text-soft">ExifTool is not installed, so some camera details may be missing.</p>
                )}
            </header>

            {serverDown && (
                <p role="alert" className="bg-alarm px-5 py-2.5 text-center font-semibold text-page">
                    Lens-Lock&apos;s backend is not running. Start it, then add your photo again.
                </p>
            )}

            {rejected && (
                <div role="alert" className="flex items-center justify-center gap-3 bg-caution px-5 py-2 font-semibold text-page">
                    <span className="min-w-0 break-words">{rejected}</span>
                    <button aria-label="Dismiss" onClick={() => setRejected(null)} className="p-1"><X size={16} /></button>
                </div>
            )}

            {visible.length === 0 ? (
                <Landing open={open} openExample={openExample} maxMb={maxMb} />
            ) : (
                <main className="mx-auto grid max-w-7xl gap-8 px-5 pb-16 pt-3 sm:px-8 lg:grid-cols-[220px_minmax(0,1fr)] lg:gap-10">
                    <aside className="space-y-3 lg:sticky lg:top-6 lg:self-start">
                        <button onClick={open} className="btn-ghost w-full">Add photos</button>
                        <ul className="max-h-[60vh] space-y-1 overflow-y-auto">
                            {visible.map((it) => (
                                <li key={it.id} className={`flex items-center ${it.id === activeId ? 'bg-paper' : 'hover:bg-paper/50'}`}>
                                    <button onClick={() => setActiveId(it.id)} aria-current={it.id === activeId}
                                        className="flex min-w-0 flex-1 items-center gap-3 p-2 text-left">
                                        <Thumb key={displayUrl(it)} src={displayUrl(it)} />
                                        <span className="min-w-0 flex-1">
                                            <span className={`block truncate text-[15px] ${it.id === activeId ? 'font-bold' : ''}`}>{it.file.name}</span>
                                            {it.status === 'analyzing' && <span className="text-sm text-mute">Reading…</span>}
                                            {it.status === 'error' && <span className="text-sm font-semibold text-alarm">Could not read</span>}
                                            {it.status === 'done' && (
                                                <Badge level={it.report.riskLevel}>
                                                    {it.report.riskLevel === 'CLEAN' ? 'Clean' : `${SEVERITY[it.report.riskLevel].name} risk`}
                                                </Badge>
                                            )}
                                        </span>
                                    </button>
                                    <button aria-label={`Remove ${it.file.name}`} title="Remove" onClick={() => remove([it.id])} className="btn-icon mr-1">
                                        <X size={18} />
                                    </button>
                                </li>
                            ))}
                        </ul>
                        {visible.filter((it) => it.status === 'done').length > 1 && (
                            <button onClick={cleanAll} disabled={!!bulk} className="btn-ghost w-full">{bulk || 'Clean and download all'}</button>
                        )}
                        {visible.length > 1 && (
                            <button onClick={() => remove(visible.map((it) => it.id))} className="link px-2 text-[15px]">
                                Remove all
                            </button>
                        )}
                    </aside>

                    <section className="min-w-0">
                        {active?.status === 'analyzing' && <p className="text-xl"><Spinner label={`Reading ${active.file.name}`} /></p>}
                        {active?.status === 'error' && (
                            <div className="bg-paper p-7">
                                <p className="text-xl font-bold">This file could not be read</p>
                                <p className="mt-2 text-soft">{active.error}</p>
                                <button onClick={() => remove([active.id])} className="btn-ghost mt-5"><X size={18} /> Remove</button>
                            </div>
                        )}
                        {active?.status === 'done' && <Report key={active.id} item={active} patch={patch} onRemove={() => remove([active.id])} />}
                    </section>
                </main>
            )}

            {undo && <UndoMessage key={undo.ids.join()} undo={undo} onUndo={undoRemove} onDone={finishRemove} />}
        </div>
    );
}

/** Goes away by itself, but not while someone is pointing at it or has it focused. */
function UndoMessage({ undo, onUndo, onDone }) {
    const [held, setHeld] = useState(false);
    useEffect(() => {
        if (held) return;
        const timer = setTimeout(() => onDone(undo.ids), 6000);
        return () => clearTimeout(timer);
    }, [held, undo, onDone]);
    return (
        <div role="status" className="toast" onMouseEnter={() => setHeld(true)} onMouseLeave={() => setHeld(false)}
            onFocus={() => setHeld(true)} onBlur={() => setHeld(false)}>
            <span className="min-w-0 truncate">{undo.text}</span>
            <button onClick={onUndo} className="shrink-0 px-2 py-1 font-bold underline underline-offset-4">Undo</button>
        </div>
    );
}

/** Stays an empty square while a HEIC or RAW file is being converted. */
function Thumb({ src }) {
    const [ok, setOk] = useState(true);
    return (
        <span className="block h-12 w-12 shrink-0 bg-white p-[3px]">
            {ok ? <img src={src} alt="" onError={() => setOk(false)} className="h-full w-full object-cover" /> : <span className="block h-full w-full bg-tray" />}
        </span>
    );
}

function release(item) {
    URL.revokeObjectURL(item.url);
    if (item.view?.url) URL.revokeObjectURL(item.view.url);
    if (item.ela?.url) URL.revokeObjectURL(item.ela.url);
}

/** The first screen shows what the app does on a real photo, which can be opened as an example. */
function Landing({ open, openExample, maxMb }) {
    return (
        <main className="mx-auto grid max-w-7xl items-center gap-12 px-5 pb-16 pt-6 sm:px-8 lg:min-h-[78vh] lg:grid-cols-[minmax(0,1fr)_minmax(0,1.1fr)] lg:gap-20">
            <div>
                <h2 className="text-balance text-[42px] font-bold leading-[1.05] tracking-[-0.02em] sm:text-6xl">
                    Check a photo before you share it
                </h2>
                <p className="mt-5 max-w-[42ch] text-lg leading-relaxed text-soft">
                    Photos can carry the place, time and camera they came from. See what yours holds, and save a copy without it.
                </p>
                {phone && (
                    <p className="mt-5 max-w-[46ch] border-l-4 border-caution pl-4 leading-relaxed">
                        {phone === 'android' ? (
                            <>
                                <strong>To include the location, choose the photo with Files.</strong> Open Internal storage › DCIM › Camera.
                                Android removes the location from photos picked in Photos or Gallery.
                            </>
                        ) : 'To include the location, tap Options in the photo picker and make sure Location is on.'}
                    </p>
                )}
                <div className="mt-8 flex flex-wrap items-center gap-x-5 gap-y-3">
                    <button onClick={open} className="btn-primary px-7 py-3.5 text-lg">Choose photos</button>
                    <span className="hidden text-soft sm:inline">or drop them anywhere on this page</span>
                </div>
                <p className="mt-6 max-w-[52ch] text-sm leading-relaxed text-mute">
                    JPEG, PNG, WebP, HEIC, TIFF or RAW, up to {maxMb} MB each.
                </p>
            </div>

            <figure className="print mounted p-4 sm:p-5">
                <img src={EXAMPLE} alt="Green and red aurora above the Earth at night, seen from the space station" width="1400" height="932" className="h-auto w-full" />
                <figcaption className="px-1 pb-1 pt-4">
                    <p className="max-w-[54ch] leading-relaxed">
                        This file says it was taken on <strong>4 March 2012 at 17:20</strong> with a <strong>Nikon D3S</strong>, serial
                        number <strong>2007934</strong>, that had already taken <strong>107,118 photos</strong>.
                    </p>
                    <p className="mt-2 flex flex-wrap justify-between gap-x-6 gap-y-1 text-[15px]">
                        <button onClick={openExample} className="link">Open this example</button>
                        <span className="text-mute">Photo: NASA</span>
                    </p>
                </figcaption>
            </figure>
        </main>
    );
}
