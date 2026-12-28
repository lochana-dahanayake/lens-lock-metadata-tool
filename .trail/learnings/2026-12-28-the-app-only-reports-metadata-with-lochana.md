---
title: "The app only reports metadata, with no AI guessing or web search, and works around Android removing the location"
author: Lochana
date: 2026-12-28
branch: feature/metadata-only-focus
cost: { minutes: 4, tokens: 46405 }
id: l-3f6c7c3e
scope: repo
status: active
replaces: l-7bdd1b20
src: agent
touches:
  - README.md
  - frontend/package-lock.json
  - frontend/package.json
  - frontend/src/App.jsx
  - frontend/src/api.js
  - frontend/src/components/MapDisplay.jsx
  - frontend/src/components/Panels.jsx
  - frontend/src/components/Report.jsx
  - frontend/src/viewable.js
  - frontend/tailwind.config.js
---

## Decided
- The app only reports what the file itself contains. AI vision (`AiInsightService`, the "AI vision" tab) was removed and reverse image search was turned down, both by the project owner, because guessing what or where a picture shows is not what this app is for. AI prompts stored inside a file are still reported by `HiddenDataScanner`, because those are metadata.
- On Android the file input in `frontend/src/App.jsx` also accepts `application/octet-stream`, because Chrome opens the photo picker for image-only inputs and that picker blanks the GPS position.
- A modification date is never shown as the date taken (`dates` in `AnalysisService.java`), because it only says when the file was last saved.
## Tried and ruled out
- Asking Android for the location from the web page: only a native app can pass `EXTRA_REQUEST_LOCATION_METADATA_ACCESS` to the picker.
## Watch out
- The Android workaround is not documented by Chromium, so check it on a real phone after browser updates. `locationRemoved` in the report tells when it stopped working.
- Decoding a RAW file with ImageIO returns its tiny thumbnail, so `SanitizeService` refuses RAW and the frontend sends the full-size preview.
