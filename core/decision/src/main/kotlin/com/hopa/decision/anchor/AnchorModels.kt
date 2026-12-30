package com.hopa.decision.anchor

/**
 * Decision-anchor data for one app, loaded from `spec/anchors/<app>/`
 * (ADR-0037). The Python prototype in `anchor/` reads the same files.
 */
data class AnchorApp(
    val name: String,
    val packageName: String,
    /**
     * Additional packages whose screens belong to this app's UI flow: system
     * pickers, share sheets and host packages (Gemini's UI is hosted by the
     * Google app and crosses the photo picker and WhatsApp's share picker).
     */
    val uiPackages: Set<String> = emptySet(),
    val homeState: String,
    /**
     * Optional alternate home states: a first-run screen can differ from the
     * home the app shows after its first data exists (WhatsApp, for example,
     * changes the Chats home after the first contact message). A mission may
     * start on any of them without the prelude backing out.
     */
    val homeStates: Set<String> = emptySet(),
    val missions: List<MissionSpec>,
    val finishStates: Set<String>,
    val outcomes: Map<String, String>,
    val labelCues: Map<String, List<String>>,
    val graph: AnchorGraph,
    val rules: List<AnchorRule>,
    /** The anchor app id ("maps"), the `spec/anchors/<id>` folder; empty when built by hand. */
    val id: String = "",
    /** How to read the mail list on the states that end with one; null when the app has none. */
    val collect: ListSpec? = null,
    /**
     * The app's selectors are relative to the device date (the calendar): the
     * policy fills the graph's `${...}` templates from the device date before
     * identifying a screen.
     */
    val dateVars: Boolean = false,
    /**
     * How to get the app back to its home state before the mission runs (the
     * calendar may open on whatever view the person left it on); null when the
     * app has no such path.
     */
    val homeVia: HomeVia? = null,
    /**
     * Launch-clause prefixes stripped before mission matching: "open agoda and",
     * "launch the agoda app to". Longest first, so a "... and" clause strips
     * before the bare "open agoda". Same semantics as `strip_app_prefix` in
     * `anchor/anchor_replay.py`.
     */
    val stripPrefix: List<String> = emptyList(),
    /**
     * App-name suffixes stripped before mission matching ("... on Agoda"), the
     * same way `strip_app_suffix` works in the Python prototype.
     */
    val stripSuffix: List<String> = emptyList(),
    /**
     * Mission kind -> the package to bring to the front first, when the flow
     * starts in another app (Chrome's file flow starts in Files and reaches
     * Chrome through the system chooser). Empty means launch [packageName].
     */
    val missionLaunch: Map<String, String> = emptyMap(),
    /**
     * The phone model the loaded graph was captured on (`graph.json`
     * `meta.model`); empty when the graph does not declare one. A graph can
     * ship variants for several phone models in its `models` map, selected at
     * load time by [AnchorCatalog.load] from the device's model.
     */
    val model: String = "",
    /**
     * Mission kinds -> their terminal states: a kind only finishes on its own
     * screens (the calendar's "next week" mission never finishes on the day
     * view; Agoda's `list_hotels` finishes only on s5). Same semantics as
     * `kind_terminals` in `anchor/anchor_replay.py`.
     */
    val kindTerminals: Map<String, Set<String>> = emptyMap(),
    /**
     * Mission kind -> a state that must appear in the call history before a
     * finish is accepted (maps `navigate`: s8, the destination was actually
     * typed). A route restored from the app's memory never qualifies.
     */
    val requiresTyped: Map<String, String> = emptyMap(),
    /** Mission kinds that must end on a graph-final state (maps `search`). */
    val requireFinalKinds: Set<String> = emptySet(),
    /** Derived travel mode -> the route terminals that accept a finish (maps). */
    val modeTerminals: Map<String, Set<String>> = emptyMap(),
    /** The mission kinds the mode terminals gate applies to. */
    val modeTerminalKinds: Set<String> = setOf("navigate"),
    /** Cue word -> travel mode (maps); absent when the app has no modes. */
    val modeCues: Map<String, List<String>> = emptyMap(),
    /** Words that make an 'on <word>' clause a time constraint, not a method (maps). */
    val timeWords: Set<String> = emptySet(),
    /** Variable names whose values are masked in the engine task (maps: src, dst). */
    val maskVars: List<String> = emptyList(),
    /**
     * Date templating for missions that carry dates (Agoda): the graph's
     * `${startday}`, `${startmonthyear}` etc. are filled from the parsed
     * mission dates, same as `mission_dates` in the Python prototype.
     */
    val dates: DatesSpec? = null,
    /**
     * Relative UI date labels (OpenTracks): mission date fields are parsed and
     * rendered the way the app shows them relative to the device date, filling
     * the configured graph variables (date label, interval label regex, week
     * label regex).
     */
    val dateLabels: DateLabelsSpec? = null,
    /** How an outward Send is proven afterwards (Gmail): search Sent, compare rows. */
    val verifySend: SendVerify? = null,
    /**
     * Scalar values read from a finished screen (maps' ETA at the transit
     * terminals): slot name -> a selector whose node text (or description
     * for a desc selector) is the value. Missing slots are absent from the
     * result, never guessed. Same semantics as `collect_value` in
     * `anchor/anchor_replay.py`.
     */
    val collectValue: ValueSpec? = null,
) {
    /** True when [state] is the primary or an alternate home screen. */
    fun isHomeState(state: String?): Boolean = state != null && (state == homeState || state in homeStates)

    /** True when [packageName] is this app's package or one of its UI flow packages. */
    fun isUiPackage(packageName: String): Boolean = this.packageName.equals(packageName, ignoreCase = true) ||
        uiPackages.any { it.equals(packageName, ignoreCase = true) }
}

