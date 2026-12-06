# Play listing disclosures — accessibility and notification access

This is the text the store listing and the in-app consent screens must carry. It
is written to be true of the app, not aspirational: every claim below has a
matching code path in `AccessibilityScreen`, `NotificationsScreen` and
`AccessibilityDevice`.

## Accessibility service

**Short description (listing):** HOPA uses Android's accessibility service to
read the visible screen and perform the taps and typing a task needs. It does not
read banking, password or one-time-code screens, and it drops password fields,
card numbers, emails, phone numbers and codes before anything leaves the phone.

**Full disclosure (listing and in-app):**

- HOPA reads the visible screen text, button labels and their positions only
  while the person has turned the service on. Turning the switch off refuses
  every action even if Android still has the service enabled.
- Password fields are dropped, and emails, phone numbers, cards and one-time
  codes are replaced before anything leaves the phone.
- Banking, payment, password-manager and authenticator packages are never read
  or captured. A screen whose wording asks for a password, passcode, one-time
  code or card number is replaced with a visible marker.
- Screenshots are taken only during a run, at most once a second, and only when
  the accessibility tree is too sparse to act on. A screen that hides itself
  stays hidden.
- The service is declared with `android:accessibilityFlags` and a spoken
  description in the manifest; the app does not request broad access beyond
  reading the active window and dispatching taps, text and gestures.

## Notification listener

**Short description (listing):** HOPA can show today's alerts from apps the
person chooses, so a task can be started from a notification. Notification
bodies are never stored.

**Full disclosure (listing and in-app):**

- Android notification access is opt-in per app. The person turns on individual
  apps in **Notifications**; an app that is off contributes nothing.
- HOPA keeps the app, the time, the title and the action labels. The message body
  is never stored and never sent to a model.
- A notification action runs only when the person taps it. A payment action is
  refused; a reply opens a text field first.
- Turning an app off stops its alerts immediately, and **Clear all** removes the
  digest. The notification listener is declared in the manifest and is not used
  for any other purpose.

## Data and deletion

- **Delete personal data** in **Diagnostics** clears chats, runs, snapshots,
  notifications, comparisons, grants, linked accounts, recipes, memory, skills,
  usage and the token budget, and removes every keystore token without a network
  call.
- Downloads of local model weights are excluded from Android backup; chats,
  grants, linked accounts, recipes and settings are eligible for Auto Backup or
  device transfer. Keystore keys never leave the phone, so a restored install
  needs a re-link for provider tokens.

## Checklist

- [x] Accessibility use is explained in-app (**What HOPA reads**) and above.
- [x] Notification access is explained in-app (**Notifications**) and above.
- [x] No silent broad access: the service reads the active window; the listener
      is per-app opt-in.
- [ ] Paste the final text into the Play Console listing before release.
