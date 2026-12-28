---
title: The app reports what is in the file and does not search the web for similar photos
author: Lochana
date: 2026-12-28
branch: forensics-rewrite
cost: { minutes: 25, tokens: 315394 }
id: l-7bdd1b20
scope: repo
status: active
src: agent
touches:
  - README.md
  - frontend/eslint.config.js
  - frontend/index.html
  - frontend/package-lock.json
  - frontend/package.json
  - frontend/public/favicon.svg
  - frontend/src/App.jsx
---

## Decided
- Lens-Lock shows what the file itself contains. Reverse image search was turned down by the project owner, because it only helps when the same picture is already online and that is a different kind of app.
- When metadata is gone the report says so and how to get the original (`MissingNote` in `frontend/src/components/Report.jsx`). AI vision stays an optional button, because its answers are estimates, not metadata.
- A modification date is never shown as the date taken (`dates` in `src/main/java/com/lenslock/service/AnalysisService.java`), because it only says when the file was last saved.
## Watch out
- Cleaning a RAW file by decoding it with ImageIO returns the tiny thumbnail, so `SanitizeService` refuses RAW and the frontend sends the full-size preview instead.
