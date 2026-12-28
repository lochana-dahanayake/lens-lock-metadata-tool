import { Loader2 } from 'lucide-react';
import { SEVERITY } from './theme';

export function Badge({ level, children }) {
    const s = SEVERITY[level] || SEVERITY.INFO;
    return <span className={`shrink-0 text-sm font-semibold ${s.text}`}>{children ?? s.name}</span>;
}

export function RiskScale({ score, level }) {
    const s = SEVERITY[level] || SEVERITY.INFO;
    return (
        <div>
            <p className={`text-[15px] font-semibold ${s.text}`}>
                {level === 'CLEAN' ? 'Clean' : `${s.name} risk, ${score} out of 100`}
            </p>
            <div className="mt-1.5 h-2 w-full max-w-xs bg-line" aria-hidden="true">
                <div className={`h-full ${s.bar}`} style={{ width: `${score}%` }} />
            </div>
        </div>
    );
}

export function Panel({ title, action, children, className = '' }) {
    return (
        <section className={`min-w-0 ${className}`}>
            {(title || action) && (
                <header className="mb-3 flex items-baseline justify-between gap-3">
                    <h3 className="text-lg font-bold">{title}</h3>
                    {action}
                </header>
            )}
            {children}
        </section>
    );
}

export function Field({ label, value, danger = false }) {
    const empty = value == null || value === '';
    return (
        <div className="min-w-0">
            <p className="label">{label}</p>
            <p className={`break-words ${empty ? 'text-mute' : danger ? 'font-semibold text-alarm' : 'font-semibold text-ink'}`}>
                {empty ? 'Not recorded' : value}
            </p>
        </div>
    );
}

export function Empty({ title, children }) {
    return (
        <div className="max-w-xl py-4">
            <p className="text-lg font-bold">{title}</p>
            {children && <p className="mt-1 leading-relaxed text-soft">{children}</p>}
        </div>
    );
}

export function Spinner({ label }) {
    return (
        <span className="inline-flex items-center gap-2">
            <Loader2 size={16} className="animate-spin" />
            {label}
        </span>
    );
}

export function ErrorNote({ children }) {
    if (!children) return null;
    return <p role="alert" className="border-l-4 border-alarm bg-alarm/10 px-3 py-2 text-alarm">{children}</p>;
}
