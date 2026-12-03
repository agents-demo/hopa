#!/usr/bin/env python3
"""Decision Anchors Demo: dependency-free Python rule engine, data-driven edition.

Python 3.8+; stdlib only (json, argparse, dataclasses, unittest, statistics,
time, os). No installs, model, GPU, network, or online learning required.

The engine is generic: it is not built for any particular application and
knows nothing about screens, apps, or domains. Rules, cases and the UI state
graph are NOT hardcoded: each app keeps its data in apps/<app>/ (rules.json,
cases.json, graph.json, app.json), picked with --app (default: maps).
Apps today: maps (Google Maps navigation and search,
"navigate from ${src} to ${dst} by ..." / "search for ${query}"), gmail
(compose/send and search), calendar (calendar navigation and add-event),
agoda (hotel search, list with sort, reservations). Graph values are
templated (${src}, ${dst}, ${to}, ...) and transitions carry selectors
("find") instead of hard-coded tap points, so the button is located at
runtime.

Semantics: the current state is the last element of `calls`; every firing
rule votes for a next state with a probability. Votes for the same state are
max-aggregated. If the highest raw probability is below --threshold (default
0.2 = 20%) the engine abstains ("ASK MODEL") and the teacher is asked
instead. When two DIFFERENT decisions tie at the top raw vote the engine has
no confident winner either and abstains instead of letting JSON rule order
silently break the tie. No action is ever executed here; a match is not
approval to act.

Run:
    python anchor_decisions_demo.py
    python anchor_decisions_demo.py --case 13
    python anchor_decisions_demo.py --list-rules
    python anchor_decisions_demo.py --iterations 10000 --teacher-ms 400
    python anchor_decisions_demo.py --threshold 0.1 --case 13
    python anchor_decisions_demo.py --self-test
    python anchor_decisions_demo.py --app gmail --self-test

Importable API: DecisionCase, AnchorRule, Prediction, Transition, GraphState,
Graph, words, load_rules, load_cases, load_graph, validate_data, decide,
predict, app_paths.

Provenance: ports the rule/decision engine embedded in the Android
AnchorDecisionsDemo-0.1.0 (Nov 5, 2026), extended with (1) rules/cases/graph
from external JSON, (2) intent_value lists ("any word of"), (3) a per-rule
probability, (4) a confidence threshold that falls back to the model,
(5) intent_none_by: a 'by <method>' / 'on <method>' clause whose method word
is outside a rule's valid-method list cancels the intent, so non-valid
methods abstain without being enumerated, and (6) a per-case mission kind
("mission_kind" intent rules) plus the approval/outward transition flags the
live replay driver needs.
The probabilities are ILLUSTRATIVE: assigned by hand from the graph
transition structure, not estimated from a held-out evaluation.
The original APK's historical figures (152/2364 = 6.43% coverage, 0 observed
disagreements) were exploratory and belong to that demo's data only, not to
the shipped data sets. The benchmark uses perf_counter_ns rather than
Java System.nanoTime; timings are Python on YOUR CPU, not Android timings
or a model comparison.
"""

import argparse
import json
import os
import re
import statistics
import time
from collections import Counter
from dataclasses import dataclass, replace
from typing import Dict, FrozenSet, Optional, Sequence, Tuple, Union

_HERE = os.path.dirname(os.path.abspath(__file__))
APPS_DIR = os.path.join(_HERE, "apps")
DEFAULT_APP = "maps"


def app_paths(app: str) -> Dict[str, str]:
    """Data files of one app: apps/<app>/{rules,cases,graph,app}.json."""
    base = os.path.join(APPS_DIR, app)
    return {name: os.path.join(base, name + ".json")
            for name in ("rules", "cases", "graph", "app")}


DEFAULT_RULES = app_paths(DEFAULT_APP)["rules"]
DEFAULT_CASES = app_paths(DEFAULT_APP)["cases"]
DEFAULT_GRAPH = app_paths(DEFAULT_APP)["graph"]
DEFAULT_THRESHOLD = 0.2
ASK_MODEL = "ask_model"
FINISH = "finish"  # synthetic "goal reached, stay" state (not in the graph)

# Populated by main(); library callers pass explicit arguments instead.
RULES: Tuple["AnchorRule", ...] = ()
CASES: Tuple["DecisionCase", ...] = ()
GRAPH: Optional["Graph"] = None

_WORD_SPLIT = re.compile(r"[^a-z0-9_]+")


def words(text: str) -> Tuple[str, ...]:
    """Match the APK's lowercase ASCII word feature space (empty tokens dropped)."""
    return tuple(w for w in _WORD_SPLIT.split((text or "").lower()) if w)


@dataclass(frozen=True)
class DecisionCase:
    task: str
    question: str
    calls: Tuple[str, ...]
    options: FrozenSet[str]
    # Test metadata: the expected next state, or "ask_model" when the
    # engine must fall back to the model. Not part of the decision input.
    expected: Optional[str] = None
    # The case's own id from the cases file ("c01-home", ...), kept so
    # failures and reports can name the case instead of only its task.
    case_id: Optional[str] = None
    # The mission kind the prompt parsed as (e.g. "search", "inbox"), for
    # rules with intent_kind "mission_kind".
    kind: str = ""


