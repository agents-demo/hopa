package com.hopa.catalog.routing

import com.hopa.contracts.routing.RoutePreference

/**
 * Lexical app routing: the goal names an app, or names a task an app can do.
 *
 * Ranking is honest about what it knows. An app the person named wins over a
 * task guess. A task guess only considers installed apps first; a website is the
 * fallback when no app on the phone handles the task, and a store page is the
 * last resort when the catalogue names an app that is not installed.
 *
 * When two launchable apps fit equally and the person has no earlier choice, the
 * router refuses to pick one: [RouteMatch.choices] carries both and the hint asks
 * the person. That is the only case where routing returns no target.
 */
object AppRouter {
    private val GENERIC = setOf(
        "app", "apps", "web", "www", "site", "website", "browser", "phone",
        "open", "use", "应用", "网站", "网页", "浏览器", "打开", "使用",
    )

    fun route(
        goal: String,
        targets: List<RouteTarget>,
        preferences: List<RoutePreference> = emptyList(),
    ): RouteMatch {
        val text = goal.trim().lowercase()
        if (text.isEmpty()) {
            return RouteMatch(target = null, score = -1, term = "")
        }
        val candidates = targets.mapNotNull { target ->
            val scored = score(target, text)
            if (scored.score <= 0) {
                null
            } else {
                Candidate(target, scored.score, scored.term, scored.named)
            }
        }
        if (candidates.isEmpty()) {
            return RouteMatch(target = null, score = -1, term = "")
        }

        val task = TaskClass.of(text)
        val named = candidates.filter { it.named }
        if (named.isNotEmpty()) {
            // The goal itself names these apps, so usage memory stays out of it.
            // An installed app still wins over a website with the same name.
            val installedApps = named.filter { it.target.kind == "app" && canOpen(it.target) }
            val pool = installedApps.ifEmpty { named }
            return choose(pool, preferred = null, task = null, fallback = Fallback.NONE)
        }
        val pool = taskPool(candidates)
        val preference = preferred(pool, task, preferences)
        val fallback = when {
            pool.any { it.target.kind == "app" && canOpen(it.target) } -> Fallback.NONE
            pool.any { canOpen(it.target) } -> Fallback.WEB
            else -> Fallback.STORE
        }
        return choose(pool, preference, task, fallback)
    }

    private data class Candidate(
        val target: RouteTarget,
        val score: Int,
        val term: String,
        /** The goal contains this app's name, alias, domain or package. */
        val named: Boolean,
    )

    private data class Scored(val score: Int, val term: String, val named: Boolean)

    private enum class Fallback { NONE, WEB, STORE }

    private fun choose(
        pool: List<Candidate>,
        preferred: Pair<Candidate, RoutePreference>?,
        task: TaskClass?,
        fallback: Fallback,
    ): RouteMatch {
        if (preferred != null) {
            val (candidate, preference) = preferred
            val label = task?.label ?: preference.task
            val times = if (preference.count > 1) " (${preference.count}x)" else ""
            return RouteMatch(
                target = candidate.target,
                score = candidate.score,
                term = candidate.term,
                reason = "Using ${candidate.target.display} because it was used for " +
                    "$label before$times.",
                preferred = true,
            )
        }
        val top = pool.maxOf { it.score }
        val best = pool.filter { it.score == top }
        val ready = best.filter { canOpen(it.target) }
        if (ready.size > 1) {
            return RouteMatch(
                target = null,
                score = top,
                term = best.first().term,
                reason = "Two installed apps fit this task: " +
                    ready.joinToString(" and ") { it.target.display } + ".",
                choices = ready.map { it.target },
            )
        }
        val chosen = ready.firstOrNull() ?: best.first()
        return RouteMatch(
            target = chosen.target,
            score = chosen.score,
            term = chosen.term,
            reason = reasonFor(chosen, task, fallback),
        )
    }

