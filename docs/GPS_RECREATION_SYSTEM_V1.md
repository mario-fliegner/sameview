# GPS_RECREATION_SYSTEM_V1.md

## Purpose

This document is the single authoritative specification for GPS and location-related functionality in SameView.

All GPS architecture, UX decisions, permission strategy, data model, lifecycle rules, and product boundaries are defined here.

No other document should contain GPS implementation detail. Cross-references from other documents point here. The GPS architecture must not be fragmented across multiple specification files.

---

# 1. Recreation Philosophy

## The Two-Phase Model

Recreation in SameView is a two-phase process. GPS is relevant only in Phase 1.

**Phase 1 — Location** (GPS-assisted):
The user moves to approximately where the reference photo was taken. GPS provides a distance and bearing indicator. This phase ends when the user is close enough to begin visual alignment.

**Phase 2 — Alignment** (visual, manual):
The user aligns the live camera preview with the reference overlay. Camera angle, framing, zoom level, perspective height, and timing are entirely the photographer's decisions. GPS plays no role in Phase 2. A perfect GPS match does not guarantee a correct recreation. A slightly imperfect GPS match with excellent visual alignment is a successful recreation.

## Core Statement

> GPS finds the place. The human finds the image.

## GPS is Assistive, Not Authoritative

GPS provides one piece of contextual information: approximate distance and bearing to the original capture location.

GPS does not:
- determine whether framing or alignment is correct
- indicate when the photo is "ready" to take
- replace camera angle, zoom, or perspective judgment
- guide the photographer beyond approximate location

The capture button is always available regardless of GPS state. GPS never approves, blocks, or suggests readiness.

---

# 2. Architectural Constraints (Non-Negotiable)

These constraints protect the deterministic compare architecture defined in `COMPARE_SESSION_RENDERING_V1.md`.

**GPS must never affect Compare rendering.**
`ReferenceRenderer.render()` must not receive GPS data. GPS coordinates have no role in rendering geometry.

**GPS must never affect overlay geometry.**
`overlayScale`, `overlayOffsetX`, `overlayOffsetY`, `referenceImageDisplayMode`, and viewport dimensions are frozen at capture time by `CaptureSessionSnapshot` based on user interaction only. GPS data cannot influence these values.

**GPS must never trigger automatic alignment.**
No auto-centering, auto-clamping, or auto-scaling of the overlay based on GPS data is permitted.

**GPS data is architecturally separate from rendering state.**
`GpsSnapshot` is optional metadata attached to a session. It does not participate in the rendering pipeline. Compare rendering remains deterministic and geometry-based regardless of GPS data presence or absence.

**GPS is read-only for UI guidance.**
GPS drives only the distance/bearing indicator on CameraScreen. It does not modify any rendering state.

**GPS is write-once for session metadata.**
At capture time, the GPS fix is frozen and written to EXIF and `metadata.json`. After session save, GPS data in that session is immutable. No subsequent GPS update can alter saved session data.

---

# 3. Feature Boundaries

## What GPS does in SameView

- Reads GPS coordinates from the EXIF of the reference image (passive file metadata read; no device location access and no location permission involved — see §4 "Device Location vs. Image Location Metadata")
- Receives continuous foreground device location updates while all four GPS activation conditions hold (§9)
- Shows a minimalist distance and bearing indicator on CameraScreen when reference GPS data is available
- Freezes a fresh GPS fix at the capture trigger into an immutable `GpsSnapshot` (§6)
- Writes GPS coordinates to the EXIF of the MediaStore gallery image and `capture.jpg` (and therefore to the byte copy `capture-original.jpg` unless metadata removal is enabled; §5)
- Writes structured GPS fields to `metadata.json`

## Continuous Foreground Location Updates

Continuous foreground location updates are used for recreation guidance and capture-time geotagging. No location history or movement profiles are recorded. No background location access or automatic transmission of location data.

The latest fix is held in memory only and discarded when updates stop. A device location is persisted only as the capture-time `GpsSnapshot` of an accepted capture (§6). Location data leaves the device only inside files the user exports or shares themselves (gallery photo, session backup); explicitly approved online features never transmit it (§11).

## What GPS explicitly does NOT do

- No map display of any kind
- No route calculation or step-by-step navigation guidance
- No address, place-name, or neighborhood display
- No location history, no movement profiles, no recording of the continuous foreground updates
- No automatic overlay alignment or geometry correction
- No AR overlay based on GPS coordinates or orientation
- No geofencing or location-triggered behavior
- No multi-point location management
- No background location tracking
- No location sharing functionality
- No cloud storage of location data
- No influence on Compare rendering or overlay geometry

---

# 4. Permission Architecture

## Required Permissions

Declared in the manifest and requested together in one runtime request (`SettingsScreen` `permissionLauncher.launch()`): `ACCESS_FINE_LOCATION`, `ACCESS_COARSE_LOCATION`, `ACCESS_MEDIA_LOCATION`.

**Why FINE and not COARSE:**
Android documents approximate location (`ACCESS_COARSE_LOCATION` without `ACCESS_FINE_LOCATION`) as an estimate "accurate to within about 3 square kilometers (about 1.2 square miles)". This describes the area of the coarse estimate, not a radius or a guaranteed maximum positioning error; it is in any case far too coarse for recreation guidance, where meaningful proximity is within 5–20 m and every coarse fix would exceed the 100 m neutral threshold (§7). For precise location, Android states the estimate "is usually within about 50 meters (160 feet) and is sometimes as accurate as within a few meters (10 feet) or better". `ACCESS_FINE_LOCATION` therefore does not guarantee any particular fix accuracy; the actual accuracy depends on provider, environment, and hardware (§8 "Real-World Accuracy Expectations"). Source: <https://developer.android.com/develop/sensors-and-location/location/permissions> (checked 2026-12-14).

**Android 12+ platform requirement — COARSE companion request:**
Android documents that on Android 12 (API 31) or higher users can choose to grant only approximate location even when an app requests `ACCESS_FINE_LOCATION`, and that apps should not request `ACCESS_FINE_LOCATION` by itself but together with `ACCESS_COARSE_LOCATION` in a single runtime request (requesting FINE alone may be ignored on some Android 12 releases). The system dialog then offers "Precise" and "Approximate". Source: <https://developer.android.com/develop/sensors-and-location/location/permissions/runtime> (checked 2026-12-14).

`ACCESS_COARSE_LOCATION` is therefore declared in the manifest and included in the runtime request for this reason only. SameView does not use approximate location for any purpose. If the user selects "Approximate", only `ACCESS_COARSE_LOCATION` is granted, `ACCESS_FINE_LOCATION` is not granted, the permission result is treated as not granted, and Recreation Guidance remains OFF.