@dataclass(frozen=True)
class AnchorRule:
    rule_id: str
    decision: str
    intent_kind: str
    intent_value: Union[str, Tuple[str, ...]]
    progress_kind: str
    progress_value: Optional[str]
    probability: float
    description: str
    heldout_correct: int = 0
    heldout_total: int = 0
    # Optional: cue words that must be ABSENT from task+question for the
    # intent to match (e.g. "no travel mode mentioned").
    intent_none: Tuple[str, ...] = ()
    # Optional: VALID method words for a 'by <word>' / 'on <word>' clause in
    # the task. When set, a clause whose method word is NOT in this list
    # cancels the intent - so ANY non-valid method (not just an enumerated
    # one) is treated as a mode mention instead of "no mode mentioned".
    intent_none_by: Tuple[str, ...] = ()

    def trace(self, case: DecisionCase) -> "RuleTrace":
        """Explain the three matching components without side effects."""
        values: Sequence[str] = (
            self.intent_value
            if isinstance(self.intent_value, (list, tuple))
            else (self.intent_value,)
        )
        if self.intent_kind == "question_word":
            intent = any(v in words(case.question) for v in values)
        elif self.intent_kind == "task_word":
            intent = any(v in words(case.task) for v in values)
        elif self.intent_kind == "task_bigram":
            tokens = words(case.task)
            bigrams = {a + "_" + b for a, b in zip(tokens, tokens[1:])}
            intent = any(v in bigrams for v in values)
        elif self.intent_kind == "mission_kind":
            intent = case.kind in values
        else:
            intent = False
        if intent and self.intent_none:
            seen = set(words(case.task)) | set(words(case.question))
            if any(w in seen for w in self.intent_none):
                intent = False
        if intent and self.intent_none_by:
            valid = set(self.intent_none_by)
            tokens = words(case.task)
            bigrams = {a + "_" + b for a, b in zip(tokens, tokens[1:])}
            for prefix in ("by_", "on_"):
                if any(big.startswith(prefix)
                       and big[len(prefix):] not in valid
                       for big in bigrams):
                    intent = False
                    break

        if self.progress_kind == "last_call":
            progress = bool(case.calls) and case.calls[-1] == self.progress_value
        elif self.progress_kind == "history_has":
            progress = self.progress_value in case.calls
        elif self.progress_kind == "no_calls":
            progress = not case.calls
        else:
            progress = False
        return RuleTrace(self, intent, progress, self.decision in case.options)

    def fires(self, case: DecisionCase) -> bool:
        return self.trace(case).fires


@dataclass(frozen=True)
class RuleTrace:
    """Per-component match result for one rule against one case."""
    rule: AnchorRule
    intent: bool
    progress: bool
    in_options: bool

    @property
    def fires(self) -> bool:
        return self.intent and self.progress and self.in_options


@dataclass(frozen=True)
class Prediction:
    distribution: Tuple[Tuple[str, float], ...]  # raw vote per decision, rule order
    normalized: Tuple[Tuple[str, float], ...]    # raw votes scaled to sum to 1
    chosen: Optional[str]
    confidence: float                            # highest raw vote
    ask_model: bool
    matched: Tuple[AnchorRule, ...]


def decide(case: DecisionCase, rules: Sequence[AnchorRule] = None) -> Optional[AnchorRule]:
    """Return the FIRST firing rule, or None (engine primitive kept from the port)."""
    if rules is None:
        rules = RULES
    for rule in rules:
        if rule.fires(case):
            return rule
    return None


def predict(case: DecisionCase, rules: Sequence[AnchorRule] = None,
            threshold: float = DEFAULT_THRESHOLD) -> Prediction:
    """Aggregate every firing rule into a next-state probability distribution.

    Votes for the same decision are max-aggregated. The gate uses the RAW
    highest vote (not the normalized share): if no rule fires, or the highest
    raw vote is below `threshold`, the engine abstains (ask_model=True) and
    the teacher/model is asked instead. When two DIFFERENT decisions tie at
    the top raw vote the engine has no confident winner either and abstains
    instead of letting JSON rule order silently break the tie. Executes no
    action.
    """
    if rules is None:
        rules = RULES
    matched = tuple(rule for rule in rules if rule.fires(case))
    raw: Dict[str, float] = {}
    for rule in matched:
        if rule.probability > raw.get(rule.decision, -1.0):
            raw[rule.decision] = rule.probability
    total = sum(raw.values())
    normalized = tuple((d, p / total) for d, p in raw.items()) if total > 0 else ()
    chosen = None
    confidence = 0.0
    if raw:
        top = max(raw.values())
        leaders = [d for d, p in raw.items() if p == top]
        if len(leaders) == 1:
            chosen = leaders[0]
            confidence = top
    ask_model = chosen is None or confidence < threshold
    return Prediction(tuple(raw.items()), normalized, chosen, confidence, ask_model, matched)


