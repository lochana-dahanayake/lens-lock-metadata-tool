# Lens-Lock

**Live: https://lens-lock.onrender.com** (free hosting, so the first visit can take a minute to wake up)

Image privacy forensics. Drop a photo in and Lens-Lock shows everything the file gives away, infers what it can when the metadata has been removed, and hands back a clean copy with the pixels untouched.

## What it does

**Reads everything in the file.** Every EXIF, maker-note, XMP, IPTC and ICC tag, grouped and searchable. The report pulls out what matters: GPS position (with altitude, camera direction and accuracy), device and lens, serial numbers, owner names, software, and a timeline built from every timestamp in the file.

**Works out where a file has been when the metadata is gone.** Metadata stripped by WhatsApp, Facebook or Instagram cannot be recovered. What survives is still informative:

- filename conventions (`IMG-20240115-WA0012.jpg` is WhatsApp and leaks the date; `FB_IMG_<epoch>` is Facebook; Pixel, Samsung, Telegram, Signal and screenshot patterns are recognised too)
- the `FBMD` tracking tag Meta writes into images it serves
- estimated JPEG quality and progressive encoding
- platform resize caps and screen resolutions

**Finds what viewers never show.**

- the EXIF preview thumbnail, flagged when it no longer matches the picture (a crop or redaction that left the original behind)
- secondary images stored after the main one (depth maps, gain maps, full-size previews)
- motion / live photo video hidden inside a still
- archives or unidentified bytes appended after the end of the image
- JPEG comments and PNG text chunks
- AI generation prompts (AUTOMATIC1111, ComfyUI, InvokeAI, NovelAI) and Content Credentials (C2PA)

**Rates the risk** with a green, yellow or red dot and a list of findings, each explained in plain language.

**Cleans losslessly.** JPEG, PNG and WebP are rewritten at the container level: metadata segments are cut out and the compressed image data is copied byte-for-byte, so there is no re-encoding and no quality loss. You can keep the orientation flag (so portrait photos stay upright) and the colour profile. The cleaned file is then run back through the full analysis to show what is left. TIFF, GIF and BMP are re-encoded as PNG. HEIC, AVIF and RAW photos are saved as a high-quality JPEG without metadata.

**Reads phone and camera formats.** JPEG, PNG, WebP, HEIC, AVIF, TIFF, GIF, BMP, PSD and RAW files (DNG, CR2, CR3, NEF, ARW, RAF, RW2, ORF and more). JPEG XL, JPEG 2000, CRW, MRW and X3F need ExifTool.

**Error level analysis** highlights regions that were edited after the last save.

**Shows what coordinates make possible.** When GPS is present, the location tab resolves the street address and looks up the historical weather at that place and hour.

## Optional engine

Detected at startup and shown in the header.

| Engine | What it adds | How to enable |
| --- | --- | --- |
| ExifTool | Deeper vendor maker-note decoding (shutter counts, internal serials, lens IDs) | On Windows run `powershell -ExecutionPolicy Bypass -File scripts/get-exiftool.ps1`, which downloads the official build into `tools/exiftool`. Elsewhere install it on `PATH`, or set `lenslock.exiftool.path` in `application.properties`. |

## Running it

Requirements: Java 17+ and Node 20+.

```bash
# backend, http://localhost:8080
./mvnw spring-boot:run

# frontend, http://localhost:5173
cd frontend
npm install
npm run dev
```

Open http://localhost:5173. The dev server proxies `/api` to the backend.

```bash
./mvnw test          # backend tests
cd frontend && npm run lint && npm run build
```

The backend tests include an accuracy check: 49 real camera files in `src/test/resources/samples` are compared with
the values ExifTool reports for them, with and without ExifTool installed. The build fails when accuracy drops.

## Hosting

The `Dockerfile` builds one container with the web page, the backend and ExifTool, for any host that runs Docker.

```bash
docker build -t lens-lock .
docker run -p 8080:8080 lens-lock     # http://localhost:8080
```

| Setting | In the container | What it does |
| --- | --- | --- |
| `PORT` | 8080 | Port to listen on. Most hosts set it themselves. |
| `LENSLOCK_MAX_UPLOAD_MB` | 40 | Largest photo |
| `LENSLOCK_MAX_PARALLEL` | 2 | Photos processed at the same time |
| `LENSLOCK_REQUESTS_PER_MINUTE` | 120 | Requests per visitor, 0 for no limit |

Give it at least 1 GB of memory. With less it still runs, but the edit check is limited to smaller photos.

## API

| Method | Path | Returns |
| --- | --- | --- |
| `GET` | `/api/capabilities` | Whether ExifTool is active |
| `POST` | `/api/images/analyze` | The full report as JSON |
| `POST` | `/api/images/sanitize` | The cleaned file. Form fields `keepOrientation`, `keepColorProfile` (both default `true`). Headers `X-LensLock-Lossless` and `X-LensLock-Removed` describe what happened. |
| `POST` | `/api/images/preview` | An upright JPEG of files browsers cannot show, such as RAW and TIFF |
| `POST` | `/api/images/ela` | Error level map as PNG |

All `POST` endpoints take a multipart field named `image`, up to 100 MB (see Hosting to change it).

## How it is built

- **Backend:** Spring Boot 4, Java 17. `metadata-extractor` for tag parsing, TwelveMonkeys ImageIO for WebP and CMYK JPEG decoding. The JPEG, PNG and WebP container parsing, hidden-data scan and lossless rewriting are in `com.lenslock.forensics` and `com.lenslock.service`.
- **Frontend:** React 19, Vite, Tailwind CSS, Leaflet.
- Files are processed in memory and never written to disk, except for a temporary file while ExifTool runs.

## Credits

The example photo on the first page (`frontend/public/example-aurora.jpg`) is by NASA, taken from the International Space Station. Its metadata is original.

## Privacy notes

- When a photo has GPS data, the location tab sends those coordinates to Esri and OpenStreetMap (map tiles and address) and Open-Meteo (weather).
- Android blanks the GPS position of photos picked from Photos or Gallery. On Android the upload button therefore opens the file chooser: pick the photo with Files (Internal storage › DCIM › Camera) to keep the location. On iPhone, check that Location is on under Options in the photo picker.
- Sharing a photo as a file or "document" in chat apps keeps all of its metadata. Sending it as a normal photo usually strips it.
- A clean file can still show where it was taken. A street sign in frame is not metadata.
