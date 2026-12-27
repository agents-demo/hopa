# <App> anchor coverage (working notes — do not commit under spec/)

App: <display name>
Package: <package id>
Device: <model / Android version — no serial>
App version: <version>
Observed home state: <state id or unknown>

| # | Supplied prompt | Intended outcome | Interface probed | Observed landing | Covered by | Needs UI anchor |
|---|---|---|---|---|---|---|
| 1 | <verbatim prompt> | <what proves success> | <deep link / intent / API / none> | <state id or screen label> | <channel task / anchor kind / no> | <yes/no> |

## UI anchors to build

- <mission kind or prompt group>: <states and flow needed>

## Blocked or unverified

- <channel or probe>: <what was tried and why it is not usable yet>

## Safety notes

- <screens reached, approval-gated steps, data that must stay local>