# ---------------------------------------------------------------------------
# External data loading
# ---------------------------------------------------------------------------

INTENT_KINDS = ("question_word", "task_word", "task_bigram", "mission_kind")
PROGRESS_KINDS = ("last_call", "history_has", "no_calls")


def _load_json(path: str) -> dict:
    try:
        with open(path, encoding="utf-8") as handle:
            data = json.load(handle)
    except (OSError, ValueError) as exc:
        raise ValueError("cannot read {}: {}".format(path, exc)) from exc
    if not isinstance(data, dict):
        raise ValueError("{}: top level must be a JSON object".format(path))
    return data


def _fail(path: str, item: dict, message: str) -> "ValueError":
    entry = item.get("id") if isinstance(item, dict) else None
    return ValueError("{}: entry {!r}: {}".format(path, entry, message))


def _require_str(path: str, item: dict, key: str, allow_empty: bool = False) -> str:
    value = item.get(key)
    if not isinstance(value, str) or (not value and not allow_empty):
        raise _fail(path, item, "field '{}' must be a string{}".format(
            key, "" if allow_empty else " and not empty"))
    return value


def _coerce_intent_value(path: str, item: dict,
                         value: object) -> Union[str, Tuple[str, ...]]:
    if isinstance(value, str) and value:
        return value
    if (isinstance(value, list) and value
            and all(isinstance(v, str) and v for v in value)):
        values = tuple(value)
        return values[0] if len(values) == 1 else values
    raise _fail(path, item, "'intent_value' must be a non-empty string or a "
                "non-empty list of strings")


def load_rules(path: str) -> Tuple[AnchorRule, ...]:
    """Load a rules JSON file; returns the rules in file order."""
    data = _load_json(path)
    raw_rules = data.get("rules")
    if not isinstance(raw_rules, list) or not raw_rules:
        raise ValueError("{}: 'rules' must be a non-empty list".format(path))
    rules = []
    seen_ids = set()
    for item in raw_rules:
        if not isinstance(item, dict):
            raise ValueError("{}: every rule must be an object".format(path))
        rule_id = _require_str(path, item, "id")
        if rule_id in seen_ids:
            raise _fail(path, item, "duplicate rule id {!r}".format(rule_id))
        seen_ids.add(rule_id)
        decision = _require_str(path, item, "decision")
        intent_kind = _require_str(path, item, "intent_kind")
        if intent_kind not in INTENT_KINDS:
            raise _fail(path, item, "unknown intent_kind {!r} (expected one of {})".format(
                intent_kind, ", ".join(INTENT_KINDS)))
        intent_value = _coerce_intent_value(path, item, item.get("intent_value"))
        intent_none = item.get("intent_none", [])
        if (not isinstance(intent_none, list) or
                not all(isinstance(w, str) and w for w in intent_none)):
            raise _fail(path, item, "'intent_none' must be a list of "
                        "non-empty strings")
        intent_none_by = item.get("intent_none_by", [])
        if (not isinstance(intent_none_by, list) or
                not all(isinstance(w, str) and w for w in intent_none_by)):
            raise _fail(path, item, "'intent_none_by' must be a list of "
                        "non-empty strings")
        progress_kind = _require_str(path, item, "progress_kind")
        if progress_kind not in PROGRESS_KINDS:
            raise _fail(path, item, "unknown progress_kind {!r} (expected one of {})".format(
                progress_kind, ", ".join(PROGRESS_KINDS)))
        progress_value = item.get("progress_value")
        if progress_kind == "no_calls":
            if progress_value is not None:
                raise _fail(path, item, "'progress_value' must be null for no_calls")
        elif not isinstance(progress_value, str) or not progress_value:
            raise _fail(path, item, "'progress_value' must be a non-empty string")
        probability = item.get("probability")
        if (isinstance(probability, bool) or not isinstance(probability, (int, float))
                or not 0.0 <= probability <= 1.0):
            raise _fail(path, item, "'probability' must be a number in [0, 1]")
        rules.append(AnchorRule(
            rule_id=rule_id,
            decision=decision,
            intent_kind=intent_kind,
            intent_value=intent_value,
            progress_kind=progress_kind,
            progress_value=progress_value,
            probability=float(probability),
            description=_require_str(path, item, "description"),
            heldout_correct=int(item.get("heldout_correct", 0) or 0),
            heldout_total=int(item.get("heldout_total", 0) or 0),
            intent_none=tuple(intent_none),
            intent_none_by=tuple(intent_none_by),
        ))
    return tuple(rules)


