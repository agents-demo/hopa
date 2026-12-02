# Cross-app features: the picture set

Eighteen cards: two architecture tables, the eleven cross-app features, the
three foundations they stand on (deep links, screen reading, typed actions), and
two worked examples. Each card shows the general feature, the screens a person
sees in order, and a structured **Under the hood** block with the real
mechanisms. No internal names, no clever wording.

Every scenario runs through apps installed on the phone. A web page appears only
as a fallback when no app handles the task; it is never the product.

The single scrollable page is [index.html](index.html); the PNGs are its
exports for slides.

| # | Picture | What it shows |
|---|---|---|
| 0 | [Ways HOPA can act in another app](00-ways-to-act-in-an-app.png) | Five app channels and one service account (OAuth), with a real example each. |
| 0.1 | [Hand-off actions HOPA can use](00b-more-handoffs.png) | All sixteen Android intent actions, each with a real example. |
| 1 | [One task across several apps](01-one-task-across-several-apps.png) | Use several apps in order for one request, with one result. |
| 2 | [Choosing an app for a task](02-choosing-an-app-for-a-task.png) | Pick the installed app that fits and is used before; open it, do not book. |
| 3 | [Sending content between apps](03-sending-content-between-apps.png) | A shared selection is classified; HOPA offers a real action, not a plain relay. |
| 4 | [A task that starts outside HOPA](04-a-task-that-starts-outside-hopa.png) | A lease arrives in Files; HOPA lists the providers and updates their apps one by one. |
| 5 | [Saving and resuming a task](05-saving-and-resuming-a-task.png) | Save the basket or form and return, or discard it if stale. |
| 6 | [One place for notifications](06-notification-actions.png) | Today's notifications grouped by what needs you; act with the app's own buttons. |
| 7 | [App capability information](07-app-capability-information.png) | Show declared actions and version; refuse the rest. |
| 8 | [Permission to act in an app](08-permission-to-act-in-an-app.png) | Google Calendar OAuth: create and cancel events; revoke in HOPA or Google. |
| 9 | [Comparing options from several apps](09-comparing-options-from-several-apps.png) | Ask in HOPA; read Booking, Hotels and Airbnb screens; one table; open the source app. |
| 10 | [Website fallback](10-website-fallback.png) | Website or store when the app is missing; no silent install. |
| 11 | [Remembering app choices](11-remembering-app-choices.png) | A per-task choice (taxi → Uber) with counts; visible, editable, clearable. |
| 12 | [Opening a specific screen](12-opening-a-specific-screen.png) | Deep link to a named screen; report "opened", not a result. |
| 13 | [Asking about the screen](13-asking-about-the-screen.png) | Ask HOPA to add the image-only ticket to Calendar; it reads the screen; a protected bank screen is refused. |
| 13.1 | [Understanding a complex screen](13b-understanding-a-complex-screen.png) | A payslip is explained line by line; nothing is changed. |
| 14 | [An app answering with a result](14-an-app-answering-with-a-result.png) | Call a declared action; show the result or the denial. |
| 15 | [A repair under warranty](15-a-repair-under-warranty.png) | A broken machine; HOPA checks the receipt and books the service app. |

The status and the detailed checkboxes for each feature live in
[../cross-app-features.md](../cross-app-features.md).
