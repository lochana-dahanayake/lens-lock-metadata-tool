import { Loader2 } from 'lucide-react';
import { SEVERITY } from './theme';

export function Badge({ level, children }) {
    const s = SEVERITY[level] || SEVERITY.INFO;
    return (
        <span className={`inline-flex items-center gap-1.5 rounded-full border px-2 py-0.5 text-[11px] font-semibold tracking-wide ${s.text} ${s.bg} ${s.border}`}>
            <span className={`h-1.5 w-1.5 rounded-full ${s.dot}`} />
            {children ?? level}
        </span>
    );
}

export function RiskGauge({ score, level, size = 132 }) {
    const s = SEVERITY[level] || SEVERITY.INFO;
    const r = 52;
    const c = 2 * Math.PI * r;
    return (
        <div className="relative shrink-0" style={{ width: size, height: size }}>
            <svg viewBox="0 0 120 120" className="-rotate-90">
                <circle cx="60" cy="60" r={r} fill="none" stroke="#232c30" strokeWidth="9" />
                <circle
                    cx="60" cy="60" r={r} fill="none" stroke={s.stroke} strokeWidth="9" strokeLinecap="round"
                    strokeDasharray={c} strokeDashoffset={c * (1 - Math.max(score, 2) / 100)}
                    style={{ transition: 'stroke-dashoffset .8s ease-out' }}
                />
            </svg>
            <div className="absolute inset-0 flex flex-col items-center justify-center">
                <span className="font-mono text-3xl font-semibold text-white">{score}</span>
                <span className={`text-[10px] font-semibold tracking-widest ${s.text}`}>{level === 'CLEAN' ? 'CLEAN' : `${level} RISK`}</span>
            </div>
        </div>
    );
}

export function Panel({ title, icon: Icon, action, children, className = '' }) {
    return (
        <section className={`panel p-5 ${className}`}>
            {(title || action) && (
                <header className="mb-4 flex items-center justify-between gap-3">
                    <h3 className="flex items-center gap-2 text-sm font-semibold text-zinc-100">
                        {Icon && <Icon size={16} className="text-emerald-400" />}
                        {title}
                    </h3>
                    {action}
                </header>
            )}
            {children}
        </section>
    );
}

export function Field({ label, value, mono = true, danger = false }) {
    const empty = value == null || value === '';
    return (
        <div className="min-w-0">
            <p className="label mb-1">{label}</p>
            <p className={`break-words text-sm ${mono ? 'font-mono' : ''} ${empty ? 'text-zinc-600' : danger ? 'text-rose-300' : 'text-zinc-100'}`}>
                {empty ? 'Not recorded' : value}
            </p>
        </div>
    );
}

export function Empty({ icon: Icon, title, children }) {
    return (
        <div className="flex flex-col items-center gap-2 px-6 py-10 text-center">
            {Icon && <Icon size={28} className="text-zinc-600" />}
            <p className="text-sm font-medium text-zinc-200">{title}</p>
            {children && <p className="max-w-md text-sm text-zinc-500">{children}</p>}
        </div>
    );
}

export function Spinner({ label }) {
    return (
        <span className="inline-flex items-center gap-2 text-sm text-zinc-400">
            <Loader2 size={16} className="animate-spin" />
            {label}
        </span>
    );
}

export function ErrorNote({ children }) {
    if (!children) return null;
    return <p className="rounded-lg border border-rose-500/40 bg-rose-500/10 px-3 py-2 text-sm text-rose-200">{children}</p>;
}
