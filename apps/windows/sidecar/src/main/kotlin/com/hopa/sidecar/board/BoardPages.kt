package com.hopa.sidecar.board

import com.hopa.board.board.BoardJson
import com.hopa.board.engine.BoardEngine
import com.hopa.board.model.Activity
import com.hopa.board.model.BoardState
import com.hopa.board.model.Item
import com.hopa.board.model.ItemStatus
import com.hopa.board.model.Ownership
import com.hopa.board.model.Scope
import com.hopa.board.preferences.PreferencesNamespace
import com.hopa.board.rules.RulesNamespace
import com.hopa.board.scope.MemberViews
import com.hopa.board.shopping.ShoppingItem
import com.hopa.board.shopping.ShoppingStore
import com.hopa.board.shopping.ShoppingView
import com.hopa.board.time.BoardClock
import com.hopa.board.time.Occurrences
import com.hopa.board.preferences.Preference
import com.hopa.board.rules.Rule
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * The view model of one board page, computed here from `core/board` (WD1): the window draws it and
 * decides nothing. Every page carries the frame (member, scopes, roster, update state); each adds its
 * own part. Board content is in it, for this device's own screen only: never logged.
 *
 * Pages: `myDay` (today's occurrences and this member's open items), `group` (the roster and every
 * item), `calendar` (occurrences over seven days from `from`), `shopping`, `rules`, `preferences`,
 * `activity`.
 */
object BoardPages {
    val NAMES = listOf("myDay", "group", "calendar", "shopping", "rules", "preferences", "activity")
    private const val DAY_MS = 24 * 60 * 60 * 1000L
    private const val WEEK_DAYS = 7L
    private const val ACTIVITY_LIMIT = 200

    fun page(name: String, engine: BoardEngine, nowMs: Long, from: String? = null): JsonObject? {
        if (name !in NAMES) return null
        val state = engine.view
        val me = engine.snapshot().memberId
        val view = MemberViews.viewFor(state, me)
        val zone = state.group.timezone
        val today = BoardClock.localParts(nowMs, zone).date
        return buildJsonObject {
            put("page", name)
            put("memberId", me)
            put("today", today)
            put("timezone", zone)
            put("scopes", JsonArray(engine.scopes.map { JsonPrimitive(it.wire) }))
            put("updateRequired", engine.updateRequired)
            put("keptAside", JsonArray(engine.keptAside.sorted().map(::JsonPrimitive)))
            put("pending", engine.outbox().size)
            put("members", members(state))
            val items = view?.items.orEmpty()
            when (name) {
                "myDay" -> {
                    val start = BoardClock.zonedToUtc(today, "00:00", zone)
                    val all = items.map { it.scope to it.item }
                    val occurring = occurrences(all, start, start + DAY_MS, zone)
                    val todayIds = occurring.map { (it as JsonObject).getValue("itemId").let { id -> (id as JsonPrimitive).content } }.toSet()
                    put("occurrences", occurring)
                    // This member's open items, and every item that happens today (to show its title).
                    put("items", itemsJson(all.filter { (_, item) -> (mine(item, me) && live(item)) || item.id in todayIds }))
                }
                "group" -> put("items", itemsJson(items.map { it.scope to it.item }))
                "calendar" -> {
                    val first = from?.takeIf { DATE.matches(it) } ?: today
                    val start = BoardClock.zonedToUtc(first, "00:00", zone)
                    val end = BoardClock.zonedToUtc(BoardClock.addDays(first, WEEK_DAYS), "00:00", zone)
                    put("from", first)
                    put("occurrences", occurrences(items.map { it.scope to it.item }, start, end, zone))
                    put("items", itemsJson(items.map { it.scope to it.item }))
                }
                "shopping" -> put("lists", perScope(engine) { scope, partition ->
                    val lists = ShoppingView.of(partition)
                    buildJsonObject {
                        put("scope", scope.wire)
                        put("stores", BoardJson.json.encodeToJsonElement(ListSerializer(ShoppingStore.serializer()), lists.stores))
                        put("items", BoardJson.json.encodeToJsonElement(ListSerializer(ShoppingItem.serializer()), lists.items))
                    }
                })
                "rules" -> put("rules", perScope(engine) { scope, partition ->
                    buildJsonObject {
                        put("scope", scope.wire)
                        put("rules", BoardJson.json.encodeToJsonElement(ListSerializer(Rule.serializer()), RulesNamespace.of(partition.ns?.get(RulesNamespace.NAME))))
                    }
                })
                "preferences" -> put("preferences", perScope(engine) { scope, partition ->
                    buildJsonObject {
                        put("scope", scope.wire)
                        put(
                            "preferences",
                            BoardJson.json.encodeToJsonElement(
                                ListSerializer(Preference.serializer()),
                                PreferencesNamespace.of(partition.ns?.get(PreferencesNamespace.NAME)),
                            ),
                        )
                    }
                })
                "activity" -> put(
                    "activity",
                    buildJsonArray {
                        view?.activity.orEmpty().takeLast(ACTIVITY_LIMIT).asReversed().forEach { scoped ->
                            add(
                                JsonObject(
                                    (BoardJson.json.encodeToJsonElement(Activity.serializer(), scoped.activity) as JsonObject) +
                                        ("scope" to JsonPrimitive(scoped.scope.wire)),
                                ),
                            )
                        }
                    },
                )
            }
        }
    }

    /** The roster as screens show it: whether each member holds `board.private` (D17); the screen names it. */
    fun members(state: BoardState): JsonArray = buildJsonArray {
        state.group.members.forEach { member ->
            add(
                buildJsonObject {
                    put("id", member.id)
                    put("name", member.name)
                    put("holdsPrivate", member.holdsPrivate)
                    put("hasAccount", member.hasAccount)
                    put("permissions", JsonArray(member.permissions.map(::JsonPrimitive)))
                },
            )
        }
    }

    private fun mine(item: Item, me: String): Boolean =
        (item.ownership as? Ownership.Assigned)?.ownerId == me || me in item.forMemberIds

    private fun live(item: Item): Boolean = item.status != ItemStatus.DONE && item.status != ItemStatus.CANCELLED

    private fun itemsJson(items: List<Pair<Scope, Item>>): JsonArray = buildJsonArray {
        items.forEach { (scope, item) -> add(itemJson(scope, item)) }
    }

    private fun itemJson(scope: Scope, item: Item): JsonElement =
        JsonObject((BoardJson.json.encodeToJsonElement(Item.serializer(), item) as JsonObject) + ("scope" to JsonPrimitive(scope.wire)))

    private fun occurrences(items: List<Pair<Scope, Item>>, fromMs: Long, toMs: Long, zone: String): JsonArray {
        val all = items.flatMap { (scope, item) -> Occurrences.of(item, fromMs, toMs, zone).map { Triple(scope, item, it) } }
            .sortedWith(compareBy({ it.third.start }, { it.second.id }))
        return buildJsonArray {
            all.forEach { (scope, item, occurrence) ->
                add(
                    buildJsonObject {
                        put("itemId", item.id)
                        put("scope", scope.wire)
                        put("date", occurrence.date)
                        put("start", occurrence.start)
                        occurrence.end?.let { put("end", it) }
                    },
                )
            }
        }
    }

    private fun perScope(engine: BoardEngine, part: (Scope, com.hopa.board.model.Partition) -> JsonObject): JsonArray = buildJsonArray {
        for (scope in Scope.entries) {
            val partition = engine.view.partition(scope) ?: continue
            add(part(scope, partition))
        }
    }

    private val DATE = Regex("\\d{4}-\\d{2}-\\d{2}")
}