/**
 * The calendar's reset path: every content view has the drawer button; the
 * drawer has a home row; the home row keeps the last-viewed month, so "Jump to
 * Today" pins it to the device's current month afterwards. Same semantics as
 * `home_via` / `go_home_via` in `anchor/anchor_replay.py`.
 */
data class HomeVia(
    val drawerState: String,
    val drawerButton: Selector,
    val homeRow: Selector,
    val todayButton: Selector?,
    val backStates: Set<String>,
)

/** A list to read at the end (Gmail's inbox, a folder, search results): one row per item. */
data class ListSpec(
    val states: Set<String>,
    /** The field whose node marks a row (its nearest clickable ancestor is the row). */
    val key: String,
    /** Field name -> resource id suffix, in reading order. */
    val fields: Map<String, String>,
    val max: Int = 50,
    val maxScrolls: Int = 10,
)

/** One prompt shape: a pattern with named groups, and how each field is checked. */
data class MissionSpec(
    val kind: String,
    val pattern: Regex,
    val groups: List<String>,
    val uniqueWords: List<String>,
    val fields: Map<String, String>,
    /** For a "choice" field: what the prompt may say -> the name the app shows. */
    val choices: Map<String, Map<String, String>> = emptyMap(),
    /** Copy one captured field into others after matching (a search query fills src and dst). */
    val fill: Map<String, String> = emptyMap(),
    /** Values for fields the pattern leaves optional (e.g. camera video defaults seconds to 30). */
    val defaults: Map<String, String> = emptyMap(),
    /** Field name -> minimum width, left-padded with zeros (Clock timer HHMMSS keypad). */
    val pad: Map<String, Int> = emptyMap(),
    /** Target name -> template whose resolved characters become target1..targetN variables. */
    val splitDigits: Map<String, String> = emptyMap(),
    /** Prefix -> source variable: split comma-separated values into prefix1..prefixN and prefix_count. */
    val splitLists: Map<String, String> = emptyMap(),
    /** Target variable -> range of UI date labels built from mapped start/end day variables. */
    val rangeRegex: Map<String, RangeRegexSpec> = emptyMap(),
    /** Match the raw mission with line breaks preserved (CSV/text-block multi-row goals). */
    val keepLines: Boolean = false,
    /** Allow accented Latin prompt text for this mission (e.g. Liechtenstein place names). */
    val allowLatin: Boolean = false,
    /** Derived variables: target -> source field + lookup values (category -> swipe group). */
    val derive: Map<String, DeriveSpec> = emptyMap(),
    /** The task template the rules see verbatim; when absent the policy masks the mission. */
    val engineTask: String? = null,
    /** Original prompt group name -> Java-safe regex group name when they differ (underscores). */
    val groupMap: Map<String, String> = emptyMap(),
)

