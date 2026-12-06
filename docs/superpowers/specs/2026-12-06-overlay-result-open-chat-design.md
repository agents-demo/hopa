# Overlay result card: a way back into the conversation

## Intent

The floating card ends a run with an answer, and sometimes with a question
from HOPA ("want me to ...?"). The card's only control is the close X, which
returns to the icon. That leaves the person with no way to answer, and the
question is only answerable by opening the fan, choosing Ask and retyping the
goal. The card should let them continue the conversation it belongs to.

## Goals

- The result card keeps its close X and gains one more control: a button that
  opens HOPA's chat.
- The chat it opens is the conversation the overlay run wrote its goal and
  answer into, so the question is on screen and the person can reply.
- The card is gone once the chat opens; nothing of the overlay is left over
  HOPA's own app.

## Non-goals

- No new conversation, no new thread per result.
- No prefilled text and no automatic re-run: the person decides what to type.
- No change to the Ask panel, the approval card or the guide step card.
- No button on results that have no conversation behind them ("Stopped.",
  "You left X", "HOPA is busy", a failure before the run started).

## Anti-goals

- Guessing which conversation to open. If the overlay did not create one, the
  card shows no button.
- Putting the person back at HOPA's home and calling it "open chat".
- Leaving the card on screen over HOPA's chat after the jump.

## Constraints

- `capabilities/*` stays UI-only and Android-free where the rest of the module
  is: the new control is a plain `EntryActions` callback, not a launch.
- The launch happens in `app/` through `OverlayDeps`, the existing host-testable
  seam, so `OverlayRunner` and `EntryController` tests keep running on the JVM.
- HOPA already draws an overlay window, so it holds the background-activity
  start exemption; the launch is a plain `startActivity` with
  `FLAG_ACTIVITY_NEW_TASK`. A refusal is caught and leaves the card in place.
- Over HOPA's own app the window removes the icon and fan only, so the card
  must close itself rather than rely on the front-app check.
- The launch must not clear the task: a chat turn runs in the screen's scope,
  so a restart cancels an answer in progress.

## Approaches

**Ask again, prefilled.** Reopen the Ask field with the previous goal in it.
Cheap, no new launch path, but it repeats the goal the person just ran and
still cannot answer a follow-up question, which is the actual complaint.

**Open the conversation the run wrote to (chosen).** The runner already knows
the `conversation.id` it appended the goal and answer to. Select it, launch
MainActivity, and the question is there to reply to. Costs one new callback
plus a launch, and is the only option that answers "want me to ...?".

**Open HOPA at whatever screen it was on.** One line of launch code, but it can
land on Settings or the launchpad, and the person still has to find the chat.

## Design

1. `EntryState.Result` gains `conversationId: String? = null`. Guide, stopped
   and busy results keep the default and are unchanged.
2. `EntryController.onResult(text, conversationId = null)` stores it.
   `onOpenChat()` acts only from `Result` with a non-null id, ignores a second
   tap while that jump is pending, and moves to `Icon` only when the app accepts
   the jump for that same result instance, so a newer card survives a late answer.
3. `EntryActions` gains `openChat(conversationId, onOpened)`.
   `OverlayEntryActions` forwards it to `OverlayRunner.openChat`.
4. `OverlayDeps` gains `openChat: suspend (String) -> Boolean`; the real wiring
   persists `selectedConversation`, sets `container.selectedConversation`, and
   publishes the id on `AppContainer.openChatRequest`, then brings MainActivity
   forward with `NEW_TASK | SINGLE_TOP | REORDER_TO_FRONT` inside `runCatching`.
   The task is not restarted: a chat turn runs in the screen's scope, so
   `CLEAR_TASK` would cancel an answer in flight. `HopaNavHost` navigates to the
   chat route on a new id, and each shell (`HomeShell`, `EasyShell`,
   `PowerShell`) switches to its chat tab and consumes the request, so the Power
   and Easy homes do not stand in for the chat. A refused launch returns `false`
   and leaves the card up.
5. `OverlayRunner.runAsk` passes `conversation.id` to `onResult` for the normal
   answer; the leave/stop/failure results pass nothing.
6. `EntryPanelView.renderResult` draws the X as today, then the body, then, when
   the state has an id, an "Open chat" button below it.

What the card looks like after this:

```
                             X
  I opened Display settings and
  turned on Dark theme.

  Want me to set a schedule for it?
                       [ Open chat ]
```

A guide result, a stop and a "you left" result show only the X, exactly as now.

## Verification

- `EntryControllerTest`: opening the chat from a result with an id calls
  `openChat(id)` once and lands on `Icon`; a result without an id and any other
  state do nothing.
- `OverlayRunnerTest`: a finished ask result carries the id of the conversation
  the run appended to; "you left" and "Stopped." carry none.
- `:capabilities:testDebugUnitTest`, `:app:testDebugUnitTest`,
  `:agent:test`, ktlint and the Android structure check.
- Device: run an Ask that ends in a question, tap Open chat, confirm HOPA's chat
  opens on that run with the question visible, type the answer, and confirm the
  overlay card is gone and the mascot rule still holds.

## Left to the builder

- Exact button styling (reuse the card's existing pill/secondary button style).
- Content description for the button and its accessibility label.
- Whether the button sits above or below the body text; the sketch above is the
  proposal.
