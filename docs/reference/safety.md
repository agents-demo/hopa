# Safety model

The rules below are enforced in code, not only in prompts. The PC evaluation rig and
the ArkTS core must keep the same behaviour.

## One gate

Every action passes `DeviceExecutor` (PC) or `ActionExecutor` (device):

```
validate → classify → approve → guard → execute → observe → verify → record
```

Nothing calls a capability directly.

## Payment

- Classification comes from the **screen and the action**, never from a model
  flag. `isPayment` is dropped at parse time.
- A tap on a screen containing `pay`, `checkout`, `confirm order`, `amount`,
  `merchant`, `currency`, `支付`, `付款`, `结算` or `金额` is a payment action.
- The approval sheet carries amount, merchant and consequence.
- Approval is **never remembered**. A denied action stops the run and is
  recorded with `approved=false`; the loop does not ask again for a later step.
- Recurring-charge text (`auto-renew`, `per month`, `订阅`, `自动续费`) is
  surfaced in the approval consequence.
- Emergency numbers `110 / 112 / 119 / 120 / 122 / 999` are **blocked**, not
  approved.

## Irreversible actions

`system.sendMessage`, `system.call`, `system.delete`, `system.uninstall`,
`system.reset`, `system.share`, `system.openLink` and `sandbox.run` ask first.
A UI tap on an outward Send control (for example Messages' Send button) also
asks first; that check is currently Android-only and not yet in the PC reference
loop. The request explains what may not be undoable.

## Passwords and one-time codes

- HOPA never reads a password, passcode, OTP or CVV field into the model, and
  those screens stay blocked by default. Banking and password-manager packages
  are always fully blocked.
- When the request itself explicitly gives an email/phone and password for a
  recognized normal-app sign-in form (redacted password role plus a submit
  control), the local credential policy may fill and submit that form without a
  screenshot. The password field is never shown to the model, screen text stays
  hidden, and the typed value is redacted from run records. OTP, card, PIN and
  password-change/reset screens remain blocked.
- Sensitive screens (banking, card number) are detected; unknown or unreadable
  content is handed over rather than guessed.

## URLs

`web.navigate` and `system.openLink` pass `UrlPolicy`:

- `https` only (unless the deployment explicitly allows `http`);
- no `javascript:`, `data:`, `file:`, `about:`, `blob:`;
- no `user:pass@` userinfo;
- an optional host allow-list; subdomains are allowed.

## Limits

`ActionLimiter` caps high-risk kinds per rolling hour:

| Kind | Limit |
|---|---|
| `system.sendMessage` | 20 |
| `system.call` | 10 |
| `system.share` | 20 |
| `system.delete` | 20 |
| `system.uninstall` | 5 |
| `system.reset` | 2 |
| payment kinds | 5 |

A task can also pass an explicit `allowed_kinds` allow-list; anything else is
refused before execution.

## Screenshots

- Screenshots are opt-in.
- Redaction runs before text leaves the process.
- Screenshot retention is a deployment setting; the default is to keep none
  after the run record is written.
- A screenshot is never part of the observation hash.

## Records

- Append-only JSONL.
- Each step chains to the previous hash. Editing a line is detectable with
  `hopa-baseline verify-chain`.
- Denied and blocked actions are recorded too.

## Known gaps

- No ArkTS implementation of these rules yet.
- No on-device encryption at rest yet.
- No external pen-test yet.
- The approval sheet UI is not built.
