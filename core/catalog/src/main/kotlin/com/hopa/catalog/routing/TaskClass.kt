package com.hopa.catalog.routing

/**
 * The task family a goal belongs to, used to remember which app the person
 * chose last time ("taxi → Uber"). Unknown goals get no class, so HOPA never
 * builds a preference out of a one-off sentence.
 *
 * Matching is keyword-based and deliberately small: a wrong class is worse than
 * no memory, and the person can always pick another app.
 */
enum class TaskClass(val label: String) {
    TAXI("taxi"),
    FOOD("food"),
    GROCERY("groceries"),
    HOTEL("hotel"),
    FLIGHT("flight"),
    CALENDAR("calendar"),
    MESSAGE("message"),
    MUSIC("music"),
    NAVIGATION("navigation"),
    NOTES("notes"),
    REMINDER("reminder"),
    PHOTO("photo"),
    FILES("files"),
    SHOP("shopping"),
    ;

    companion object {
        private val keywords: Map<TaskClass, List<String>> by lazy {
            entries.associateWith { TaskKeywords[it.name.lowercase()] }
        }

        /** The words this class matches; tests and screens read the same data. */
        fun keywords(task: TaskClass): List<String> = keywords[task].orEmpty()

        /** The best class for [goal], or null when no keyword matches. */
        fun of(goal: String): TaskClass? {
            val text = goal.lowercase()
            var best: TaskClass? = null
            var bestLength = 0
            for ((task, words) in keywords) {
                for (word in words) {
                    if (word.length > bestLength && text.contains(word)) {
                        best = task
                        bestLength = word.length
                    }
                }
            }
            return best
        }
    }
}
