package com.salimgear.momdocviewer

/**
 * v1.8 — one photo shown in the in-app photo picker grid (read from MediaStore.Images).
 *
 * @property id MediaStore image id
 * @property uri content:// URI of the photo
 * @property displayName file name reported by MediaStore (may be blank on some devices)
 * @property dateAddedSeconds MediaStore DATE_ADDED (seconds since epoch) — used for newest-first
 * @property sizeBytes file size in bytes
 */
data class GalleryPhoto(
    val id: Long,
    val uri: String,
    val displayName: String = "",
    val dateAddedSeconds: Long = 0L,
    val sizeBytes: Long = 0L,
    val width: Int = 0,
    val height: Int = 0
)

/** v1.8 — newest-first ordering for the in-app photo picker (DATE_ADDED DESC, then id DESC). */
object GalleryPhotoOrder {
    fun newestFirst(photos: List<GalleryPhoto>): List<GalleryPhoto> =
        photos.sortedWith(
            compareByDescending<GalleryPhoto> { it.dateAddedSeconds }.thenByDescending { it.id }
        )
}

/**
 * v1.8 — storage permission the in-app photo picker asks for on each Android API level:
 * READ_MEDIA_IMAGES on API 33+ (Android 13+), READ_EXTERNAL_STORAGE on API 24–32.
 */
object PhotoPickerPermissions {
    const val READ_MEDIA_IMAGES = "android.permission.READ_MEDIA_IMAGES"
    const val READ_EXTERNAL_STORAGE = "android.permission.READ_EXTERNAL_STORAGE"

    fun permissionForApi(api: Int): String =
        if (api >= 33) READ_MEDIA_IMAGES else READ_EXTERNAL_STORAGE
}

/**
 * v1.8 — selection state for the in-app photo picker.
 *
 * URIs stay in the order the user checked them; that order becomes the initial PDF page order.
 * Selection numbers shown on the grid badge and the bottom preview strip are 1-based positions
 * in this list.
 */
class PhotoSelectionState(private val maxCount: Int = 60) {

    private val selected = ArrayList<String>()

    fun count(): Int = selected.size
    fun isSelected(uri: String): Boolean = selected.contains(uri)
    fun isFull(): Boolean = selected.size >= maxCount

    /** 1-based selection number shown in the badge, or null when the photo is not checked. */
    fun number(uri: String): Int? {
        val index = selected.indexOf(uri)
        return if (index >= 0) index + 1 else null
    }

    /**
     * Checks [uri] (appended at the end of the order) or unchecks it when already checked.
     * Returns false when a new photo could not be added because [maxCount] is already reached.
     */
    fun toggle(uri: String): Boolean {
        val index = selected.indexOf(uri)
        if (index >= 0) {
            selected.removeAt(index)
            return true
        }
        if (selected.size >= maxCount) return false
        selected.add(uri)
        return true
    }

    fun remove(uri: String): Boolean = selected.remove(uri)

    fun clear() = selected.clear()

    /** Restores checked URIs in order (e.g. after the picker screen is recreated). */
    fun restore(uris: List<String>) {
        selected.clear()
        for (uri in uris) {
            if (selected.size >= maxCount) break
            if (!selected.contains(uri)) selected.add(uri)
        }
    }

    fun uris(): List<String> = selected.toList()
}
