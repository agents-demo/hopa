# One turn, from a prompt to an answer

This page replaces the hand-drawn
[`docs/media/hopa-turn-flow.png`](../../media/hopa-turn-flow.png). It has two
pictures: the whole turn, with the loop as one box, and the loop itself.

A few words are used throughout:

- **graph** - a few hand-written steps for an app HOPA knows (Settings,
  Clock, Camera). It remembers where it is: the current screen is a node, and the
  things it can do next are the edges from that node.
- **model** - the AI that writes the next step or the answer. It is either
  **cloud** (an API call, like DeepSeek) or **local** (a file downloaded to this
  phone).
- **token** - what a model is paid by. `0 tokens` means no model was asked.

## 1. The whole turn

The loop is a single box here; the next picture opens it.

```mermaid
flowchart TD
  A(["The person writes a prompt"]) --> B{"Plan Mode?"}
  B -->|"yes"| D{"Person Approves?"}
  D -->|"no"| Z1["Stop"]
  D -->|"yes"| G
  B -->|"no"| G
  G["Run target app"]
  G --> L(["The loop: step by step"])
  L --> R(["Done"])

  classDef io fill:#EAF1FB,stroke:#5B7FD4,color:#1C2B4A,stroke-width:1.5px
  classDef core fill:#E7F4EA,stroke:#3F8F5A,color:#16301F,stroke-width:1.5px
  classDef loop fill:#FFF4D6,stroke:#C9962F,color:#3A2C08,stroke-width:2px
  classDef result fill:#E0F2F1,stroke:#2F7D7A,color:#0F2E2C,stroke-width:1.5px
  classDef stop fill:#FBE4E4,stroke:#BF5252,color:#3D1414,stroke-width:1.5px

  class A,G io
  class B,D core
  class L loop
  class R result
  class Z1 stop
```

## 2. The loop, simply

The loop is one question repeated: look at the screen, ask a model what to do,
act on the answer. Nothing here says where the model runs or which path was
tried; that is the next picture.

```mermaid
flowchart TD
  IN(["HOPA opens target app"]) --> S(["Read target app current screen tree"])
  S --> R{"Ask the model:<br/>what is the next move?"}
  ACT["Do the action"]:::execute
  ACT --> S
  R -->|"an action"| ACT
  R -->|"a final answer"| END(["The turn ends"]):::answer
  R -->|"a question"| Q["Ask the person"]:::execute
  Q -->|"the person answers"| S

  classDef io fill:#EAF1FB,stroke:#5B7FD4,color:#1C2B4A,stroke-width:1.5px
  classDef model fill:#FFF4D6,stroke:#C9962F,color:#3A2C08,stroke-width:1.5px
  classDef execute fill:#DDF3E4,stroke:#2F7D4F,color:#12301D,stroke-width:1.5px
  classDef answer fill:#E0F2F1,stroke:#2F7D7A,color:#0F2E2C,stroke-width:1.5px
  classDef question fill:#EAF1FB,stroke:#5B7FD4,color:#1C2B4A,stroke-width:1.5px,stroke-dasharray:5 3

  class IN,S io
  class R model
```

## 3. The loop: four paths, tried in order

Every turn starts the loop the same way: **read the screen tree**, then try the
four paths in order. Each path is asked one question - "what is the next action?"
- and returns one of three things: an action, a question, or a final answer.

```mermaid
flowchart TD
  IN(["HOPA opens target app"]) --> S(["Read target app current screen tree"])
  S --> G{"1. Graph for this app?"}
  G -->|"yes"| GD["Decision model at this node:<br/>which edge next?"]
  GD --> C1{"Confident?"}
  G -->|"no"| T
  C1 -->|"yes"| KIND
  C1 -->|"no"| T{"2. Tree ranker<br/>(Android, optional)"}
  T --> TD["Ask: what is the next action?"]
  TD --> C2{"Confident?"}
  C2 -->|"yes"| KIND
  C2 -->|"no"| H{"3. Small model on this phone<br/>(a Hugging Face file)"}
  H --> HD["Ask: what is the next action?"]
  HD --> C3{"Confident?"}
  C3 -->|"yes"| KIND
  C3 -->|"no"| A{"4. API language model<br/>(e.g. DeepSeek)"}
  A --> AD["Ask: what is the next action?"]
  AD --> C4{"Confident?"}
  C4 -->|"yes"| KIND
  C4 -->|"no"| FAIL["No path is sure<br/>the turn stops"]:::stop
  KIND{"What did the path answer?"}
  KIND -->|"an action"| ACT["Do the action<br/>the screen changes"]
  ACT --> S
  KIND -->|"a question"| ASK["Ask the person a question"]:::execute
  ASK --> S
  KIND -->|"a final answer"| END(["The turn ends"]):::answer

  classDef io fill:#EAF1FB,stroke:#5B7FD4,color:#1C2B4A,stroke-width:1.5px
  classDef core fill:#E7F4EA,stroke:#3F8F5A,color:#16301F,stroke-width:1.5px
  classDef model fill:#FFF4D6,stroke:#C9962F,color:#3A2C08,stroke-width:1.5px
  classDef execute fill:#DDF3E4,stroke:#2F7D4F,color:#12301D,stroke-width:1.5px
  classDef answer fill:#E0F2F1,stroke:#2F7D7A,color:#0F2E2C,stroke-width:1.5px
  classDef question fill:#EAF1FB,stroke:#5B7FD4,color:#1C2B4A,stroke-width:1.5px,stroke-dasharray:5 3
  classDef stop fill:#FBE4E4,stroke:#BF5252,color:#3D1414,stroke-width:1.5px

  class IN,S,KIND,ASK io
  class G,GD,C1,C2,C3,C4 core
  class T,TD,H,HD,A,AD model
  class ACT execute
  class END answer
  class FAIL stop
```