**`ACCESS_MEDIA_LOCATION`:**
Added in API 29 (Android 10); protection level `dangerous` (runtime permission). Android describes it as allowing an application "to access any geographic locations persisted in the user's shared collection". It does not grant access to the device location. SameView needs it so that the Photo Picker / MediaStore can return the reference image with its GPS EXIF unredacted (`MediaStore.setRequireOriginal()` for `media` authority URIs). Source: <https://developer.android.com/reference/android/Manifest.permission#ACCESS_MEDIA_LOCATION>.

**Actual permission checks (unchanged behavior, documented 2026-12-14):**

- Settings (`LocationPermissionChecker`, `SettingsModule`): granted only when **both** `ACCESS_FINE_LOCATION` and `ACCESS_MEDIA_LOCATION` are granted. The runtime result is treated as granted only when both are granted. The same check drives the "permission missing" hint for a stored ON value without a current grant (e.g. after a device restore).
- CameraScreen (`CameraViewModel.locationPermissionChecker`): checks `ACCESS_FINE_LOCATION` only, live, for the GPS activation conditions (§9) and before every provider-cache access (§6). `LocationManager` requires only FINE; if `ACCESS_MEDIA_LOCATION` is missing, the Photo Picker returns the reference with GPS redacted, the reference has no extracted GPS, and GPS does not start (§9 condition 4).

## Device Location vs. Image Location Metadata

Two different kinds of location data are involved and must not be confused:

- **Current device location** — obtained from `LocationManager` while the GPS activation conditions hold (§9). Requires `ACCESS_FINE_LOCATION`; used for guidance and capture-time geotagging only.
- **Existing location metadata in a selected reference image** — GPS EXIF already present in the image file. Reading it is a passive file metadata read, independent of the Recreation Guidance setting and of `ACCESS_FINE_LOCATION`. It requires no device location access.

**Photo Picker redaction and SAF fallback:** Android may redact location metadata from images returned by the Photo Picker / MediaStore unless `ACCESS_MEDIA_LOCATION` is granted and the original is requested. When Recreation Guidance is ON and the picked image has no readable GPS EXIF, a one-shot dialog offers re-selecting the original via SAF (`ACTION_OPEN_DOCUMENT`); the SAF result never re-triggers the dialog (Smart SAF Fallback, `CLAUDE_PROJECT_INSTRUCTION.md` PERMISSIONS, `IMPLEMENTATION_NOTES.md`).

**Why LocationManager, not FusedLocationProviderClient:**
At the time this decision was made, SameView had no INTERNET permission and no Google Play Services dependency. `LocationManager` with `GPS_PROVIDER` and `NETWORK_PROVIDER` (provider selection: §9 "Provider Selection") is fully sufficient for GPS Recreation and remains the correct choice regardless of SameView's separately approved Hosted Comparison network capability (see `CLAUDE_PROJECT_INSTRUCTION.md`, "Addendum (2026-08-19 – Hosted Comparison Network Capability)"): GPS Recreation itself requires no network access and no Play Services dependency, and must not begin using any future app-level INTERNET permission. This keeps GPS Recreation offline-first with no external service dependency and no Play Services requirement.

## Lazy Permission Strategy

Location permission must never be requested on app start or when no GPS feature action has been taken.

Permission is requested when the user first enables "Recreation guidance" in Settings. This is the appropriate contextual trigger — the user has just made an explicit decision to activate GPS features.