data class AnchorRule(
    val id: String,
    val decision: String,
    val intentKind: String,
    val intentValues: List<String>,
    val progressKind: String,
    val progressValue: String?,
    val probability: Double,
    val description: String,
    /** Words that must be absent from the task and question for the intent to match. */
    val intentNone: List<String> = emptyList(),
    /**
     * VALID method words for a 'by <word>' / 'on <word>' clause in the task.
     * When set, a clause whose method word is NOT in this list cancels the
     * intent -- so ANY non-valid method (not just an enumerated one) is
     * treated as a mode mention instead of "no mode mentioned".
     */
    val intentNoneBy: List<String> = emptyList(),
    /** Variable name read by an intent_kind of "variable_value". */
    val variable: String? = null,
)

data class AnchorGraph(val states: Map<String, AnchorState>)

data class AnchorState(
    val id: String,
    val label: String,
    val final: Boolean,
    val priority: Int,
    val conditions: List<Condition>,
    val transitions: List<AnchorTransition>,
    /** Values read from the screen into mission variables when this state is matched. */
    val capture: Map<String, Selector> = emptyMap(),
    /** Mission kinds allowed to match this state; empty means every kind. */
    val kinds: Set<String> = emptySet(),
)

/** A landmark: all of a state's conditions must hold on the screen. */
data class Condition(
    val kind: String,
    val values: List<String>,
    /** Ties a text condition to one field, so the same words elsewhere do not count. */
    val id: String? = null,
    /** Minimum occurrence count for text_count_at_least. */
    val count: Int = 1,
)

data class AnchorTransition(
    val to: String,
    val op: String,
    val target: String,
    val find: Selector?,
    val text: String?,
    val key: String?,
    /** A destructive action (delete): never executed without a person's yes. */
    val approval: Boolean,
    /** An outward action (Send): runs only after a person's yes, and is proven afterwards. */
    val outward: Boolean = false,
    /**
     * When set, this action finishes the goal: the loop executes it and ends the
     * turn with this answer (a graph's last edge). The save of a created event
     * uses it, because the screen the app lands on afterwards is not reliable.
     */
    val then: String? = null,
    /** A drag/swipe: pinned or delta endpoints (the calendar's slow drags, maps swipes). */
    val move: Move? = null,
    /** Extra settling budget for lazily-rendered screens (Agoda webviews), in ms. */
    val waitMs: Int = 0,
    /**
     * A `wait_ms` template like "${seconds}000" (camera recording duration):
     * filled from the mission variables before waiting. When it resolves to a
     * valid non-negative integer it overrides [waitMs].
     */
    val waitMsTemplate: String? = null,
    /** For an outward transition: the screen state that proves the send (`verify_send.mode == "state"`). */
    val proofState: String? = null,
    /**
     * For op `set_number`: how many cyclic values a wheel has (24 for hours,
     * 60 for minutes or seconds). Null means the wheel does not wrap.
     */
    val range: Int? = null,
    /** set_text mode: "prepend"/"append" combines the payload with the target's current text. */
    val mode: String? = null,
    /** Variables captured from the current screen before the action runs. */
    val capture: Map<String, Selector> = emptyMap(),
)