def load_cases(path: str) -> Tuple[DecisionCase, ...]:
    """Load a cases JSON file; returns the cases (expected outcomes included)."""
    data = _load_json(path)
    raw_cases = data.get("cases")
    if not isinstance(raw_cases, list) or not raw_cases:
        raise ValueError("{}: 'cases' must be a non-empty list".format(path))
    cases = []
    for item in raw_cases:
        if not isinstance(item, dict):
            raise ValueError("{}: every case must be an object".format(path))
        case_id = item.get("id")
        if case_id is not None and (not isinstance(case_id, str) or not case_id):
            raise _fail(path, item, "'id' must be a non-empty string or absent")
        task = _require_str(path, item, "task")
        question = _require_str(path, item, "question", allow_empty=True)
        calls = item.get("calls", [])
        options = item.get("options", [])
        if not isinstance(calls, list) or not all(isinstance(c, str) and c for c in calls):
            raise _fail(path, item, "'calls' must be a list of non-empty strings")
        if not isinstance(options, list) or not all(isinstance(o, str) and o for o in options):
            raise _fail(path, item, "'options' must be a list of non-empty strings")
        expected = item.get("expected")
        if expected is not None and not isinstance(expected, str):
            raise _fail(path, item, "'expected' must be a string or absent")
        options_set = frozenset(options)
        if isinstance(expected, str) and expected != ASK_MODEL and expected not in options_set:
            raise _fail(path, item, "expected {!r} is not one of the options".format(expected))
        kind = item.get("kind", "")
        if not isinstance(kind, str):
            raise _fail(path, item, "'kind' must be a string or absent")
        cases.append(DecisionCase(task, question, tuple(calls), options_set,
                                  expected, case_id, kind))
    return tuple(cases)


@dataclass(frozen=True)
class Transition:
    to: str
    op: str
    action: str = ""
    target: str = ""
    find: Optional[dict] = None       # selector resolved at runtime, never a point
    move: Optional[dict] = None       # drag/swipe delta, e.g. {"delta": [0, 126]}
    text: Optional[str] = None        # set_text payload
    key: Optional[str] = None         # press key name
    needs_review: bool = False
    review_reason: str = ""
    # Live-discovered edges may fork any captured state; exempt from the
    # single-parent invariant.
    live_discovered: bool = False
    # Needs a person's yes before it runs (e.g. deleting mail). Sending is
    # outward but runs without a yes (Shira's rule, 2026-11-23).
    approval: bool = False
    # Outward-facing action (e.g. sending an email): runs, then the app's
    # proof check (verify_send) must confirm it.
    outward: bool = False
    # Extra settling time after this action (ms), for slow webview
    # navigations; 0 means the per-op default.
    wait_ms: int = 0


@dataclass(frozen=True)
class GraphState:
    state_id: str
    label: str
    final: bool
    transitions: Tuple[Transition, ...]
    explored: Tuple[str, ...]
    resource_ids: FrozenSet[str]
    # Live-dump identification landmarks: {"kind", "value"} conditions that
    # must all hold (interpreted by the replay driver).
    identify: Tuple[Dict[str, str], ...] = ()
    # Higher priority wins when several states' landmarks match.
    identify_priority: int = 0
    # Live-discovered states may overlay or fork any captured state, so
    # they are exempt from the single-parent invariant.
    live_discovered: bool = False


@dataclass(frozen=True)
class Graph:
    meta: Dict[str, str]
    states: Dict[str, GraphState]


def load_graph(path: str) -> Graph:
    """Load the UI state graph (apps/<app>/graph.json); returns a Graph."""
    data = _load_json(path)
    meta = data.get("meta")
    raw_states = data.get("states")
    if not isinstance(meta, dict):
        raise ValueError("{}: 'meta' must be an object".format(path))
    if not isinstance(raw_states, list) or not raw_states:
        raise ValueError("{}: 'states' must be a non-empty list".format(path))
    states: Dict[str, GraphState] = {}
    for item in raw_states:
        if not isinstance(item, dict):
            raise ValueError("{}: every state must be an object".format(path))
        sid = _require_str(path, item, "id")
        if sid in states:
            raise _fail(path, item, "duplicate state id {!r}".format(sid))
        transitions = []
        for tr in item.get("transitions", []):
            if not isinstance(tr, dict):
                raise ValueError("{}: state {}: every transition must be an object".format(
                    path, sid))
            if "point" in tr or "raw_adb" in tr:
                raise ValueError(
                    "{}: state {}: transitions must not carry 'point'/'raw_adb' "
                    "(selectors only, resolved at runtime)".format(path, sid))
            transitions.append(Transition(
                to=_require_str(path, tr, "to"),
                op=_require_str(path, tr, "op"),
                action=tr.get("action", ""),
                target=tr.get("target", ""),
                find=tr.get("find"),
                move=tr.get("move"),
                text=tr.get("text"),
                key=tr.get("key"),
                needs_review=bool(tr.get("needs_review", False)),
                review_reason=tr.get("review_reason", ""),
                live_discovered=bool(tr.get("live_discovered", False)),
                approval=bool(tr.get("approval", False)),
                outward=bool(tr.get("outward", False)),
                wait_ms=int(tr.get("wait_ms", 0) or 0),
            ))
        explored = item.get("explored", [])
        if not isinstance(explored, list) or not all(isinstance(e, str) for e in explored):
            raise _fail(path, item, "'explored' must be a list of strings")
        signature = item.get("signature") or {}
        resource_ids = signature.get("resource_ids", [])
        if not isinstance(resource_ids, list):
            raise _fail(path, item, "'signature.resource_ids' must be a list")
        identify = item.get("identify", {"priority": 0, "conditions": []})
        if (not isinstance(identify, dict) or "conditions" not in identify
                or not isinstance(identify["conditions"], list)
                or not all(isinstance(c, dict) and "kind" in c and "value" in c
                           for c in identify["conditions"])):
            raise _fail(path, item, "'identify' must be an object with a "
                        "'conditions' list of {kind, value} objects")
        priority = identify.get("priority", 0)
        if isinstance(priority, bool) or not isinstance(priority, (int, float)):
            raise _fail(path, item, "'identify.priority' must be a number")
        states[sid] = GraphState(
            state_id=sid,
            label=_require_str(path, item, "label"),
            final=bool(item.get("final", False)),
            transitions=tuple(transitions),
            explored=tuple(explored),
            resource_ids=frozenset(resource_ids),
            identify=tuple(dict(c) for c in identify["conditions"]),
            identify_priority=int(priority),
            live_discovered=bool(item.get("live_discovered", False)),
        )
    return Graph(meta=dict(meta), states=states)


