# ADR-0035 — App OAuth: grants stay the consent, tokens stay in the keystore

- Status: proposed
- Date: 2026-12-02

## Context

8.11 requires scoped, revocable access to an app's account. The client already
has `AuthGrant`/`GrantStore` (scopes, expiry, revoke, audit) and a fail-closed
gate; `KeystoreSecretStore` already encrypts backend tokens with an
AndroidKeyStore AES/GCM key. What is missing is the account-link flow itself: an
OAuth authorization, a token lifecycle, and the rule that neither the model nor
a log ever sees a token.

A naive design would put the token in the grant file or the prompt. Both are
wrong: the grant is a consent record that the consent screen shows, and the
prompt is model input that leaves the device when cloud fallback is on.

## Decision

- **Two records, one consent.** `AuthGrant` stays the user-visible consent
  (app, scopes, granted/revoked/expiry). A linked account is a separate
  `LinkedAccount` record (provider id, app package, scopes, linkedAt, revoked)
  with **no token**. The OAuth token lives only in `SecretStore` under
  `oauth:<provider>:access` and `oauth:<provider>:refresh`.
- **Public client + PKCE.** The phone runs Authorization Code with PKCE in a
  Custom Tab, with `state` and `nonce`. The redirect is `hopa://oauth/<provider>`
  (an explicit intent filter), handled by the app. No client secret ships on the
  device. A confidential provider is exchanged by the paired backend over the
  sealed socket; the phone still stores the result in the keystore.
- **Provider registry is data.** A `providers.json` asset lists provider id,
  authorize/token/revocation endpoints, default scopes, redirect URI and the
  app package. Code reads the registry; it does not hardcode a provider.
- **Scopes map to grants.** Each provider scope declares the HOPA scope it
  satisfies (`read` or `act`). A call is allowed only when the active grant
  covers the required HOPA scope; the token is fetched after that check, never
  before.
- **Token lifecycle.** `LinkedAccount` carries `expiresAt`, never the token.
  A 401 triggers one refresh; a rotated refresh token is written with the same
  `commit()` the keystore store uses, so a process death cannot leave a half
  rotation. Revoke calls the provider's revocation endpoint best-effort, clears
  both keystore aliases and marks the grant revoked.
- **Model boundary.** The prompt and the run log name the app, the capability
  and the scope; they never contain an `Authorization` header or a token. The
  executor injects the header at the HTTP boundary and redacts provider errors
  before they reach the model.
- **Audit.** The existing `GrantStore.audit` line gains the provider id (not the
  token): time, app, scope, action, run, step, provider.
- **Failure is closed.** A missing or undecryptable token is "link again", not a
  password prompt and not a silent retry. A revoked grant refuses before any
  token is read. No OAuth provider means the app keeps working through its
  declared functions and the UI path.

## Consequences

- The consent screen can show "Linked" without ever holding a secret; revoke is
  one action and clears both records.
- Cloud fallback cannot leak a token: the model never has one.
- Confidential providers need the backend exchange; public providers need only
  the Custom Tab and the redirect filter.
- Tests use a fake provider (authorize → code → token → refresh → revoke) and a
  fake `SecretStore`; the real keystore path stays an integration test.
- New assets: `providers.json`; new record: `LinkedAccount`; new aliases in the
  keystore. No change to `AuthGrant` or the gate.

## Alternatives considered

- **Token inside `AuthGrant`:** rejected. The grant file is a consent snapshot
  the UI reads; a secret there leaks with a backup and blurs revoke semantics.
- **Token in the prompt so the model can call the API:** rejected. The prompt
  leaves the phone with cloud fallback and the log is model-visible.
- **A WebView login:** rejected. It invites phishing and cannot guarantee the
  provider's own TLS and consent UI.
- **Storing app passwords:** rejected. It is broader than the task and cannot be
  revoked per scope.
