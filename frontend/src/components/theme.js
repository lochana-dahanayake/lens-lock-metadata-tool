export const SEVERITY = {
    CRITICAL: { text: 'text-rose-300', bg: 'bg-rose-500/10', border: 'border-rose-500/40', dot: 'bg-rose-400', stroke: '#fb7185' },
    HIGH: { text: 'text-orange-300', bg: 'bg-orange-500/10', border: 'border-orange-500/40', dot: 'bg-orange-400', stroke: '#fb923c' },
    MEDIUM: { text: 'text-amber-300', bg: 'bg-amber-500/10', border: 'border-amber-500/30', dot: 'bg-amber-400', stroke: '#fbbf24' },
    LOW: { text: 'text-sky-300', bg: 'bg-sky-500/10', border: 'border-sky-500/30', dot: 'bg-sky-400', stroke: '#38bdf8' },
    INFO: { text: 'text-zinc-400', bg: 'bg-zinc-500/10', border: 'border-ink-600', dot: 'bg-zinc-500', stroke: '#71717a' },
    CLEAN: { text: 'text-emerald-300', bg: 'bg-emerald-500/10', border: 'border-emerald-500/40', dot: 'bg-emerald-400', stroke: '#34d399' },
};

export const formatSize = (bytes) => {
    if (bytes == null) return '—';
    if (bytes < 1024) return `${bytes} B`;
    if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`;
    return `${(bytes / 1024 / 1024).toFixed(2)} MB`;
};