**Request flow:**
1. User taps "Recreation guidance" toggle → ON
2. Pre-rationale dialog is shown before the system permission dialog (`settings_recreation_guidance_rationale_message`; three paragraphs, EN shown; DE equivalent in `values-de/strings.xml`):
   *"SameView uses your location to show the distance and direction to where the reference photo was taken.*
   *If a GPS location is available when taking a photo, it is also saved in the photo and its associated comparison.*
   *Your location data is processed locally. Photos and backups you share yourself may contain this data."*
   The dialog discloses both uses of precise location: live guidance and automatic geotagging of captures (see §5). It is shown only while location permission is not yet granted; the persistent Settings description (§10) carries the same disclosure for users who already granted permission (Issue #9, 2026-12-04).
3. System permission dialog follows (on Android 12+: "Precise location" vs "Approximate location" choice is shown)
4. On permanent denial or "Approximate location only" selection: feature is silently unavailable; a brief non-modal explanation in the Settings entry communicates that precise location access is required. (Implementation note, 2026-12-14: the denied hint is shown only when `shouldShowRequestPermissionRationale(ACCESS_FINE_LOCATION)` returns false; whether it appears after a first approximate-only choice is to be verified on a device in Issue #14.)

**Why lazy permission matters:**
Requesting location on first launch triggers Play Store policy scrutiny, creates user mistrust ("why does a camera app need GPS already?"), and risks permanent denial before the user understands the feature.

## Foreground-Only Requirement

`BACKGROUND_LOCATION` permission must never be declared in the manifest or requested. GPS is active exclusively while CameraScreen is visible and in the foreground.

## Google Play Minimum Scope Location (status 2026-12-14)

Google Play's Minimum Scope Location policy (foreground location access and the location button) applies to SameView because it requests `ACCESS_FINE_LOCATION`: <https://support.google.com/googleplay/android-developer/answer/17033915>

- **Compliance deadline:** January 27, 2027.
- **Location permission declaration:** tracked in issue #8; not yet submitted. Declaration categories and Play Console answers are decided there, not in this document.
- **Android location button:** evaluation tracked in issue #15, to be completed before SameView targets API level 37. Whether the location button is suitable for SameView's use case (continuous foreground updates while CameraScreen is visible, plus capture-time geotagging) is not decided here; it must be evaluated against the actual use case and the target SDK.

This document describes the location behavior the declaration, the privacy policy and the Data Safety answers rely on; they must stay consistent with it.

## Graceful Degradation Without Permission

If permission is denied or not yet granted:
- No GPS indicator appears on CameraScreen
- No error or warning is shown on CameraScreen
- Session saves do not include GPS data
- The app behaves identically to GPS-disabled state

---

# 5. Data Model

## GPS in EXIF

Standard EXIF GPS tags written to applicable files:

- `GPSLatitude` + `GPSLatitudeRef`
- `GPSLongitude` + `GPSLongitudeRef`
- `GPSAltitude` + `GPSAltitudeRef` (when altitude data is available)

`GPSDateStamp`, `GPSTimeStamp`, and `GPSProcessingMethod` are written when the corresponding data is available:

- `GPSDateStamp`: written when `fixTimestampMs != null`; UTC date in `YYYY:MM:DD` format
- `GPSTimeStamp`: written when `fixTimestampMs != null`; UTC time as `HH/1,MM/1,SS/1` rational format
- `GPSProcessingMethod`: written as `GPS` when provider is `"gps"`, as `NETWORK` when provider is `"network"`; omitted otherwise

## GPS per Session File

Four different origins of location data must be distinguished:

- **Explicitly written device GPS** — the capture-time `GpsSnapshot` (§6), written by SameView via `GpsExifWriter`.
- **Explicitly written reference GPS** — coordinates extracted from the reference image EXIF and re-written by SameView via `GpsExifWriter`.
- **Original source EXIF** — metadata contained in a byte copy of a file, unchanged.
- **Structured session metadata** — JSON fields in `metadata.json`, written from in-memory data, not from file EXIF.

"Capture-time geotagging" below means: Recreation Guidance ON, all four GPS activation conditions (§9) held, and a fresh fix was frozen at the trigger of an accepted capture (§6). Otherwise `gpsSnapshot` is null.

| File | Kind | Location data |
| --- | --- | --- |
| MediaStore gallery image (`Pictures/SameView`) | New JPEG from the CameraX bitmap | Device GPS EXIF written via `GpsExifWriter.writeGpsToUri()` after the JPEG is saved, only with capture-time geotagging. Fail-soft. Standard camera-app behavior. Not affected by the originals metadata removal setting. |
| `capture.jpg` | Re-encoded compare file | Device GPS EXIF written via `GpsExifWriter.writeGpsToFile()`, only with capture-time geotagging. Fail-soft. Not affected by the originals metadata removal setting. |
| `capture-original.jpg` | Byte copy of the committed gallery image | Setting OFF (default): contains whatever the gallery image contains, i.e. the device GPS EXIF when the capture was geotagged. Setting ON: written without EXIF/GPS/XMP (`SESSION_ORIGINALS_PRIVACY_V1.md`). |
| `reference.jpg` | Rendered compare reference | Never receives GPS. It is a derived rendering product representing frozen overlay geometry; writing GPS here would misrepresent the file's origin. |
| `reference-original.jpg` | Re-encoded, EXIF-oriented bitmap of the reference (not a byte copy; source EXIF is not carried over) | Reference GPS EXIF re-written from the extracted `ReferenceImageMetadata` coordinates (latitude, longitude, altitude when present) only when Recreation Guidance was ON at capture and the reference had extracted GPS coordinates. Otherwise no GPS. Not affected by the originals metadata removal setting. |
| `reference-source-original.<ext>` | Byte copy of the selected source file (setting OFF) | Setting OFF (default): original source EXIF unchanged, including any GPS — independent of Recreation Guidance. Setting ON: re-encoded without metadata where possible; for formats that cannot be decoded the file is stored as-is with `originals.referenceSourcePreservation = "not_possible"`, so source metadata including GPS may remain (`SESSION_ORIGINALS_PRIVACY_V1.md`). |
| `branding-handle.png` (optional) | Normalized logo asset | Metadata-clean: no EXIF, GPS, XMP, IPTC (`SETTINGS_UX_V1.md`, Branding). Listed in `files.brandingHandle` only when branding was applied. |
| `metadata.json` | Structured session metadata | `captureLocation` only with capture-time geotagging; `referenceLocation` only when Recreation Guidance was ON at capture and the reference had extracted GPS coordinates. Not affected by the originals metadata removal setting. |

The originals metadata removal setting therefore does **not** remove location data from every session file: it affects only `capture-original.jpg` and `reference-source-original.<ext>`.

## metadata.json GPS Fields (introduced in schema v3)

The GPS fields were introduced in schema version 3 and are unchanged in all later versions. The current schema version written by `SessionStorage` is **6**; the complete current schema is defined in `SESSION_METADATA_V1.md` (§6.7) and `SESSION_BRANDING_V1.md` (§9). The example below is the historical v3 format, shown only to illustrate the GPS fields; it is not the current file layout.

GPS fields are optional. Missing fields are valid state. Parsers must not fail on absent GPS data. The schema remains forward-compatible — unknown fields are ignored.

```json
{
  "version": 3,
  "referenceFile": "reference.jpg",
  "referenceOriginalFile": "reference-original.jpg",
  "captureFile": "capture.jpg",
  "overlayScale": 1.0,
  "overlayOffsetX": 0.0,
  "overlayOffsetY": 0.0,
  "referenceImageDisplayMode": "COMPARE_WITH_PREVIEW",
  "viewportWidth": 1080,
  "viewportHeight": 1920,
  "captureLocation": {
    "latitude": 48.123456,
    "longitude": 11.654321,
    "altitude": 520.0,
    "accuracyMeters": 8.5,
    "provider": "gps",
    "fixTimestampMs": 1748000000000
  },
  "referenceLocation": {
    "latitude": 48.123450,
    "longitude": 11.654320,
    "source": "exif"
  }
}
```

`captureLocation` is present when GPS was active and a fresh fix (see §6 "Location Freshness Contract") was available at the capture trigger.

`referenceLocation` is present when Recreation Guidance was ON at capture and the reference image contained GPS EXIF data that was successfully extracted. It may additionally contain an optional `altitude` (not shown in the example).

`fixTimestampMs` is the timestamp of the GPS fix itself (`Location.getTime()`), not the device capture time.

## Absence of GPS Data in Reference Images is the Expected Normal State

A significant portion of real-world reference images will have no GPS EXIF data:

- Images from WhatsApp, Instagram, and other social platforms typically have EXIF stripped entirely
- Screenshots contain no EXIF
- Scanned physical photos contain no EXIF
- Photos taken without location permission, or with location disabled, contain no GPS EXIF
- Web downloads often have EXIF removed by the hosting service

The absence of `referenceLocation` in `metadata.json` is not an error condition. No part of the app treats missing reference GPS data as a failure state.

---

# 6. GPS Snapshot at Capture Time

## Freeze Principle

At the moment the user triggers capture, the current GPS fix is frozen into an immutable `GpsSnapshot`. This is analogous to how `CaptureSessionSnapshot` freezes overlay geometry — both represent the exact state at the shutter moment.

The freeze happens in `CameraViewModel.tryStartCapture()`, the actual capture trigger, and only for an accepted capture. The frozen snapshot travels immutably with the capture's `CaptureToken` to the save pipeline (`onPhotoCaptured`), so CameraX processing delays, newer GPS updates, or GPS lifecycle changes (e.g. the screen pausing) during processing cannot alter it. Token ids are never reused; a rejected, interrupted, or failed capture never passes its snapshot to another capture. If Recreation Guidance is switched OFF between the trigger and the save, the snapshot is dropped (no GPS written), as before.

Only a fresh fix is frozen. If no fresh fix is available at the trigger, `gpsSnapshot` is null and the capture is saved without GPS EXIF and without `captureLocation`.

A snapshot can exist only while GPS is active, i.e. while all four GPS activation conditions (§9) hold — Recreation Guidance ON, `ACCESS_FINE_LOCATION` granted, CameraScreen visible, and a reference image with successfully extracted GPS coordinates. A photo taken with Recreation Guidance ON but without such a reference (or without a fresh fix at the trigger) is never geotagged. Enabling the Settings toggle alone does not cause every photo to receive GPS metadata.

## Location Freshness Contract

(Issue #11, 2026-12-04.) A device location fix is used — for guidance display and for capture-time geotagging alike — only while it is fresh:

- **Time base:** the monotonic `Location.getElapsedRealtimeNanos()`, compared with `SystemClock.elapsedRealtimeNanos()`. Wall-clock `Location.getTime()` is never used for freshness because it is not monotonic (system clock changes would corrupt it). `getTime()` remains the source of `fixTimestampMs` and the EXIF GPS date/time.
- **Maximum age: 30 seconds.** A fix is fresh when `0 ≤ age ≤ 30 s`; exactly 30 s is fresh, 30 s + 1 ns is stale. The 30 s limit is a SameView product decision (Issue #11). It is informed by the AOSP implementation's notion of a "current" location (`MAX_CURRENT_LOCATION_AGE_MS` in AOSP `LocationProviderManager`) and covers several 8 s update intervals; it is not a universal Android API contract and not a Google Play requirement.
- **Invalid timestamps:** a fix with `elapsedRealtimeNanos ≤ 0`, or one in the future relative to the clock (e.g. from before a reboot), is never fresh. Each provider's candidate is validated individually, so an invalid or stale candidate never hides a valid one from the other provider.
- **Initial value:** a `getLastKnownLocation()` fix is used as the starting value only if it is fresh (newer of the fresh GPS/NETWORK fixes).
- **Live updates:** an update is accepted only if it is fresh and strictly newer than the current fix; an older fix never replaces a newer valid one. Callbacks arriving after GPS deactivation are ignored.
- **Cache-based refresh:** with the 3 m minimum update distance, a stationary device may receive no callbacks for minutes although the provider keeps producing fixes; Android still updates the provider-wide last-known location (verified on a Samsung S23, Android 17, 2026-12-04). When the current fix expires, SameView reads the provider caches (read only; no additional fixes are ever requested): a fresh fix from the same provider is preferred, otherwise a fresh fix from the other provider is used. The same refresh is applied at the capture trigger when the current fix is stale.
- **Neutral without a fresh fix:** if no fresh fix is available after expiry, the current fix is discarded and the guidance chip returns to the neutral state (§8 "Fix Lost").
- **Recovery:** while no fresh fix is available, the caches are re-checked at the existing update interval (8 s), so guidance recovers even when the minimum update distance suppresses the next callback.
- **Scope of cache access:** expiry and recovery checks run only while GPS is active; before any cache access, the four activation conditions (§9) are re-evaluated, including a live permission check. If a condition no longer holds, GPS is deactivated instead. A single expiry/recovery job exists at a time; it is cancelled on deactivation, work from an earlier activation is discarded, and it never runs with zero delay.
- **Unchanged:** accuracy rules (§7 Proximity Color Model, §8), the update parameters (§9), the activation conditions, permissions, and privacy boundaries. Freshness is independent of accuracy; no accuracy restriction applies to geotagging.

## Why Freezing is Necessary

GPS coordinates are not static. Between the capture trigger and the completion of the async session save pipeline, the user may move, a new GPS update may arrive, or accuracy may change. The session must record the location at the moment of capture, not the location when the save completes.

## GpsSnapshot Structure

```
GpsSnapshot (optional, null when GPS is unavailable or disabled):
  latitude: Double
  longitude: Double
  altitude: Double?        // null when not available from the fix
  accuracyMeters: Float?   // null when not reported by the location provider
  provider: String?        // "gps" or "network" (the only providers SameView requests or reads, §9); null if not set
  fixTimestampMs: Long?    // Location.getTime(); null when getTime() returns 0
```

## Position Within CaptureSessionSnapshot

`GpsSnapshot` is an optional field on `CaptureSessionSnapshot`, separate from the rendering-relevant fields (overlayScale, offsets, displayMode, viewport). The rendering pipeline ignores `GpsSnapshot` entirely. The session save pipeline reads it only for EXIF writing and `metadata.json` construction.

## Immutability After Save

Once written to `metadata.json` and EXIF, GPS data for a session is immutable. No subsequent GPS update, lifecycle event, or app restart may alter saved session GPS data.

---

# 7. Recreation Guidance UI

## Element Description

A small, minimalist chip element on CameraScreen. When active and informative, it contains:

- Distance to the reference location
- Color accent reflecting proximity status
- A directional bearing arrow (only when Live direction arrow is ON and bearing is available — see Bearing Model below)

## Bearing Model

### Default (Live direction arrow OFF): distance-only

When Live direction arrow is OFF, no bearing arrow is shown. The chip displays distance and proximity color only. This is the honest default: distance tells the user approximately how far away the reference location is; the direction is left to the user's judgment.

The North-up bearing arrow from the original V1 implementation has been removed from the default experience. It required users to mentally translate "the arrow points East on screen" into "I need to walk East" — a non-obvious step identified as a usability gap. Distance-only is cleaner and less misleading.

### Live direction arrow ON: device-relative bearing arrow

When Live direction arrow is ON, a device-relative bearing arrow is shown in the chip, pointing toward the reference location relative to the direction the device camera is facing. Two independent update sources feed it: the GPS-derived geographic bearing (updated with GPS fixes, like the distance) and the sensor-derived device heading (updated with rotation-vector sensor events, see "Sensor-driven arrow updates" below). The arrow is computed as:

```text
displayBearing = (geographicBearing − deviceHeading + 360°) % 360°
```

Where:

- `geographicBearing`: the Haversine bearing from the current GPS fix to the reference location (0° = North, 90° = East)
- `deviceHeading`: the azimuth derived from `TYPE_ROTATION_VECTOR` (fused accelerometer, magnetometer, and gyroscope), remapped for display orientation via `SensorManager.remapCoordinateSystem()`

Arrow meaning: 0° = the device camera is pointing toward the reference location; 90° = the target is 90° to the right of the current camera direction.

### Sensor dependency and fallback

`TYPE_ROTATION_VECTOR` requires magnetometer hardware. On devices where `getDefaultSensor(TYPE_ROTATION_VECTOR)` returns null, the arrow is not shown even when Live direction arrow is ON. The chip falls back to distance-only display (same appearance as Live direction arrow OFF). No error is shown to the user.

Magnetometer quality varies across the Android device ecosystem and is affected by environmental interference (metal structures, vehicles, power infrastructure). The Live direction arrow setting description communicates this limitation to the user.

### Sensor-driven arrow updates (current implementation, documented 2026-12-14)

The device heading comes from `CompassProvider` (`TYPE_ROTATION_VECTOR`, registered with `SENSOR_DELAY_UI`). Every sensor event passes a low-pass filter with shortest-path interpolation (smoothing factor 0.15, `CameraViewModel`) and then redraws the arrow with the last GPS-derived geographic bearing. The arrow therefore follows device rotation between GPS updates; it is not limited to the GPS update interval. The stability rules in "UI Update Behavior and Stability Rules" below were written for GPS-derived values; how they apply to the sensor-driven arrow is an open product question (see the deviations listed there).

### Future: sensor accuracy feedback

When `onAccuracyChanged()` reports `SENSOR_STATUS_UNRELIABLE`, suppressing the arrow until accuracy recovers is a valid future enhancement. This requires an explicit product decision before implementation.

## Bearing Display Suppression at Close Range

When Live direction arrow is ON but distance falls below approximately 15–20m, the bearing arrow is suppressed. Only the distance value and Green proximity status are shown.

**Reason:** At very small distances, GPS position noise of ±3–10m causes large bearing angle changes — a 5m position error at 8m distance can shift the bearing by 30–45°. Showing an unstable bearing arrow at close range creates confusion. At close range, the relevant feedback is proximity confirmation (green status), not direction.

When Live direction arrow is OFF, no arrow is shown at any distance.

## Distance Display

- Distances ≥ 1000m: "X.Xkm" (one decimal place)
- Distances < 1000m: whole meters, e.g. "47m"
- No sub-meter precision under any circumstances
- Distance values are derived from the current GPS fix and are subject to GPS accuracy limitations

## Proximity Color Model

**Green** ("Close"):
`distance ≤ max(20m, 2 × accuracyMeters)`

Rationale: When GPS accuracy is ±10m, a distance reading of 15m is within measurement uncertainty. Green communicates honest proximity, not false precision. The threshold scales with accuracy to avoid misleading green when GPS is imprecise.

**Orange** ("Getting closer"):
`distance > 20m` and `distance ≤ 100m`, and `accuracyMeters ≤ 50m`

**Red** ("Far away"):
`distance > 100m`, and `accuracyMeters ≤ 100m`

**Neutral** (no color, inactive presentation):
`accuracyMeters > 100m`, or no GPS fix available, or no fresh fix available (older than 30 s; see §6 "Location Freshness Contract")

**Undefined band (open, Issue #22):** the rules above do not cover `50m < accuracyMeters ≤ 100m` combined with `max(20m, 2 × accuracyMeters) < distance ≤ 100m`. The current implementation (`GuidanceComputer.computeProximityColor()`) returns a neutral color for this case while the chip stays in the informative state, so the distance is shown without a color accent. This presentation is not a specified state; the intended behavior requires a product decision.

**Missing accuracy (open, Issue #22):** the rules assume every fix reports an accuracy. The current implementation passes `Location.getAccuracy()` without checking `hasAccuracy()`; a fix without accuracy would be evaluated as 0 m. Fixes delivered by the Android GPS/NETWORK providers are expected to always carry an accuracy, so this is a latent gap rather than an observed defect. The intended handling (proposal: neutral) requires a product decision. The capture snapshot already stores a missing accuracy as null (§6).

## UI Update Behavior and Stability Rules

The guidance chip must not update more frequently than the GPS update interval (8–10 seconds; implemented provider request interval: 8 s, §9). Updates driven by GPS position noise — which can produce bearing and distance changes even when the user is stationary — must not cause visible UI oscillation.

**Minimum update thresholds:**
Small changes below the following thresholds are ignored for display purposes to prevent unnecessary UI updates:
- Distance: changes smaller than ~2–3m do not trigger a display update
- Bearing: changes smaller than ~5° do not trigger an arrow redraw

**Color status hysteresis:**
Color status transitions (e.g., Orange → Green) require at least two consecutive GPS updates confirming the new status before the color changes. This prevents flickering when the user is near a threshold boundary.

**Transition behavior:**
State transitions (neutral → informative, informative → neutral, color changes) use a short smooth fade rather than an abrupt switch. This prevents jarring visual changes and maintains the calm quality of the indicator.

**No continuous animations:**
The element is visually static between GPS updates. No pulsing, no spinning, no animated elements when waiting for a fix. The neutral state uses a static presentation.

**Verified implementation deviations (open, Issue #22; documented 2026-12-14):**
The rules above remain the normative product intent. The current implementation deviates from them as follows; none of these is changed by this document, and each requires a product decision before any implementation change:

- **Aggregate update frequency:** both providers are requested with an 8 s interval each (§9), and the freshness job can additionally refresh from the provider caches (§6). The chip can therefore update more often than once per 8 s. No aggregate rate limit is implemented.
- **Mixed-provider quality selection:** a fresh, strictly newer NETWORK fix replaces a more accurate GPS fix (§9 "Provider Selection"). Whether this causes visible distance jumps has not yet been observed; device observation is part of Issue #14. Color hysteresis keeps the stable color when raw colors alternate.
- **Distance threshold:** implemented as 2 m (`DISTANCE_UPDATE_THRESHOLD_M`). It suppresses small noise but not jumps between GPS and NETWORK positions.
- **Bearing threshold:** the 5° threshold (`BEARING_UPDATE_THRESHOLD_DEG`) compares the new geographic bearing with the previous state's bearing, which already holds the device-relative display value. It is therefore effectively inactive; a code comment in `CameraViewModel.recomputeGuidanceState()` records this as an accepted trade-off, but no product decision records it. With Live direction arrow ON, arrow stability is provided by the sensor smoothing described in §7 "Sensor-driven arrow updates", not by the 5° rule.

## Chip Position

The guidance chip is positioned in the top area of CameraScreen, separate from and not occupying the Top-Left Hint Zone (which is reserved for Overlay Coverage Warning and Format Mismatch Hint per `CAMERA_WORKFLOW_UX_V1.md` section 12). Exact positioning is finalized during implementation. The chip must not overlap with or displace existing UI elements.

## Visual Calm

The chip communicates information without demanding attention. No pulsing arrows, no blinking elements, no animated countdowns, no navigation-style prompts. The visual language is informational and bystander, not directive. The chip is the quietest element on the screen.

---

# 8. GPS States

## State: Recreation Guidance is OFF

No GPS-related element appears anywhere in the app. CameraScreen is identical to the GPS-free experience. No GPS chip, no empty placeholder, no GPS icon in a disabled state.

## State: Recreation Guidance is ON — Reference Image Has No GPS Data

No GPS guidance chip appears on CameraScreen. No warning, no empty placeholder, no icon with a strikethrough. The absence of reference GPS data is treated silently.

Optional quiet detail: a "Location: Not available" text entry may appear in the Reference image info section within the Reference menu (accessible by tapping the Reference button). This is discoverable metadata detail for interested users, not a persistent screen-level notification.

## State: Recreation Guidance is ON — Reference GPS Exists — No Current Device Fix

The guidance chip is visible in a neutral/inactive presentation: GPS indicator icon only, no bearing arrow, no distance value, no proximity color. This indicates the GPS feature is active and waiting for a fix. No error message. No "GPS signal lost" text.

## State: Recreation Guidance is ON — Fix Exists — Accuracy Poor (> 100m)

The guidance chip remains in neutral/inactive presentation. No distance value is displayed. No accuracy number is shown to the user. The chip communicates "active but not yet precise enough" without technical language. The threshold is the explicit neutral rule in §7 (`accuracyMeters > 100m`, `GuidanceComputer.NEUTRAL_ACCURACY_THRESHOLD_M`).

## State: Recreation Guidance is ON — Fix Good (≤ 100m accuracy)

Full guidance chip: bearing arrow (suppressed when distance < 15–20m) + distance value + proximity color per §7. This is the informative state. For the band without a defined color (`50m < accuracyMeters ≤ 100m`), see §7 "Undefined band".

## State: Fix Lost (entered building, tunnel, or signal blocked)

The chip transitions back to neutral/inactive presentation. No alert or "GPS lost" text. Silent transition using the defined fade behavior. If the user returns to GPS coverage, the chip transitions back to the informative state when a new qualifying fix arrives.

"Fix lost" is determined by freshness, not by missing callbacks (§6 "Location Freshness Contract"): the chip becomes neutral once the current fix is older than 30 s and neither provider cache holds a fresh fix. A fresh fix delivered through the provider cache (without a callback) restores the informative state within one update interval.

## What Is Never Shown

- "GPS weak" or "GPS signal lost" banners or persistent messages
- Accuracy values (meters) presented directly to the user
- Signal strength indicators (bars, dashes)
- Technical provider information ("Using GPS" / "Using Network")
- Aggressive error states or flashing warning indicators
- Accuracy circles or uncertainty radii

## Real-World Accuracy Expectations

Recreation Guidance is designed for outdoor use. In outdoor conditions with clear sky visibility, GPS typically provides 3–15m accuracy, which is appropriate for locating a reference shooting position.

Accuracy degrades predictably in certain environments: indoors, in dense urban canyons, near large metal structures, in tunnels, under heavy tree canopy, or inside vehicles. In these situations the chip remains in neutral/inactive presentation — reflecting the actual uncertainty of the fix rather than displaying a misleading distance value.

This behavior is by design. Degraded GPS accuracy is a property of the environment and the underlying hardware, not an app failure. The neutral state is the honest state.

---

# 9. Lifecycle and Battery Rules

## GPS Active Conditions

GPS location updates are requested only when all of the following are simultaneously true:

1. CameraScreen is currently visible and composed
2. Recreation Guidance setting is ON
3. Location permission is granted
4. The loaded reference image contains GPS EXIF data that was successfully extracted

If any condition is false, no GPS updates are requested. This avoids battery drain when the feature can provide no guidance value.

## GPS Deactivation Conditions

GPS updates stop when any of the following occurs:

- CameraScreen leaves composition (dispose/onDestroy)
- CameraScreen moves to background (onPause/onStop)
- The reference image is removed or replaced with an image that has no GPS data
- Recreation Guidance setting is switched OFF
- Location permission is revoked

Additional safety net (Issue #13): when `CameraViewModel` is cleared while GPS is still active, `onCleared()` performs the same deactivation as above (listener removal, freshness job cancellation, activation generation invalidation). This path is defensive and independent of the CameraScreen lifecycle; under the current navigation the screen lifecycle already stops GPS before the ViewModel can be cleared.

## Update Parameters

- Requested per provider (`LocationProvider.MIN_INTERVAL_MS` / `MIN_DISTANCE_M`): minimum time interval 8000 ms and minimum distance 3 m, for `GPS_PROVIDER` and for `NETWORK_PROVIDER` each (updates only when the user has meaningfully moved). The original design range was 8–10 s / 3–5 m; the implemented values are 8 s / 3 m.
- These are provider request parameters, not the aggregate guidance update frequency: with two providers plus the cache-based freshness refresh (§6), guidance can update more often than once per 8 s (see §7 "Verified implementation deviations").
- Initial value: `LocationManager.getLastKnownLocation()` is used as an immediate starting value before the first live update arrives, only if that fix is fresh (§6 "Location Freshness Contract")

## Provider Selection (current implementation, documented 2026-12-14)

- Both `GPS_PROVIDER` and `NETWORK_PROVIDER` are requested with the same parameters. There is no "GPS primary / NETWORK fallback" logic.
- **Live updates:** a fix from either provider replaces the current fix if it is fresh and strictly newer (monotonic timestamp, §6). Accuracy and provider are not compared.
- **Initial value:** the newest valid fresh fix of the two provider caches.
- **Expiry refresh and capture-trigger refresh:** a fresh cached fix from the same provider as the expired fix is preferred, otherwise a fresh cached fix from the other provider.
- The fix used for guidance is also the fix frozen for capture-time geotagging (§6); no accuracy restriction applies to geotagging.

This accuracy-independent replacement strategy is the verified current behavior, not a confirmed final product decision. Provider quality selection (e.g. whether a NETWORK fix may replace a fresh, more accurate GPS fix for guidance and/or geotagging) is an unresolved design question tracked in Issue #22.

## No Background Location

`BACKGROUND_LOCATION` permission is never declared in the manifest and never requested. There is no location activity outside of an active, visible CameraScreen session.

---

# 10. Settings Architecture

## Settings: Recreation guidance and Live direction arrow

The GPS Recreation System is controlled by two settings.

### Recreation guidance (main toggle)

**Label:** Show reference location

**Description shown to user** (`settings_recreation_guidance_description`, displayed directly below the switch in the same style as the Live direction arrow description; always visible, independent of toggle state and permission status): Shows the distance to where the reference photo was taken. When available, GPS data is also saved in the photo and comparison when taking a picture. (Issue #9, 2026-12-04)

**Default:** OFF

**When OFF:**

- No active device location updates; location permission is not used
- No capture-time geotagging: no GPS EXIF written to the gallery image, `capture.jpg` or (therefore) `capture-original.jpg`, and no reference GPS written to `reference-original.jpg`
- No `captureLocation` and no `referenceLocation` in `metadata.json`
- No guidance chip on CameraScreen
- No Smart SAF Fallback dialog
- Live direction arrow sub-toggle is shown but disabled

Not affected by the toggle:

- Existing location metadata in a selected reference image is still read passively as part of the reference image metadata (§4 "Device Location vs. Image Location Metadata").
- `reference-source-original.<ext>` keeps the source file's metadata, including any GPS, unless the originals metadata removal setting is ON and removal is possible for the format (§5).
- Disabling the toggle does not remove location data from existing sessions or from existing source files.

**When ON:**

- GPS activates when all four activation conditions are met (see section 9), including a reference image with successfully extracted GPS coordinates
- An accepted capture receives GPS EXIF and `captureLocation` only while GPS is active and a fresh fix is available at the capture trigger (§6). Photos taken without a GPS-tagged reference, or without a fresh fix, are not geotagged.
- `referenceLocation` and the reference GPS in `reference-original.jpg` are written when the reference has extracted GPS coordinates (§5)
- Guidance chip is available on CameraScreen when reference GPS exists and current fix is available
- Live direction arrow sub-toggle becomes active

### Live direction arrow (sub-toggle)

**Label:** Live direction arrow

**Description shown to user** (`settings_live_direction_arrow_description`): Uses device sensors to show an approximate direction to the reference location. Accuracy depends on your device and surroundings. Always stay aware of your surroundings.

**Default:** OFF

**Enabled only when:** Recreation guidance is ON

**Storage behavior:** Live direction arrow is stored independently in DataStore. When Recreation guidance is switched OFF, the Live direction arrow value is preserved. Re-enabling Recreation guidance restores the previously stored value without resetting it.

**Scope:** The Live direction arrow setting affects only chip presentation and sensor-assisted orientation. It does not influence GPS capture, EXIF writing, metadata.json contents, or location collection behavior. These remain exclusively controlled by Recreation guidance.

**When OFF (and Recreation guidance ON):**

- Chip shows distance and proximity color only; no bearing arrow is shown
- No device sensors (magnetometer, gyroscope, accelerometer) are used

**When ON (and Recreation guidance ON):**

- Chip shows a device-relative bearing arrow + distance + proximity color
- Arrow is suppressed below the bearing suppression distance (≈ 15–20 m)
- Arrow is suppressed when `TYPE_ROTATION_VECTOR` sensor is unavailable on the device
- Device sensors are active while all of the following are true: CameraScreen is active, Recreation guidance is ON, Live direction arrow is ON, reference image has GPS data, location permission is granted

### Chip behavior summary

| Recreation guidance | Live direction arrow | Chip content |
| --- | --- | --- |
| OFF | any | No chip (Hidden state) |
| ON | OFF | Distance + proximity color |
| ON | ON, dist ≥ 15–20m | Bearing arrow + distance + proximity color |
| ON | ON, dist < 15–20m | Distance + proximity color (arrow suppressed) |
| ON | ON, no sensor | Distance + proximity color (arrow unavailable) |

### Why GPS capture and display are not separated

GPS capture (writing location data to EXIF and `metadata.json`) and guidance display are intentionally controlled by a single toggle (Recreation guidance). Two separate settings for "Save GPS" and "Show guidance" would create logical states with no useful purpose in SameView:

- Saving GPS without guidance: location accumulates in files the user never benefits from in the app
- Showing guidance without saving GPS: the session has no location metadata for future re-use

Live direction arrow is not a third dimension of this separation. It controls only whether the chip uses device sensors to show a direction indicator. It does not affect whether GPS data is collected, saved, or used for proximity calculation.

## Settings Placement

Settings → GPS Guidance category (Category 4 as reserved in `SETTINGS_UX_V1.md`).

## What Is Deliberately Not a Setting

- GPS accuracy threshold — too technical, hidden in color model logic
- GPS update interval — too technical, defined in implementation
- Distance unit (m vs ft) — system locale is sufficient
- Sensor smoothing parameters — too technical, defined in implementation
- Sensor accuracy feedback (magnetometer calibration warning) — reserved for future explicit product decision

---

# 11. Privacy Rules

GPS Recreation is entirely local and offline. The following rules govern GPS Recreation specifically and are unaffected by SameView's separately approved Hosted Comparison network capability — see "Hosted Comparison exception" below.

- No GPS data is transmitted over any network by GPS Recreation. GPS Recreation itself requires no INTERNET permission and makes no network calls.
- Continuous foreground location updates are used for recreation guidance and capture-time geotagging. No location history or movement profiles are recorded. No background location access or automatic transmission of location data (§3 "Continuous Foreground Location Updates").
- No location history is stored. Only the GPS fix at the moment of capture is persisted in that session's files.
- Location data leaves the device only through user-initiated actions outside the GPS Recreation System: the gallery photo handled by other apps, or a session backup ZIP written to a user-chosen destination (`SESSION_BACKUP_EXPORT_V1.md`). App-generated exports (share images, comparison videos) and DeinWackelbild transfer images contain no GPS metadata.
- Session data (including `metadata.json` with GPS fields) is excluded from Android Auto Backup and device transfer via existing `backup_rules.xml` and `data_extraction_rules.xml` exclusions covering the `sessions/` directory.
- The "Recreation guidance" toggle gives the user complete control over whether the GPS chip is ever used.
- Reading GPS EXIF from a reference image is a passive file metadata read that requires no location permission.
- EXIF GPS in saved photos reflects only the capture location at the exact moment of shutter press: only a fix that is fresh at the capture trigger (at most 30 s old, §6) is written; otherwise no GPS is written.

## Approved online features — status (2026-12-14)

| Feature | Status | Location data |
| --- | --- | --- |
| Hosted Comparison | Approved architectural exception (`CLAUDE_PROJECT_INSTRUCTION.md`, 2026-08-19 addendum); **not implemented**. | Requirements for a future implementation: see "Hosted Comparison exception" below. |
| DeinWackelbild V1 order flow | Approved (2026-08-28 addendum); **implemented** on `main` and user-reachable since Block 11 (2026-09-04); part of the upcoming release 1.1, **not part of the published production version 1.0**. | See "DeinWackelbild V1" below. |

Statements about one feature must not be read as implementation claims for the other.

## DeinWackelbild V1

- The order transfer contains two freshly prepared JPEGs and minimal technical order values; no `captureLocation`, `referenceLocation` or other session metadata is sent.
- Image sources (`WackelbildPrintRenderer`): the HQ capture side is decoded from `capture-original.jpg` and the HQ reference side from `reference-original.jpg`; the frozen-pair fallback decodes `capture.jpg` and `reference.jpg`. These local sources may contain GPS EXIF (§5).
- Every transfer image is a fresh `Bitmap.compress()` JPEG with no EXIF write; source metadata including GPS is therefore not carried over. The absence of GPS and other EXIF/device tags in both outputs and the unchanged session files are verified by instrumentation tests (`IMPLEMENTATION_NOTES.md`, DeinWackelbild Block 5).
- The GPS Recreation System does not initiate, participate in, or supply data for this transfer, and GPS Recreation itself uses no INTERNET permission.

## Hosted Comparison exception

SameView as a whole may now contain an explicitly approved Hosted Comparison network capability — see `CLAUDE_PROJECT_INSTRUCTION.md`, "Addendum (2026-08-19 – Hosted Comparison Network Capability)". This is a narrow, separately approved exception that does not change any rule above and does not weaken the GPS Recreation System itself:

- The GPS Recreation System itself does not supply or upload its location state. Live GPS guidance data is never transmitted as part of Hosted Comparison. Stored GPS recreation/reference coordinates (`captureLocation`, `referenceLocation` in `metadata.json`) are not transmitted as Hosted metadata.
- For Hosted publication, Android may prepare privacy-safe temporary copies of the Comparison images (`capture.jpg`, `reference.jpg`). Embedded image metadata, including GPS EXIF, is removed from those temporary copies before network transfer, and the Hosted service independently processes/sanitizes the uploaded image again. This preprocessing is unrelated to, and is not performed by, the GPS Recreation System.
- The fact that an original local `capture.jpg` may contain embedded GPS EXIF before that privacy preprocessing must not be confused with the GPS Recreation feature intentionally uploading location data — GPS Recreation does not initiate, participate in, or supply data for any network transfer.
- Any future app-level INTERNET permission exists solely because of separately approved online features such as Hosted Comparison. GPS Recreation must not begin using that permission for any purpose. This document does not imply `AndroidManifest.xml` has already been changed; the permission is not yet declared. *(Status note, added 2026-09-21: the last sentence reflected the state when this subsection was written, alongside the 2026-08-19 Hosted Comparison addendum. `android.permission.INTERNET` has since been declared for the separate approved DeinWackelbild V1 order flow only. GPS Recreation itself still requires and uses no INTERNET permission, and this does not change GPS Recreation's privacy/offline contract.)*

---

# 12. Explicit Forbidden Behaviors

The following must never be implemented by the GPS Recreation System, regardless of future feature requests to this system:

- No map view, map tile rendering, or map-adjacent visualization
- No route calculation or step-by-step navigation
- No address, neighborhood, or place-name resolution (forward or reverse geocoding)
- No location history logging, no movement profiles, no recording or persistence of the continuous foreground location updates (only the capture-time `GpsSnapshot` is persisted, §6)
- No automatic transmission of location data
- No geofencing or proximity-based triggers beyond the guidance chip
- No background location access or `BACKGROUND_LOCATION` permission
- No automatic overlay adjustment based on GPS data
- No GPS influence on `ReferenceRenderer.render()`
- No GPS influence on rendering-relevant fields of `CaptureSessionSnapshot`
- No sharing or upload of GPS Recreation's live or stored location data, of any kind, by the GPS Recreation System itself
- No cloud storage of GPS Recreation location data
- No AR overlay, camera-plane orientation, or scene anchoring based on GPS
- No multi-point location management or "saved spots" system
- No "you've been here before" pattern recognition
- No Bluetooth or WiFi location scanning beyond standard Android `LocationManager`
- No modification of saved session GPS data after session save is complete

These rules govern the GPS Recreation System and its own location data. They do not prohibit the separately approved Hosted Comparison feature's privacy-sanitized image upload (see §11 "Hosted Comparison exception"; not implemented) or the implemented DeinWackelbild V1 transfer of metadata-free images (see §11 "DeinWackelbild V1"), neither of which involves the GPS Recreation System supplying, sharing, or uploading location data.

---

# 13. Future Compatibility Notes

The current architecture preserves compatibility for future work without requiring changes to the Compare rendering pipeline:

- Re-alignment workflows using `referenceLocation` from `metadata.json` to locate the original shooting position
- Export workflows that embed `captureLocation` GPS data — the V1 session backup export is the first implementation of this. Every session backup contains all files declared in the session's `files` block plus `metadata.json`, byte-for-byte; all location data present in them is included unchanged: `captureLocation` and `referenceLocation`, and GPS EXIF in `capture.jpg`, `capture-original.jpg`, `reference-original.jpg` and `reference-source-original.<ext>` where present (§5). See `SESSION_BACKUP_EXPORT_V1.md` for the complete specification.
- Optional local-only grouping of sessions by approximate capture location within the Compare Library
- Optional per-session accuracy display showing the distance between capture location and reference location, using locally stored metadata only

These directions are all additive to the current architecture.

---

# 14. Relationship to Other Specifications

| Document | Relationship to GPS |
|---|---|
| `COMPARE_SESSION_RENDERING_V1.md` | Defines the rendering pipeline. GPS must never enter it. `GpsSnapshot` is not a rendering input. |
| `CAMERA_WORKFLOW_UX_V1.md` | Defines CameraScreen layout and hint zones. GPS chip placement must not conflict with the Top-Left Hint Zone (section 12). |
| `SETTINGS_UX_V1.md` | Reserves Settings Category 4 for GPS Guidance. The single "Recreation guidance" toggle is defined in this document. |
| `CLAUDE_PROJECT_INSTRUCTION.md` | Defines the allowed permission set, including `ACCESS_FINE_LOCATION`, `ACCESS_COARSE_LOCATION` and `ACCESS_MEDIA_LOCATION` (§4). |
| `IMPLEMENTATION_NOTES.md` | Tracks implementation state. GPS Recreation Blocks 1–8 (Reference EXIF extraction, Settings, Permission flow, LocationProvider, Guidance computation, Guidance Chip UI, Smart SAF Fallback, Capture GPS Freeze + EXIF Writing, additional EXIF tags and test hardening) are implemented, plus the location freshness contract (Issue #11) and the ViewModel cleanup safety net (Issue #13). |
| `SESSION_ORIGINALS_PRIVACY_V1.md` | Defines the originals metadata removal setting; it affects only `capture-original.jpg` and `reference-source-original.<ext>` (§5). |
| `SESSION_BACKUP_EXPORT_V1.md` | Defines the full-fidelity session backup, including all location data present in session files (§13). |
