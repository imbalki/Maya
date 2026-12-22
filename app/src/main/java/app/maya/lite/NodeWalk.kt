package app.maya.lite

/**
 * Phone test 13 (a FATAL NullPointerException in MayaService.secretScreen under low memory: Android gave a null
 * child, and ArrayDeque refuses null): a breadth-first walk over a screen's items that never fails. A null child is
 * skipped, and an item whose reading throws (recycled or gone meanwhile) is skipped while the others still count.
 * Generic, so the walk itself has JVM tests; MayaService walks AccessibilityNodeInfo with it.
 */
object NodeWalk {
    /**
     * Visits [root] and its items top-down, at most [max] of them, with at most [queueMax] waiting. [children]: an
     * item's children (nulls allowed); [each]: what is done with an item. Returns how many items were visited.
     */
    @JvmStatic
    fun <T : Any> breadthFirst(
        root: T?,
        max: Int,
        queueMax: Int,
        children: java.util.function.Function<T, List<T?>?>,
        each: java.util.function.Consumer<T>,
    ): Int {
        if (root == null) return 0
        val q = ArrayDeque<T>()
        q.addLast(root)
        var seen = 0
        while (q.isNotEmpty() && seen < max) {
            val n = q.removeFirst()
            seen++
            try {
                each.accept(n)
                val kids = children.apply(n) ?: continue
                for (k in kids) {
                    if (q.size >= queueMax) break
                    if (k != null) q.addLast(k)
                }
            } catch (e: RuntimeException) { // this item went away meanwhile
            }
        }
        return seen
    }
}
