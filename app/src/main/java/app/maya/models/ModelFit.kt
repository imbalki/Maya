package app.maya.models

/** How well a downloadable model fits this phone (LM-1, and VO-5 for voice models). */
enum class Fit {
    /** Shown first, with a Recommended label. */
    RECOMMENDED,

    /** Shown with a "May work" label: it can load, but the phone may get slow. */
    MAY_WORK,

    /** Not listed: too big for this phone's memory. */
    HIDDEN,
}

/**
 * LM-1: a model is Recommended when its file is at most 45% of the phone's total RAM, May work when at most 60%,
 * otherwise hidden. Integer maths so the 45% and 60% edges are exact.
 */
fun modelFit(fileBytes: Long, totalRamBytes: Long): Fit {
    require(fileBytes >= 0) { "fileBytes must not be negative" }
    if (totalRamBytes <= 0) return Fit.HIDDEN
    return when {
        fileBytes * 100 <= totalRamBytes * 45 -> Fit.RECOMMENDED
        fileBytes * 100 <= totalRamBytes * 60 -> Fit.MAY_WORK
        else -> Fit.HIDDEN
    }
}
