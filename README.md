# BPI Inspections

Android app for building and pest inspections (AS 4349.1 - 2007, AS 4349.3 - 2010, AS 4349.0 - 2007), built for a Samsung Galaxy S26 Ultra.

## Install or update on your phone

1. On the phone, open this repository's **Releases** page (github.com/greg1708-gh/bpi-app/releases).
2. Tap the newest `BPI-Inspections-1.0.N.apk` to download it.
3. Open the download and tap **Install**. The first time, Android asks you to allow installs from your browser or Files app: allow it once.

Each new version installs over the old one and keeps your jobs, clients, photos and comment library.

## How it's built

Every push to `main` runs the **Build app** workflow (GitHub Actions). It builds the APK, signs it with the fixed key in `keystore/`, and publishes it as a release. Keep that key: a differently signed version can't install over the old one.

## Stage 1 (this version)

- Clients & contacts, with call / text / email
- Jobs list with Directions (Google Maps) and Start
- New inspection: purpose, scope (AS 4349.0 for structural/special purpose), client & agent from contacts, date, start/finish, duration, double-booking warning, add to Google Calendar
- Property details (12 fields) & areas, with per-job area reorder
- Area checklists with OK / Minor / Major / Safety / N/I, and not-inspected reasons
- Interior rooms you can add or remove
- Findings with full-size photos saved to the Gallery (Pictures › Inspections › address date), classification, location, comment, QBCC-licensed trades
- Comment library (113 starting comments) you can search, insert, edit, add to and delete
- Jump to: areas, rooms and findings
- Settings: business details, default durations, travel buffer, default area order

## Stage 2

- Report PDF: cover with logo and business details, property details, summary with counts and inspector's summary, findings by area with photos and trade recommendations, items with no significant defects, trades to consult, limitations and areas not inspected, T&Cs, sign-off, "Page n of N"
- Report screen: unfinished-items check, section on/off, Preview PDF
- Check before sending: recipients (client + agent CC with permission), editable subject/message, standard attachments, extra files from phone or Google Drive, opens Outlook / Gmail / chooser
- Google Drive backup through the Drive app after sending
- Built-in camera locked to lens / aspect / resolution from Settings (default ultra-wide 0.6x, 3:4, 12M), several shots in a row
- Photo mark-up: arrow, circle, pen, text, colours, undo; saves a marked copy, original kept
- Settings: ABN, phone, email, logo, email app, camera, photo size, T&Cs (two versioned sets), standard attachments
- Bookings record the T&Cs version the client accepted

## Code

Kotlin + Jetpack Compose, Room database (`app/src/main/java/au/bpi/inspect`). The starting comment library is `app/src/main/assets/library.json`.
