import axios from 'axios';

const http = axios.create({ baseURL: '/api' });

const form = (file, extra = {}) => {
    const data = new FormData();
    data.append('image', file, file.name);
    Object.entries(extra).forEach(([k, v]) => data.append(k, String(v)));
    return data;
};

/** Turns any failed request into a sentence worth showing. */
export async function describeError(err) {
    const data = err?.response?.data;
    if (data instanceof Blob) {
        try {
            return JSON.parse(await data.text()).error;
        } catch {
            /* not JSON */
        }
    }
    if (data?.error) return data.error;
    if (!err?.response) return 'Cannot reach the Lens-Lock server. Start the Spring Boot app on port 8080 and try again.';
    return `The server returned an error (${err.response.status}).`;
}

export const getCapabilities = () => http.get('/capabilities').then((r) => r.data);

export const analyze = (file) => http.post('/images/analyze', form(file)).then((r) => r.data);

export const errorLevels = (file) =>
    http.post('/images/ela', form(file), { responseType: 'blob' }).then((r) => URL.createObjectURL(r.data));

export const serverPreview = (file) =>
    http.post('/images/preview', form(file), { responseType: 'blob' }).then((r) => r.data);

export const insight = (file) => http.post('/images/insight', form(file)).then((r) => r.data);

export async function sanitize(file, options) {
    const res = await http.post('/images/sanitize', form(file, options), { responseType: 'blob' });
    const disposition = res.headers['content-disposition'] || '';
    const name = /filename\*=UTF-8''([^;]+)/.exec(disposition)?.[1];
    const removed = (res.headers['x-lenslock-removed'] || '').split(' | ').filter(Boolean);
    return {
        blob: res.data,
        name: name ? decodeURIComponent(name) : `clean_${file.name}`,
        lossless: res.headers['x-lenslock-lossless'] === 'true',
        removed,
    };
}

export function download(blob, name) {
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = name;
    document.body.appendChild(a);
    a.click();
    a.remove();
    setTimeout(() => URL.revokeObjectURL(url), 2000);
}

// ---- public lookups used to show what coordinates give away -------------------------------

export async function reverseGeocode(lat, lon) {
    try {
        const { data } = await axios.get('https://nominatim.openstreetmap.org/reverse', {
            params: { format: 'jsonv2', lat, lon, zoom: 18, addressdetails: 1, 'accept-language': 'en' },
        });
        if (data?.display_name) {
            const a = data.address || {};
            return {
                address: data.display_name,
                place: [a.city || a.town || a.village || a.suburb || a.county, a.country].filter(Boolean).join(', '),
            };
        }
    } catch {
        /* fall through to the second provider */
    }
    const { data } = await axios.get('https://api.bigdatacloud.net/data/reverse-geocode-client', {
        params: { latitude: lat, longitude: lon, localityLanguage: 'en' },
    });
    const place = [data.city || data.locality, data.countryName].filter(Boolean).join(', ');
    return { address: place, place };
}

const WEATHER = {
    0: 'Clear sky', 1: 'Mainly clear', 2: 'Partly cloudy', 3: 'Overcast', 45: 'Fog', 48: 'Fog',
    51: 'Light drizzle', 53: 'Drizzle', 55: 'Heavy drizzle', 61: 'Light rain', 63: 'Rain', 65: 'Heavy rain',
    71: 'Light snow', 73: 'Snow', 75: 'Heavy snow', 80: 'Rain showers', 81: 'Rain showers', 82: 'Violent showers',
    95: 'Thunderstorm', 96: 'Thunderstorm with hail', 99: 'Thunderstorm with hail',
};

/** Historical weather at the place and hour the photo was taken ("YYYY-MM-DD HH:mm:ss" local time). */
export async function weatherAt(lat, lon, takenAt) {
    const match = /^(\d{4}-\d{2}-\d{2}) (\d{2})/.exec(takenAt || '');
    if (!match || Number(match[1].slice(0, 4)) < 1940) return null;
    const { data } = await axios.get('https://archive-api.open-meteo.com/v1/archive', {
        params: {
            latitude: lat, longitude: lon, start_date: match[1], end_date: match[1],
            hourly: 'temperature_2m,weather_code', timezone: 'auto',
        },
    });
    const hour = Number(match[2]);
    const temp = data?.hourly?.temperature_2m?.[hour];
    if (temp == null) return null;
    return { temperature: Math.round(temp), conditions: WEATHER[data.hourly.weather_code[hour]] || 'Unknown' };
}