def validate_data(graph: Graph, rules: Sequence[AnchorRule],
                  cases: Sequence[DecisionCase]) -> None:
    """Cross-check rules/cases against the graph; raises ValueError on drift."""
    problems = []
    allowed = set(graph.states) | {FINISH}
    for rule in rules:
        if rule.decision not in allowed:
            problems.append("rule {!r}: decision {!r} is not a graph state".format(
                rule.rule_id, rule.decision))
        if rule.progress_kind != "no_calls" and rule.progress_value not in allowed:
            problems.append("rule {!r}: progress {!r} is not a graph state".format(
                rule.rule_id, rule.progress_value))
        if (rule.progress_kind == "last_call"
                and rule.progress_value in graph.states
                and rule.decision != FINISH
                and rule.decision not in {
                    t.to for t in graph.states[rule.progress_value].transitions}):
            problems.append(
                "rule {!r}: decision {!r} is not a transition of its "
                "progress state {}".format(
                    rule.rule_id, rule.decision, rule.progress_value))
    for case in cases:
        for call in case.calls:
            if call not in allowed:
                problems.append("case {!r}: call {!r} is not a graph state".format(
                    case.case_id or case.task, call))
        if case.calls:
            current = case.calls[-1]
            if current in graph.states:
                children = {t.to for t in graph.states[current].transitions}
                extra = case.options - children - {FINISH}
                if extra:
                    problems.append(
                        "case {!r}: options {} are not transitions of {} "
                        "(children: {})".format(case.case_id or case.task,
                                                sorted(extra), current,
                                                sorted(children)))
    if problems:
        raise ValueError("data/graph drift:\n  " + "\n  ".join(problems))


# ---------------------------------------------------------------------------
# Display, benchmark, tests
# ---------------------------------------------------------------------------

def _transition_summary(graph: Graph, current: Optional[str], decision: str) -> str:
    if decision == FINISH:
        return "goal reached (stay)"
    if current is None or current not in graph.states:
        return ""
    for tr in graph.states[current].transitions:
        if tr.to == decision:
            note = " [NEEDS REVIEW]" if tr.needs_review else ""
            return "{}{} {}".format(tr.op, note, tr.target[:48])
    return "(not a transition of {})".format(current)


def show_case(index: int, case: DecisionCase, rules: Sequence[AnchorRule],
              threshold: float, graph: Graph) -> None:
    # Same 200-evaluation sampling pattern as the APK, including Python overhead.
    durations = []
    prediction = Prediction((), (), None, 0.0, True, ())
    for _ in range(200):
        start = time.perf_counter_ns()
        prediction = predict(case, rules, threshold)
        durations.append(time.perf_counter_ns() - start)
    state = case.calls[-1] if case.calls else None
    print("\nCase {}: {}".format(index, case.task))
    print("  Question: {}".format(case.question or "(none)"))
    print("  History: {}".format(" -> ".join(case.calls) or "(none)"))
    if state is not None and state in graph.states:
        print("  Current state: {} - {}".format(state, graph.states[state].label))
    print("  Available next states: {}".format(", ".join(sorted(case.options)) or "(none)"))
    for rule in prediction.matched:
        print("  Matched {} (p={:.0%}): {}".format(rule.rule_id, rule.probability,
                                                   rule.description))
    if prediction.matched:
        print("  Next-state probabilities (raw -> normalized):")
        normalized = dict(prediction.normalized)
        for decision, probability in prediction.distribution:
            label = graph.states[decision].label if decision in graph.states else ""
            suffix = " - " + label if label else ""
            summary = _transition_summary(graph, state, decision)
            print("    {:<10} {:>6.1%} -> {:>6.1%}{}{}".format(
                decision, probability, normalized.get(decision, 0.0), suffix,
                " | " + summary if summary else ""))
    if prediction.ask_model:
        if prediction.chosen is None:
            reason = "no rule fired"
        else:
            reason = "max vote {:.1%} < threshold {:.1%}".format(
                prediction.confidence, threshold)
        print("  -> ASK MODEL ({})".format(reason))
    else:
        print("  -> DECISION: {} ({:.1%} >= threshold {:.1%})".format(
            prediction.chosen, prediction.confidence, threshold))
    if case.expected is not None:
        actual = ASK_MODEL if prediction.ask_model else prediction.chosen
        print("  Expected: {} -> {}".format(case.expected,
                                            "MATCH" if actual == case.expected else "MISMATCH"))
    print("  Measured Python rule evaluation: {:.2f} us (median of 200)".format(
        statistics.median(durations) / 1000))


