/** @type {import('tailwindcss').Config} */
export default {
    content: [
        "./index.html",
        "./src/**/*.{js,ts,jsx,tsx}",
    ],
    theme: {
        extend: {
            fontFamily: {
                sans: ['"Inter Variable"', 'system-ui', 'sans-serif'],
                mono: ['"JetBrains Mono Variable"', 'ui-monospace', 'monospace'],
            },
            colors: {
                ink: { 950: '#07090a', 900: '#0d1112', 850: '#12171a', 800: '#181f22', 700: '#232c30', 600: '#33403f' },
            },
            keyframes: {
                rise: { from: { opacity: 0, transform: 'translateY(6px)' }, to: { opacity: 1, transform: 'none' } },
                scan: { '0%': { transform: 'translateY(-100%)' }, '100%': { transform: 'translateY(400%)' } },
            },
            animation: {
                rise: 'rise .35s ease-out both',
                scan: 'scan 1.6s ease-in-out infinite',
            },
        },
    },
    plugins: [],
}
