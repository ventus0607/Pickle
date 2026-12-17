package com.salimgear.momdocviewer

import org.junit.Assert.assertEquals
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
}