def benchmark(rules: Sequence[AnchorRule], cases: Sequence[DecisionCase],
              threshold: float, iterations: int, teacher_ms: float) -> None:
    hits = 0
    start = time.perf_counter_ns()
    for i in range(iterations):
        if not predict(cases[i % len(cases)], rules, threshold).ask_model:
            hits += 1
    total_ms = (time.perf_counter_ns() - start) / 1_000_000
    per_ms = total_ms / iterations
    # Sequential-wait toy model, not measured teacher performance:
    baseline_ms = iterations * teacher_ms
    hybrid_ms = total_ms + (iterations - hits) * teacher_ms
    print("\nBenchmark: {:,} decisions cycling over {} cases".format(iterations, len(cases)))
    print("  Threshold: {:.0%} (below this the model is asked)".format(threshold))
    print("  Measured local loop: {:.2f} ms total; {:.2f} us/decision".format(
        total_ms, per_ms * 1000))
    print("  Local decisions: {:,}/{:,} ({:.1f}%); model fallbacks: {:,}".format(
        hits, iterations, 100 * hits / iterations, iterations - hits))
    print("  Illustrative hit rate only; probabilities are hand-assigned, not measured.")
    print("  SIMULATED teacher latency: {:g} ms/call; teacher calls made: 0".format(teacher_ms))
    print("  Hypothetical all-teacher sequential wait: {:.2f} s".format(baseline_ms / 1000))
    print("  Hypothetical rules + fallback wait: {:.2f} s".format(hybrid_ms / 1000))
    print("  Hypothetical net wait saved: {:.2f} s".format((baseline_ms - hybrid_ms) / 1000))
    print("  Includes rule-loop cost for ALL decisions, including abstentions.")
    print("  No GPU, energy, FLOP, or actual teacher-time savings measured.")


def _case_for_rule(rule: AnchorRule) -> DecisionCase:
    """Build a minimal case that must fire exactly this rule (test helper)."""
    values = (rule.intent_value if isinstance(rule.intent_value, (list, tuple))
              else (rule.intent_value,))
    first = values[0]
    task = ""
    question = ""
    if rule.intent_kind == "question_word":
        question = "x " + first + " y"
    elif rule.intent_kind == "task_word":
        task = "x " + first + " y"
    elif rule.intent_kind == "task_bigram":
        task = first.replace("_", " ")
    kind = first if rule.intent_kind == "mission_kind" else ""
    calls: Tuple[str, ...] = ()
    if rule.progress_kind in ("last_call", "history_has"):
        calls = (rule.progress_value or "",)
    return DecisionCase(task, question, calls, frozenset((rule.decision,)), kind=kind)


