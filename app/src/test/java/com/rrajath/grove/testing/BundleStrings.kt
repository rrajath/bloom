package com.rrajath.grove.testing

import android.os.Bundle
import android.util.SparseArray

/**
 * Every character of text held anywhere inside [value]: nested bundles,
 * collections, arrays and sparse arrays included. Saved state is parcelled as
 * UTF-16, so this is about half the bytes the text costs in the binder
 * transaction that `activityStopped` sends; a share copied into saved state
 * shows up here as many times as it was copied.
 */
fun savedTextChars(value: Any?): Int = when (value) {
    null -> 0
    is CharSequence -> value.length
    is Bundle -> value.keySet().sumOf { key -> key.length + @Suppress("DEPRECATION") savedTextChars(value.get(key)) }
    is Iterable<*> -> value.sumOf { savedTextChars(it) }
    is Map<*, *> -> value.entries.sumOf { savedTextChars(it.key) + savedTextChars(it.value) }
    is Array<*> -> value.sumOf { savedTextChars(it) }
    is SparseArray<*> -> (0 until value.size()).sumOf { savedTextChars(value.valueAt(it)) }
    else -> 0
}