| Order | Path | Asked | If it is not sure |
|---|---|---|---|
| 1 | **Graph** for this app | the decision model at the current node: which edge next? | next path |
| 2 | **Tree ranker** (Android, optional) | which visible control matches the goal? | next path |
| 3 | **Small model on this phone** (a Hugging Face file) | what is the next action? | next path |
| 4 | **API language model** (e.g. DeepSeek) | what is the next action? | the turn stops |

What comes back decides what happens next:

- **an action** - HOPA does it, the app's screen changes, and the loop starts
  again with a new screen tree;
- **a question** - shown to the person, and their answer brings the loop back to
  the start;
- **a final answer** - the turn ends. In a graph this is a leaf edge: the node
  that finishes the goal.

The graph does not ask a language model: its "confidence" is how sure it is that
one of the current node's edges fits the screen and the goal. A language model's
confidence is part of its reply. A path that is not sure enough hands the step to
the next path instead of guessing.

## Two notes about the picture

**What is in the build today.** The graph is no longer a way around the loop: it
is a step policy, so it walks one edge per pass inside the loop and answers with
the same three things a model does - an action, a question or a final answer. A
turn asks the graph first, then a canonical command, then the model
(`ChainDecisionPolicy`), and the API model last when the person allowed it. The
saved recipe is the one turn-level shortcut left. The **tree ranker** is
available on Android as an optional download (How HOPA acts → Steps → Tree
ranker); it scores the visible controls for at most three steps after the first,
then hands over. It is also the **anchor fallback**: when an anchor hits an
error, a state timeout or abstains (ASK_MODEL), the tree ranker decides that
step and latches for the rest of the turn; a latched step never falls through
to the model, and a miss declares an honest error. Windows does not ship it yet, and the receipt names the path
from the policies that actually answered. A **scenario chain** (ADR-0037) runs
its anchor missions one app at a time through the planner: Maps finishes its
route, the ETA is read off the route screen, and Gmail receives it as the body
of the email - a chain that sends asks for the plan first (and its Send tap
goes through the executor's approval card), and every action still goes through
the gate. There are no regex-triggered scenario templates: a configured
**planner** routes goals not already covered by a deterministic rung and picks
the next app, formalizing an anchor mission from the generated capability
manifest, `spec/anchors/capabilities.v1.json` (or routing the step to the
general loop when no anchor covers the app); the one-app task tool runs that
step, and its result feeds the next step. External models get the compact
capability index and ask for one app's detail with a `lookup: <app id>` skill
line; on-device models get the compact manifest inline with a sampler grammar.
Stored recipes, hand-written graphs (`graphs.v1.json`) and canonical commands
that already cover the goal run ahead of the planner, and a planner `model:`
step never consults the hand-written graphs. The planner owns single-app goals
that reach it, so a multi-action request cannot be collapsed by the single-app
break prompt. A client without a planner can still
use that model break prompt to return `{app, task, arguments}` from one shared
JSON catalog (`spec/app-tasks/app-tasks.v1.json`); the one-app tool reads that
file and tries the app's documented deep link, intent and existing internal API
before falling back to the anchor UI. The model only orchestrates the
cross-app sequence, not the inside of one app. An app without an anchor is
driven completely by the model loop through the device interface.

**The decision at a node.** The graph policy reads the visible screen, matches
the node by its labels and looks for an edge whose words fit the goal. The
decision layers (Rules, LAIX) now see the graph's step too, because every step
reaches them the same way, whoever proposed it.

**Shortcuts left out on purpose.** Between the doorway and the loop there are two
fast paths that would crowd the picture:

- a **simple command** ("open", "back", "home", "scroll", "wait") is answered in
  one step, with no model;
- a **saved recipe** (steps that worked before for the same words) is replayed
  before the model is asked.

**Graph only.** If the person chose **Graph** on How HOPA
acts - Steps, there is no hand-over: an app or edge the graph does not know ends
the turn with a note to switch to Auto or Model.

## What the person sees

| Where | What it says |
|---|---|
| While HOPA works | `Graph · Camera`, `Cloud · deepseek-v4-flash`, or the local model's name |
| Under the answer | `Graph · 2 steps · 2 confirmed · 0 tokens` |
| Tap the note | which screen was used, how long it took, and every step |
| Activity | the same steps, the usage and the runs, kept on the phone |

The note under the answer is saved with the message, so a graph still
looks like a graph months later. It appears only when at least one step
actually ran.

## Where this lives in the code

| Concern | Code |
|---|---|
| The doorway, the hand-over and the order | `core/agent/.../turn/TurnRunner.kt` |
| The model loop, the three outcomes | `core/agent/.../loop/AgentLoop.kt` |
| The graph: nodes, edges, the current screen | `core/decision/.../graph/` |
| Doing a step and the approval question | `core/agent/.../action/ActionExecutor.kt` |
| Cloud or local: the model choice | `core/inference/...`, `apps/android/app/.../di/AppContainer.kt` |