def self_test(rules: Tuple[AnchorRule, ...], cases: Tuple[DecisionCase, ...],
              graph: Graph, threshold: float) -> None:
    import unittest

    def mini_rule(decision: str = FINISH, intent_kind: str = "task_word",
                  intent_value: Union[str, Tuple[str, ...]] = "car",
                  progress_kind: str = "no_calls",
                  progress_value: Optional[str] = None,
                  probability: float = 0.5) -> AnchorRule:
        return AnchorRule("t", decision, intent_kind, intent_value, progress_kind,
                          progress_value, probability, "mini rule")

    class Tests(unittest.TestCase):
        def test_every_rule_fires_on_its_own_pattern_and_obeys_option_gate(self):
            for rule in rules:
                with self.subTest(rule=rule.rule_id or rule.description):
                    case = _case_for_rule(rule)
                    self.assertTrue(rule.fires(case))
                    self.assertFalse(rule.fires(replace(case, options=frozenset())))

        def test_case_expected_outcomes(self):
            for case in cases:
                if case.expected is None:
                    continue
                with self.subTest(task=case.case_id or case.task):
                    prediction = predict(case, rules, threshold)
                    actual = ASK_MODEL if prediction.ask_model else prediction.chosen
                    self.assertEqual(actual, case.expected)

        def test_exact_tie_abstains(self):
            # two DIFFERENT decisions tied at the top raw vote have no
            # confident winner; the engine must abstain, not let rule order
            # silently break the tie
            r1 = mini_rule(decision="s9", intent_kind="task_word",
                           intent_value="x", probability=0.9)
            r2 = mini_rule(decision="finish", intent_kind="task_word",
                           intent_value="y", probability=0.9)
            case = DecisionCase("x y", "", (), frozenset(("s9", FINISH)))
            self.assertTrue(predict(case, (r1, r2), threshold).ask_model)

        def test_graph_transition_targets_exist(self):
            ids = set(graph.states)
            for sid, state in graph.states.items():
                for tr in state.transitions:
                    self.assertIn(tr.to, ids, "{} -> {!r} missing".format(sid, tr.to))

        # No single-parent rule: a real app screen (e.g. Gmail's inbox) is
        # reached from several others, and forcing a tree made us copy screens.

        def test_graph_alternatives_differ(self):
            # Several transitions to one state are alternatives, tried in order
            # (tap the suggestion, else press Enter); two identical ones are a
            # copy-paste slip.
            for sid, state in graph.states.items():
                seen = Counter((tr.to, tr.op, json.dumps(tr.find, sort_keys=True), tr.key)
                               for tr in state.transitions)
                same = [k for k, v in seen.items() if v > 1]
                self.assertFalse(same, "{} repeats a transition: {}".format(sid, same))

        def test_graph_final_states_have_no_transitions(self):
            for sid, state in graph.states.items():
                self.assertFalse(state.final and state.transitions,
                                 "final state {} has transitions".format(sid))

        def test_click_transitions_have_selector_or_review(self):
            for sid, state in graph.states.items():
                for tr in state.transitions:
                    if tr.op == "click":
                        self.assertTrue(tr.find is not None or tr.needs_review,
                                        "{} -> {} click has neither selector "
                                        "nor review flag".format(sid, tr.to))

        def test_rules_and_cases_align_with_graph(self):
            validate_data(graph, rules, cases)  # raises on drift

        def test_token_is_not_substring_and_case_insensitive(self):
            rule = mini_rule(decision="s2", intent_kind="task_word", intent_value="car")
            self.assertFalse(rule.fires(DecisionCase("scar", "", (), frozenset(("s2",)))))
            self.assertTrue(rule.fires(DecisionCase("drive by CAR", "", (), frozenset(("s2",)))))

        def test_bigram_must_be_adjacent(self):
            rule = mini_rule(decision="s11", intent_kind="task_bigram", intent_value="on_foot")
            self.assertFalse(rule.fires(DecisionCase("on my foot", "", (), frozenset(("s11",)))))
            self.assertTrue(rule.fires(DecisionCase("go on foot", "", (), frozenset(("s11",)))))

        def test_last_call_is_not_any_history(self):
            rule = mini_rule(decision="x", progress_kind="last_call", progress_value="s9")
            self.assertTrue(rule.fires(DecisionCase("car", "", ("s1", "s9"), frozenset(("x",)))))
            self.assertFalse(rule.fires(DecisionCase("car", "", ("s9", "s1"), frozenset(("x",)))))

        def test_history_has_can_be_anywhere(self):
            rule = mini_rule(decision="x", progress_kind="history_has", progress_value="refund")
            self.assertTrue(rule.fires(DecisionCase("car", "", ("refund", "get_orders"),
                                                   frozenset(("x",)))))
            self.assertFalse(rule.fires(DecisionCase("car", "", ("get_orders",),
                                                    frozenset(("x",)))))

        def test_no_calls_progress(self):
            rule = mini_rule(decision="x", progress_kind="no_calls")
            self.assertTrue(rule.fires(DecisionCase("car", "", (), frozenset(("x",)))))
            self.assertFalse(rule.fires(DecisionCase("car", "", ("s1",), frozenset(("x",)))))

        def test_decide_returns_first_matching_rule(self):
            first = mini_rule(decision="yes", intent_kind="question_word",
                              intent_value="get_orders", progress_kind="last_call",
                              progress_value="find_user")
            second = mini_rule(decision="no", intent_kind="question_word",
                               intent_value="order_id", progress_kind="last_call",
                               progress_value="find_user")
            case = DecisionCase("", "get_orders order_id", ("find_user",),
                                frozenset(("yes", "no")))
            self.assertIs(decide(case, (first, second)), first)

        def test_threshold_gate_boundary(self):
            below = mini_rule(probability=threshold - 0.01)
            at = mini_rule(probability=threshold)
            case = DecisionCase("car", "", (), frozenset((FINISH,)))
            self.assertTrue(predict(case, (below,), threshold).ask_model)
            self.assertFalse(predict(case, (at,), threshold).ask_model)

        def test_votes_max_aggregate_and_normalize(self):
            r1 = mini_rule(decision="s10", intent_kind="task_word", intent_value="a",
                           probability=0.7)
            r2 = mini_rule(decision="s10", intent_kind="task_word", intent_value="b",
                           probability=0.8)
            r3 = mini_rule(decision="s11", intent_kind="task_word", intent_value="a",
                           probability=0.6)
            case = DecisionCase("a b", "", (), frozenset(("s10", "s11")))
            prediction = predict(case, (r1, r2, r3), threshold)
            self.assertEqual(dict(prediction.distribution), {"s10": 0.8, "s11": 0.6})
            self.assertAlmostEqual(sum(p for _, p in prediction.normalized), 1.0)
            self.assertEqual(prediction.chosen, "s10")

        def test_intent_none_by_blocks_unknown_method(self):
            rule = AnchorRule("t", FINISH, "task_word", "navigate",
                              "last_call", "s9", 0.8, "no-mode default",
                              intent_none_by=("car", "bus", "walk", "foot",
                                              "bicycle"))

            def case(task):
                return DecisionCase(task, "", ("s9",), frozenset((FINISH,)))

            self.assertTrue(rule.fires(case("navigate from A to B")))
            self.assertTrue(rule.fires(case("navigate from A to B by car")))
            self.assertTrue(rule.fires(case("navigate from A to B by bus")))
            self.assertFalse(rule.fires(case("navigate from A to B by spaceship")))
            self.assertFalse(rule.fires(case("navigate from A to B by rocket")))
            self.assertFalse(rule.fires(case("navigate from A to B on Monday")))
            self.assertTrue(rule.fires(case("navigate from A to B on foot")))

    result = unittest.TextTestRunner(verbosity=2).run(
        unittest.defaultTestLoader.loadTestsFromTestCase(Tests))
    if not result.wasSuccessful():
        raise SystemExit(1)


