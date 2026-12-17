package com.salimgear.momdocviewer

/**
 * One photo in the "사진 여러 장 → PDF" order list (v1.7.2).
 *
 * @property uri photo URI (content:// from the picker, or file://)
 * @property quarterTurns how many 90° clockwise turns the user applied on the preview screen
 */
data class PhotoItem(val uri: String, val quarterTurns: Int = 0) {
    val normalizedTurns: Int get() = ((quarterTurns % 4) + 4) % 4
    val degrees: Int get() = normalizedTurns * 90

    fun rotatedOnce(): PhotoItem = copy(quarterTurns = (normalizedTurns + 1) % 4)
}

/**
 * Order and rotation state for the photo preview screen (v1.7.2).
 *
 * Pure Kotlin so the reorder / 90° rotate / remove rules are unit tested on the host JVM; the
 * activity only re-renders its rows from [items] after each call. Out-of-range actions return
 * false and leave the list untouched.
 */
class PhotoOrderState(initial: List<PhotoItem> = emptyList()) {

    private val list = ArrayList<PhotoItem>()

    init {
        for (item in initial) list.add(item.copy(quarterTurns = item.normalizedTurns))
    }

    fun items(): List<PhotoItem> = list.toList()
    fun size(): Int = list.size

    /** Moves the photo at [index] one place up (towards the first PDF page). */
    fun moveUp(index: Int): Boolean {
        if (index <= 0 || index >= list.size) return false
        swap(index, index - 1)
        return true
    }

    /** Moves the photo at [index] one place down. */
    fun moveDown(index: Int): Boolean {
        if (index < 0 || index >= list.size - 1) return false
        swap(index, index + 1)
        return true
    }

    /** Turns the photo at [index] 90° clockwise (wraps after 360°). */
    fun rotate(index: Int): Boolean {
        if (index !in list.indices) return false
        list[index] = list[index].rotatedOnce()
        return true
    }

    /** Removes the photo at [index] from the PDF. */
    fun remove(index: Int): Boolean {
        if (index !in list.indices) return false
        list.removeAt(index)
        return true
    }

    /**
     * v1.8.1 — 순서·회전은 그대로 두고 URI만 [uris]로 바꾼다 (사진을 앱 개인 폴더 복사본으로
     * 갈아끼울 때). 장수가 다르면 아무것도 바꾸지 않고 false를 돌려준다.
     */
    fun replaceUris(uris: List<String>): Boolean {
        if (uris.size != list.size) return false
        for ((index, uri) in uris.withIndex()) {
            list[index] = list[index].copy(uri = uri)
        }
        return true
    }

    private fun swap(a: Int, b: Int) {
        val tmp = list[a]
        list[a] = list[b]
        list[b] = tmp
    }
}
