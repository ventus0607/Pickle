package com.salimgear.momdocviewer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoPickerModelsTest {

    private fun photo(id: Long, added: Long) =
        GalleryPhoto(id = id, uri = "content://media/external/images/media/$id", dateAddedSeconds = added)

    @Test
    fun newestFirstSortsByDateAddedDescending() {
        val photos = listOf(photo(1, 100), photo(2, 300), photo(3, 200))
        val sorted = GalleryPhotoOrder.newestFirst(photos)
        assertEquals(listOf(2L, 3L, 1L), sorted.map { it.id })
    }

    @Test
    fun sameDateAddedFallsBackToHigherIdFirst() {
        val photos = listOf(photo(10, 500), photo(30, 500), photo(20, 500))
        val sorted = GalleryPhotoOrder.newestFirst(photos)
        assertEquals(listOf(30L, 20L, 10L), sorted.map { it.id })
    }

    @Test
    fun newestFirstDoesNotChangeInputList() {
        val photos = listOf(photo(1, 100), photo(2, 300))
        val sorted = GalleryPhotoOrder.newestFirst(photos)
        assertEquals(listOf(1L, 2L), photos.map { it.id })
        assertEquals(listOf(2L, 1L), sorted.map { it.id })
    }

    @Test
    fun api24to32UsesReadExternalStorage() {
        for (api in 24..32) {
            assertEquals(
                PhotoPickerPermissions.READ_EXTERNAL_STORAGE,
                PhotoPickerPermissions.permissionForApi(api)
            )
        }
    }

    @Test
    fun api33AndUpUsesReadMediaImages() {
        for (api in 33..36) {
            assertEquals(
                PhotoPickerPermissions.READ_MEDIA_IMAGES,
                PhotoPickerPermissions.permissionForApi(api)
            )
        }
    }

    @Test
    fun android14AlsoAsksForSelectedPhotosAccess() {
        assertEquals(
            listOf(
                PhotoPickerPermissions.READ_MEDIA_IMAGES,
                PhotoPickerPermissions.READ_MEDIA_VISUAL_USER_SELECTED
            ),
            PhotoPickerPermissions.permissionsForApi(34).toList()
        )
        assertEquals(
            listOf(PhotoPickerPermissions.READ_MEDIA_IMAGES),
            PhotoPickerPermissions.permissionsForApi(33).toList()
        )
        assertEquals(
            listOf(PhotoPickerPermissions.READ_EXTERNAL_STORAGE),
            PhotoPickerPermissions.permissionsForApi(24).toList()
        )
    }

    @Test
    fun partialPhotoAccessCountsAsGranted() {
        // Android 14 ‘일부 사진만 허용’: READ_MEDIA_IMAGES는 거부되고 선택 권한만 허용된다.
        assertTrue(
            PhotoPickerPermissions.isAnyGranted(
                mapOf(
                    PhotoPickerPermissions.READ_MEDIA_IMAGES to false,
                    PhotoPickerPermissions.READ_MEDIA_VISUAL_USER_SELECTED to true
                )
            )
        )
        assertTrue(
            PhotoPickerPermissions.isAnyGranted(
                mapOf(PhotoPickerPermissions.READ_EXTERNAL_STORAGE to true)
            )
        )
        assertFalse(
            PhotoPickerPermissions.isAnyGranted(
                mapOf(
                    PhotoPickerPermissions.READ_MEDIA_IMAGES to false,
                    PhotoPickerPermissions.READ_MEDIA_VISUAL_USER_SELECTED to false
                )
            )
        )
    }
}