    /**
     * Task guesses never skip an installed app for a website, and never offer a
     * website when the phone can already do the task.
     */
    private fun taskPool(candidates: List<Candidate>): List<Candidate> {
        val readyApps = candidates.filter { it.target.kind == "app" && canOpen(it.target) }
        if (readyApps.isNotEmpty()) {
            return readyApps
        }
        val readySites = candidates.filter { it.target.kind != "app" && canOpen(it.target) }
        if (readySites.isNotEmpty()) {
            return readySites
        }
        val missingApps = candidates.filter {
            it.target.kind == "app" &&
                (it.target.bundle.isNotBlank() || it.target.target.isNotBlank())
        }
        if (missingApps.isNotEmpty()) {
            return missingApps
        }
        return candidates
    }

    private fun preferred(
        pool: List<Candidate>,
        task: TaskClass?,
        preferences: List<RoutePreference>,
    ): Pair<Candidate, RoutePreference>? {
        if (task == null || preferences.isEmpty()) {
            return null
        }
        val forTask = preferences
            .filter { it.task.equals(task.label, ignoreCase = true) }
            .sortedByDescending { it.lastUsed }
        for (preference in forTask) {
            val hit = pool.firstOrNull {
                packageOf(it.target).equals(preference.packageName, ignoreCase = true)
            }
            if (hit != null) {
                return hit to preference
            }
        }
        return null
    }

    private fun packageOf(target: RouteTarget): String =
        target.bundle.ifBlank { target.target }

    private fun reasonFor(candidate: Candidate, task: TaskClass?, fallback: Fallback): String {
        return when {
            fallback == Fallback.WEB ->
                "No installed app handles this task, so ${candidate.target.display} " +
                    "is the web fallback."
            fallback == Fallback.STORE ->
                "${candidate.target.display} is not installed; its store page is the " +
                    "only way to open it here."
            task != null ->
                "Using ${candidate.target.display} because it is the best match for " +
                    "this ${task.label} task."
            else -> ""
        }
    }

    private fun score(target: RouteTarget, text: String): Scored {
        var best = -1
        var term = ""
        var named = false
        val terms = listOf(target.display, target.name) + target.aliases
        for (raw in terms) {
            val value = raw.trim().lowercase()
            if (value.length < 2 || value in GENERIC) {
                continue
            }
            if (value.all { it.isDigit() } && value.length < 3) {
                continue
            }
            if (containsTerm(text, value) && value.length > best) {
                best = value.length
                term = value
                named = true
            }
        }
        for (domain in target.domains) {
            val value = normaliseHost(domain)
            if (value.length >= 3 && text.contains(value) && value.length > best) {
                best = value.length
                term = value
                named = true
            }
        }
        val bundle = target.bundle.lowercase()
        if (bundle.length >= 3 && text.contains(bundle) && bundle.length > best) {
            best = bundle.length
            term = bundle
            named = true
        }
        val hint = TaskHints.forGoal(text)
        if (hint != null) {
            val task = TaskHints.score(target, hint)
            if (task > best) {
                best = task
                term = hint.id
            }
        }
        return Scored(score = if (best < 0) 0 else best, term = term, named = named)
    }

    private fun containsTerm(text: String, term: String): Boolean {
        var from = 0
        while (true) {
            val index = text.indexOf(term, from)
            if (index < 0) {
                return false
            }
            val before = if (index > 0) text[index - 1] else null
            val after = if (index + term.length < text.length) text[index + term.length] else null
            val leftOk = !isAsciiAlnum(term.first()) || before == null || !isAsciiAlnum(before)
            val rightOk = !isAsciiAlnum(term.last()) || after == null || !isAsciiAlnum(after)
            if (leftOk && rightOk) {
                return true
            }
            from = index + 1
        }
    }

    private fun isAsciiAlnum(value: Char): Boolean = value in 'a'..'z' || value in '0'..'9'

    private fun normaliseHost(value: String): String = value.trim().lowercase().removePrefix("www.")

    private fun canOpen(target: RouteTarget): Boolean =
        target.bundle.isNotEmpty() || target.domains.isNotEmpty()
}
