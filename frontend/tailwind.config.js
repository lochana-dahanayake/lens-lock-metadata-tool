/** @type {import('tailwindcss').Config} */
export default {
    content: [
        "./index.html",
        "./src/**/*.{js,ts,jsx,tsx}",
    ],
    theme: {
        extend: {
            fontFamily: {
                // Tells 0 from O and 1 from l, which matters for serial numbers and coordinates.
                sans: ['"Atkinson Hyperlegible Next Variable"', 'system-ui', 'sans-serif'],
            },
            // Values live in index.css, because prints stay white while everything around them is dark.
            colors: Object.fromEntries(
                ['page', 'paper', 'tray', 'line', 'ink', 'soft', 'mute', 'accent', 'alarm', 'high', 'caution', 'clean']
                    .map((name) => [name, `rgb(var(--${name}) / <alpha-value>)`]),
            ),
        },
    },
    plugins: [],
}