def main() -> None:
    import math
    parser = argparse.ArgumentParser(description=__doc__,
                                     formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--app", default=DEFAULT_APP,
                        help="app data folder under apps/ (default: %(default)s; "
                             "available: {})".format(", ".join(sorted(
                                 d for d in os.listdir(APPS_DIR)
                                 if os.path.isdir(os.path.join(APPS_DIR, d))))))
    parser.add_argument("--rules", help="rules JSON (default: apps/<app>/rules.json)")
    parser.add_argument("--cases", help="cases JSON (default: apps/<app>/cases.json)")
    parser.add_argument("--graph", help="UI state graph JSON "
                                        "(default: apps/<app>/graph.json)")
    parser.add_argument("--threshold", type=float, default=DEFAULT_THRESHOLD,
                        help="confidence threshold in [0, 1] (default: %(default)s)")
    parser.add_argument("--case", type=int, help="show just one case, 1..N")
    parser.add_argument("--list-rules", action="store_true",
                        help="list the loaded rules and exit")
    parser.add_argument("--iterations", type=int, default=10000,
                        help="benchmark decisions (default: 10000)")
    parser.add_argument("--teacher-ms", type=float, default=400,
                        help="SIMULATED teacher latency, ms (default: 400)")
    parser.add_argument("--self-test", action="store_true",
                        help="run deterministic rule checks on the loaded data and exit")
    args = parser.parse_args()
    if args.iterations < 1:
        parser.error("--iterations must be positive")
    if not math.isfinite(args.teacher_ms) or args.teacher_ms < 0:
        parser.error("--teacher-ms must be finite and nonnegative")
    if not math.isfinite(args.threshold) or not 0.0 <= args.threshold <= 1.0:
        parser.error("--threshold must be a finite number in [0, 1]")

    paths = app_paths(args.app)
    args.rules = args.rules or paths["rules"]
    args.cases = args.cases or paths["cases"]
    args.graph = args.graph or paths["graph"]

    global RULES, CASES, GRAPH
    RULES = load_rules(args.rules)
    CASES = load_cases(args.cases)
    GRAPH = load_graph(args.graph)
    validate_data(GRAPH, RULES, CASES)
    if args.case is not None and not 1 <= args.case <= len(CASES):
        parser.error("--case must be in 1..{} ({} cases loaded)".format(
            len(CASES), len(CASES)))

    if args.self_test:
        self_test(RULES, CASES, GRAPH, args.threshold)
        return
    if args.list_rules:
        for i, rule in enumerate(RULES, 1):
            evidence = ""
            if rule.heldout_total:
                evidence = " [historical {}/{}]".format(
                    rule.heldout_correct, rule.heldout_total)
            print("R{} ({}): p={:.2f} {}{}".format(
                i, rule.rule_id, rule.probability, rule.description, evidence))
        print("Threshold (below this the model is asked): {:.0%}".format(args.threshold))
        return
    print("Decision Anchors Demo - data-driven Python port of Android 0.1.0")
    print("Graph:  {} ({} states, {} transitions)".format(
        args.graph, len(GRAPH.states),
        sum(len(s.transitions) for s in GRAPH.states.values())))
    print("Rules:  {} ({} rules)".format(args.rules, len(RULES)))
    print("Cases:  {} ({} cases)".format(args.cases, len(CASES)))
    print("Semantics: rules vote on next states; highest raw vote >= {:.0%} decides,".format(
        args.threshold))
    print("           otherwise ASK MODEL. No action is executed. Probabilities are illustrative.")
    indices = [args.case] if args.case else range(1, len(CASES) + 1)
    for i in indices:
        show_case(i, CASES[i - 1], RULES, args.threshold, GRAPH)
    benchmark(RULES, CASES, args.threshold, args.iterations, args.teacher_ms)


if __name__ == "__main__":
    main()