data class Selector(
    val by: String,
    val value: String,
    val match: String = "exact",
    val childIndex: Int? = null,
    /** A template (e.g. "${day_of_week}") resolved to the child index at match time. */
    val childIndexTemplate: String? = null,
    val withinIds: List<String> = emptyList(),
    val tapAncestor: Boolean = false,
    /** Only nodes of exactly this widget class (the graph's "class" filter). */
    val widgetClass: String? = null,
    /** The node must sit under an ancestor with this (filled) text. */
    val ancestorText: String? = null,
    /** The node must sit in a clickable row that also contains this (filled) text. */
    val rowText: String? = null,
    /** When set, [rowText] must sit on a descendant whose resource id ends with this suffix. */
    val rowTextId: String? = null,
    /** The node must sit in a clickable row with a descendant text starting with this (filled) prefix. */
    val rowTextPrefix: String? = null,
    /** The node must sit in a clickable row with a descendant text matching this regex. */
    val rowTextRegex: String? = null,
    /** Keep only clickable candidate nodes. */
    val clickableOnly: Boolean = false,
    /** Keep nodes whose own subtree contains this (filled) exact text. */
    val subtreeText: String? = null,
    /** Keep only nodes whose row has an identical row signature elsewhere on screen. */
    val duplicateRow: Boolean = false,
    /** Ancestor resource id suffix defining a row for [duplicateRow]; defaults to the clickable ancestor. */
    val duplicateRowId: String? = null,
    /** Minimum occurrences of a duplicate row signature to consider it a group. */
    val duplicateRowMin: Int = 2,
    /** Keep only the last matching node in screen order. */
    val last: Boolean = false,
    /** For an all capture, keep only the first matching value. */
    val first: Boolean = false,
    /** Keep at most this many matches in screen order. */
    val limit: Int? = null,
    /** Append this capture to an existing mission variable with comma-space. */
    val append: Boolean = false,
    /** Append only when this value is not already present in the list. */
    val appendUnique: Boolean = false,
    /** Separator used by append (defaults to comma-space). */
    val appendSeparator: String? = null,
    /** Only nodes whose top edge is at or below this y. */
    val minY: Int? = null,
    /** Only nodes whose top edge is above this y. */
    val maxY: Int? = null,
    /** A fixed tap point for controls the tree cannot see at all (Agoda's WebView field). */
    val point: Pair<Int, Int>? = null,
    /**
     * The tap lands at this fraction of the resolved node's bounds instead of
     * its centre (Google Maps' swap button: the centre sits under an invisible
     * touch consumer, the lower half reacts). [fx, fy] in 0..1.
     */
    val tapPoint: Pair<Float, Float>? = null,
    /** Capture every matching node (joined by comma-space) rather than requiring one. */
    val all: Boolean = false,
    /** Capture the number of matching nodes as a decimal count instead of their text. */
    val count: Boolean = false,
    /** Recapture this variable on every matching screen instead of only when blank. */
    val overwrite: Boolean = false,
    /** For a count capture, keep a distinct set of matched values across screens. */
    val unique: Boolean = false,
    /** Parse a clock duration (H:MM:SS or MM:SS) into whole minutes. */
    val durationMinutes: Boolean = false,
    /** Parse all matched track distance strings, convert to meters, and keep the maximum rounded integer. */
    val maxDistanceMeters: Boolean = false,
    /** Parse all matched clock durations and sum them into whole minutes. */
    val sumDurationMinutes: Boolean = false,
    /** Parse all matched track distance strings, convert to meters, and sum rounded integer. */
    val sumDistanceMeters: Boolean = false,
    /** Multiply the integer mission variables named here into the captured value. */
    val productOf: List<String> = emptyList(),
    /** The node must follow the nearest earlier node whose id ends with this suffix. */
    val precedingId: String? = null,
    /** Regex the [precedingId] node's text must match. */
    val precedingTextRegex: String? = null,
    /** Optional regex for a capture selector: keep the first group instead of the raw node text. */
    val pattern: String? = null,
    /** When a pattern has several capture groups, take the first non-empty one. */
    val patternAny: Boolean = false,
    /** 1-based match of the pattern to read (for repeated records). */
    val occurrence: Int = 1,
    /** Map a captured value through this lowercase-key table (categories -> group). */
    val mapValues: Map<String, String> = emptyMap(),
    /** Collapse internal newlines/runs of whitespace to single spaces after pattern extraction. */
    val collapseWhitespace: Boolean = false,
    /** Literal text prepended to the captured value (e.g. a CSV header from an occluded image). */
    val prefix: String = "",
    /** Pick the clickable `color #rrggbb` swatch closest to this hex target. */
    val nearestColorTarget: String? = null,
    /** Scroll while the selector is off screen: "down", "up", or "both". */
    val scroll: String? = null,
    /** Most scroll gestures per direction before giving up. */
    val scrollMax: Int = 6,
)

data class AnchorPrediction(
    val chosen: String?,
    val confidence: Double,
    val askModel: Boolean,
    val matched: List<AnchorRule>,
)

/** OK: act on it. NEEDS_USER: ask the person. NEEDS_MODEL: no pattern covers it. */
data class ParsedMission(
    val status: String,
    val kind: String? = null,
    val variables: Map<String, String> = emptyMap(),
    val reason: String = "",
    /** The matched pattern, so the policy can read its engine_task template. */
    val spec: MissionSpec? = null,
)
