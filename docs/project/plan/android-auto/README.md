# HOPA Drive — Android Auto plan

Status: **slices 1–9 prototyped; live calendar, location and OSM POIs
implemented and rendered in the DHU.** Started 2026-12-06. The phone-side
gateway, shared/multiplayer features and Play car-app review remain open.

HOPA Drive is the Android Auto surface for HOPA. It is deliberately **not** a
port of the phone agent: Android Auto is template-based, voice-first and
driver-distraction constrained. It cannot read other apps, tap them, draw a
floating overlay or run an accessibility service.

The product is a **parking / charging / trip companion** that keeps the real
agent on the phone and puts only safe, glanceable handoffs on the car screen.

## 1. Product thesis

- The car screen answers one question at a time: *what is useful right now?*
- The phone keeps the model, policy, approvals and complex actions.
- The car gets a template, a voice action and a **handoff** for anything that
  needs a keyboard, a browser, a payment or a long decision.
- No cross-app UI automation in the car. Ever.

The first shippable surface is **POI**: parking and charging near the next
calendar event, with a route and a list.

## 2. Hard constraints

- Android Auto category: **`androidx.car.app.category.POI`** (parking/charging
  are deprecated aliases in Car App Library 1.3+).
- `CarAppService` + `Session` + `Screen` templates only.
- No `AccessibilityService`, no `TYPE_ACCESSIBILITY_OVERLAY`, no floating icon.
- No reading notifications or other apps' screens.
- No payments or checkout on the car screen; hand off to the phone.
- Google Assistant / App Actions for voice; no custom wake word.
- The car UI must be one-glance, large-target, high-contrast and usable at a
  stop; animations are minimal.

## 3. Slices

Each slice is an independently reviewable PR. Approximate commit counts are
for the first implementation pass, not a promise.

| # | Slice | Commits | Ships |
|---|---|---:|---|
| 1 | Car module walking skeleton | 2–3 | `:feature:car`, `CarAppService`, session, first `ListTemplate`, manifest category, build proof |
| 2 | Template shell and brand | 2 | Header, loading/empty/error, large-touch list, dark/auto theme, HOPA mark |
| 3 | Car gateway contract | 3 | Versioned phone↔car interface, fake implementation, intent router |
| 4 | Trip context | 2–3 | Next meeting, destination, ETA, calendar/location permissions |
| 5 | Parking and charging POIs | 3–4 | POI provider, ranking, `PlaceListMapTemplate`, details, "remember this spot" |
| 6 | Navigation handoff | 2 | Hand off to Google Maps / route stops; no custom turn-by-turn |
| 7 | Messaging and Assistant | 3 | Assistant / App Actions, `MessageTemplate`, draft and confirmation |
| 8 | Parked handoff | 2–3 | Queue a task, deep-link to the phone, return status to the car |
| 9 | Safety, privacy, release | 3 | Permission/privacy review, redaction, rate limits, Play declarations, DHU screenshots |

Current prototype: all nine slices are represented in `feature:car`:

- `HopaCarAppService` / `HopaCarSession` / `HomeScreen`
- `HomeScreen` is a concierge card, not a four-row launcher: mascot, HOPA
  sentence, one parking recommendation, "Take me there" and "Other options".
  Tapping the HOPA row itself hands an open-ended "Ask HOPA" request to the phone.
- `OptionsScreen` holds parking, charging, Ask HOPA, late-message and navigation
- `ParkingScreen` and `PlaceDetailsScreen` (parking and charging, phone handoff)
- `HandoffScreen` and `CarHandoffCenter` (notification handoff to the phone)
- `CarGateway` + `DemoCarGateway`, `CarPolicy`, trip context and tests

Every demo trip and place carries `demo = true`, and the car templates print
"Demo data — not a live price or spot count" instead of passing the values off as
live. This is a **demo-data end-to-end prototype**, not a production POI integration.
The real provider, the phone-side gateway and the Android Auto/DHU rendering
evidence are still open.

## 4. Architecture

```
apps/android/app
  └─ feature:car (CarAppService, Session, Screens, templates)
       └─ car gateway contract (slice 3)
            └─ phone-side HOPA (model, policy, approvals, actions)

Android Auto host
  └─ template screen only; no accessibility, no overlay
```

The car module is UI/template code. It must not import `capabilities`,
`observation` or the accessibility tree. The phone-side gateway may reuse
`contracts`, `agent` and `decision`, but only through a narrow, versioned
interface.

### Manifest

- service: `com.hopa.feature.car.HopaCarAppService`
- action: `androidx.car.app.CarAppService`
- category: `androidx.car.app.category.POI`
- permission: `androidx.car.app.MAP_TEMPLATES` for the later map templates
- `automotive_app_desc.xml` with `<uses name="template"/>`
- `androidx.car.app.minCarApiLevel`

