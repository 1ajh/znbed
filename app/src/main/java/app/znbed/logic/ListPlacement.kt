package app.znbed.logic

/**
 * Where a letter's first app goes, measured from the top of the list. Short sections start
 * near the middle, within thumb reach; longer ones start higher so more of them fits.
 */
fun sectionTop(listHeight: Int, sectionHeight: Int): Int =
    minOf((listHeight * 0.45f).toInt(), listHeight - sectionHeight).coerceAtLeast(0)
