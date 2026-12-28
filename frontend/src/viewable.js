import { serverPreview } from './api';

/** Formats every browser shows and the server can clean or send to AI vision as they are. */
const NATIVE = new Set(['JPEG', 'PNG', 'WEBP', 'GIF', 'BMP']);

export const needsConversion = (format) => !NATIVE.has(format);

/** Makes a JPEG of a photo the browser or the server cannot handle directly. Null when it cannot be done. */
export async function toJpeg(file, format) {
    try {
        if (format === 'HEIC') {
            // Large decoder, so it is only fetched when an iPhone photo turns up.
            const { heicTo } = await import('heic-to');
            return await heicTo({ blob: file, type: 'image/jpeg', quality: 0.92 });
        }
        if (format === 'AVIF') return await drawToJpeg(file);
        return await serverPreview(file);
    } catch {
        return null;
    }
}

async function drawToJpeg(file) {
    const bitmap = await createImageBitmap(file);
    const canvas = document.createElement('canvas');
    canvas.width = bitmap.width;
    canvas.height = bitmap.height;
    canvas.getContext('2d').drawImage(bitmap, 0, 0);
    bitmap.close();
    return new Promise((resolve) => canvas.toBlob(resolve, 'image/jpeg', 0.92));
}

/** What to send for cleaning and AI vision: the converted JPEG when there is one, otherwise the upload. */
export const workingFile = (item) => (item.view?.blob
    ? new File([item.view.blob], `${item.file.name.replace(/\.[^.]+$/, '')}.jpg`, { type: 'image/jpeg' })
    : item.file);

/** TIFF is cleaned from the original; other converted formats can only be cleaned as a JPEG. */
export const cleanSource = (item) => (item.report.file.format === 'TIFF' ? item.file : workingFile(item));

export const displayUrl = (item) => item.view?.url ?? item.url;

/** 'android', 'ios' or null. Phones remove the location while handing a photo to a website. */
export const phone = /android/i.test(navigator.userAgent) ? 'android' : /iphone|ipad|ipod/i.test(navigator.userAgent) ? 'ios' : null;