### UI

- `ListTemplate` for the first list, `PlaceListMapTemplate` for slice 5.
- `MessageTemplate` only for the messaging slice.
- No Compose in the car screen; Car App Library templates own the UI.

## 5. Safety and privacy

- The car never receives a raw screen tree, chat history or notification body.
- The car receives only the current trip context and a bounded POI result.
- Complex/payment tasks produce a **handoff token**, not an action.
- Every car request is rate-limited and expires; a stale handoff is refused.
- The car cannot ask the phone to bypass an approval or payment gate.

## 6. Verification

- `:feature:car:testDebugUnitTest` for policy, Overpass parsing and formatting.
- `:app:assembleDebug` with the Car App Library dependency.
- Android Auto Desktop Head Unit (DHU) for template rendering.
- `tools/checks/check-android-structure.py` must pass.
- No `AccessibilityService`/overlay imports in `feature:car`.

### Build and DHU evidence

- `:feature:car:testDebugUnitTest` — pass.
- `:feature:car:ktlintCheck` — pass.
- `:app:assembleDebug` — pass.
- `check-android-structure.py` — pass.
- Phone install `0.1.0-261206-1755`; DHU rendered the live HOPA template:
  real calendar event, mascot, orange accent, `Ask HOPA`, `Take me there`.
- Overpass was reachable from the phone but returned no parking within 800 m of
  the current location, so the car correctly showed “No parking or charging found
  nearby” instead of inventing a place.
- Permissions were granted with `pm grant` for the DHU run; the in-app path is
  `CarContext.requestPermissions`.

## 7. Real data (not the demo gateway)

The car prototype started on `DemoCarGateway`; the live gateway is now
implemented. The four sources still have different constraints:

| Data | Real source | Permission / cost |
|---|---|---|
| Next meeting and destination | Android `CalendarContract.Instances` | `READ_CALENDAR` |
| Current location | Android `LocationManager` / fused provider | `ACCESS_COARSE_LOCATION` |
| Parking / charging places | Google Places SDK, OSM/Overpass, or a licensed feed | API key / quota or attribution; prices and live spots only from a licensed feed |
| Navigation | `CarContext.startCarApp(ACTION_NAVIGATE, geo:…)` | none beyond the car host |
| Reservation / booking / message | phone handoff notification, then a provider deep link | provider-specific |

Rules for the live gateway:

- Request `READ_CALENDAR` and location through `CarContext.requestPermissions`
  from a user action; do not ask while driving.
- Fetch POIs off the main thread; show a loading template, then `invalidate()`.
- If the provider is absent, show **“Live parking data unavailable”** and hand
  off to the phone. Never invent price, spots or availability.
- Cache results with a TTL; do not poll a provider in a loop.
- Do not put a Places key in the APK: use a user BYO key in the keystore or a
  backend proxy.

The first live step is calendar + location + a provider interface. The demo
gateway stays only for tests and debug builds.

### Live gateway (implemented)

`LiveCarGateway` replaces the demo source in `HopaCarSession`:

- **Trip** — `CalendarContract.Instances` next non-all-day event, with the real
  start time, title and `EVENT_LOCATION`.
- **Destination** — Android `Geocoder` for the event location, falling back to
  `LocationManager` when the event has no address or the geocoder misses.
- **POIs** — Overpass/OpenStreetMap for `amenity=parking` and
  `amenity=charging_station` within 800 m, sorted by real distance.
- **States** — `CarSnapshot.Loading`, `NeedsPermissions`, `Failure` and `Ready`.
  The car never renders a fake value while a state is missing.
- **Permissions** — `READ_CALENDAR`, `ACCESS_COARSE_LOCATION` and
  `ACCESS_FINE_LOCATION`, requested through `CarContext.requestPermissions`;
  the manifest is in `feature/car/src/main/AndroidManifest.xml`.
- **Honesty rules** — OSM has no live occupancy and no reliable price feed, so
  the card says `Price at entrance` / `Availability unknown`; `fee=no` becomes
  `Free`. Demo prices never ship.

`DemoCarGateway` remains only for tests and local previews.

## 8. Open decisions

- POI data source: **OSM/Overpass chosen for the first live slice**; a licensed
  feed (Parkopedia) is only needed for live price and availability.
- Whether HOPA qualifies for POI only or also navigation later.
- Phone↔car transport: bound service vs. local `ContentProvider` vs. app
  intents.
- Google Play declaration and car-app quality review date.
- Whether voice is Assistant/App Actions only or also an in-car quick action.

## 9. Out of scope

- General cross-app automation in the car.
- Payments, checkout, card entry.
- Browser, web search, arbitrary forms.
- Reading other apps' notifications.
- A floating mascot or accessibility overlay in the car.
- iOS/CarPlay.
