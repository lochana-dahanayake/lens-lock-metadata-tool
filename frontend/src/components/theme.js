/** Three colours everywhere: red for high risk, yellow for some, green for none. */
export const SEVERITY = {
    CRITICAL: { name: 'Critical', text: 'text-alarm', dot: 'bg-[#ef4f47]' },
    HIGH: { name: 'High', text: 'text-alarm', dot: 'bg-[#ef4f47]' },
    MEDIUM: { name: 'Medium', text: 'text-caution', dot: 'bg-[#f2c230]' },
    LOW: { name: 'Low', text: 'text-caution', dot: 'bg-[#f2c230]' },
    INFO: { name: 'Info', text: 'text-mute', dot: 'bg-mute' },
    CLEAN: { name: 'Clean', text: 'text-clean', dot: 'bg-[#46b96c]' },
};

export const formatSize = (bytes) => {
    if (bytes == null) return 'Unknown size';
    if (bytes < 1024) return `${bytes} B`;
    if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`;
    return `${(bytes / 1024 / 1024).toFixed(2)} MB`;
};

/** "2008-10-22 16:28:39" -> "22 October 2008, 16:28". Anything else is returned unchanged. */
export const formatDate = (raw) => {
    const m = /^(\d{4})-(\d{2})-(\d{2})(?: (\d{2}:\d{2}))?/.exec(raw || '');
    if (!m) return raw;
    const day = new Date(Number(m[1]), Number(m[2]) - 1, Number(m[3]))
        .toLocaleDateString('en-GB', { day: 'numeric', month: 'long', year: 'numeric' });
    return m[4] ? `${day}, ${m[4]}` : day;
};
