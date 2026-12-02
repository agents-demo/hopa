# ADR-0035 — Provider API calls: ids, not URLs; consent before a write

- Status: proposed
- Date: 2026-12-02

## Context

8.15 adds outbound calls to an app's provider. The token already lives in the
keystore and the OAuth consent already exists (ADR-0034), but a call has new
risks: the model could name an arbitrary host, a retry could create a second
order, a write could run without a person, and a response body could carry
personal data into the run record.

## Decision

- **The registry is the allowlist.** A provider ships in the APK and declares
  operations as data: id, method, path, required parameters, required response
  fields, the HOPA scope (`read`/`act`), `write`, `payment` and a contract
  version. The model emits `api.call` with a provider id and an operation id,
  never a URL. An undeclared operation is refused before a socket is opened.
- **Release reads the APK; debug may read a file.** A writable
  `files/providers.json` is honoured only by a debug build so a local sandbox can
  be used in tests. A sandbox provider is refused in a release. A release cannot
  be pointed at a new host by a model or a file.
- **Grant and account before token.** A call checks the active grant for the
  provider's app and the linked account for the required scope, and only then
  reads the access token. A missing or undecryptable token is "link again".
- **Token at the HTTP boundary.** The token is injected into the request and
  never enters the prompt, a step payload, an error message or an audit line. A
  401 refreshes once, persists a rotated refresh token and extends the visible
  expiry; a second 401 asks for a re-link.
- **A write is a decision.** A read runs without a sheet. A write, order or
  payment asks through the same `ApprovalGateway` with the amount, merchant and
  declared effect. A refusal is recorded as `REFUSED`, not as a device error. A
  payment is never performed from a comparison table.
- **A retry cannot duplicate.** A write sends a stable idempotency key built from
  the run, step, provider and operation.
- **Limits are explicit.** A per-provider cap per turn and per day is enforced;
  a 429 honours `Retry-After` with a bounded wait and one retry; a 5xx retries
  once. There is no silent fallback to UI automation.
- **A shape change is a refusal.** A JSON response must parse and contain the
  declared top-level fields for the operation version; otherwise the call fails
  with a reason instead of being misread.
- **Audit, not bodies.** The audit line carries time, app, scope, operation, run,
  step, provider and status. Request and response bodies are not stored or
  logged.

## Consequences

- Adding a provider is an APK data change, not a code change; a debug build can
  point at a sandbox for development.
- A model cannot exfiltrate a token to a host it names, and a write needs a
  person even when autonomy is on.
- The provider's response contract is visible and versioned; a breaking change
  is diagnosed as a refusal.
- A pending provider operation (202 / job id) is not stored yet; async result
  stays open.
- MockWebServer is the CI provider; production is never called from tests.

## Alternatives considered

- **Model-supplied URL:** rejected. It turns the token into a confused deputy.
- **Token in the prompt so the model formats the request:** rejected. The prompt
  leaves the phone and the log is model-visible.
- **Fallback to tapping the app when a call fails:** rejected. It hides the
  failure and can spend money in a UI the person did not approve.
- **A downloaded, unsigned provider file in release:** rejected. A model or a
  file could move the token to a new host.
