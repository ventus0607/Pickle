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
 *
 * v1.8.1 — Android 14(API 34)부터는 사용자가 **‘일부 사진만 허용’** 을 고를 수 있다. 그때는
 * READ_MEDIA_IMAGES가 거부되고 `READ_MEDIA_VISUAL_USER_SELECTED`만 허용되므로, 두 권한을
 * 함께 요청하고 둘 중 하나라도 허용되면 사진 격자를 연다.
 */
object PhotoPickerPermissions {
    const val READ_MEDIA_IMAGES = "android.permission.READ_MEDIA_IMAGES"
    const val READ_EXTERNAL_STORAGE = "android.permission.READ_EXTERNAL_STORAGE"
    const val READ_MEDIA_VISUAL_USER_SELECTED =
        "android.permission.READ_MEDIA_VISUAL_USER_SELECTED"

    /** 화면에서 대표로 보여 주는 권한(버튼 문구·설명용). */
    fun permissionForApi(api: Int): String =
        if (api >= 33) READ_MEDIA_IMAGES else READ_EXTERNAL_STORAGE

    /** 실제로 요청할 권한 목록. */
    fun permissionsForApi(api: Int): Array<String> = when {
        api >= 34 -> arrayOf(READ_MEDIA_IMAGES, READ_MEDIA_VISUAL_USER_SELECTED)
        api >= 33 -> arrayOf(READ_MEDIA_IMAGES)
        else -> arrayOf(READ_EXTERNAL_STORAGE)
    }

    /**
     * [granted] 중 하나라도 허용됐는지 — ‘일부 사진만 허용’도 사진을 고를 수 있으므로 허용으로
     * 본다. (Android 14 미만에는 해당 권한이 없어 결과에 들어오지 않는다.)
     */
    fun isAnyGranted(granted: Map<String, Boolean>): Boolean =
        granted[READ_MEDIA_IMAGES] == true ||
            granted[READ_EXTERNAL_STORAGE] == true ||
            granted[READ_MEDIA_VISUAL_USER_SELECTED] == true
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
