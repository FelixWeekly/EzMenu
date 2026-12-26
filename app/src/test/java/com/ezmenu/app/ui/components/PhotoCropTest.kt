package com.ezmenu.app.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoCropTest {
    @Test fun rotateKeepsTheSubjectAndSwapsDimensions() {
        val original = PhotoCrop(zoom = 2f, panX = 0f, panY = 1f)
        assertEquals(CropWindow(0, 300, 400, 300, 800, 600), original.window(800, 600))
        val rotated = original.rotate()
        assertEquals(CropWindow(0, 0, 300, 400, 600, 800), rotated.window(800, 600))
        assertEquals(original, rotated.rotate().rotate().rotate())
    }

    @Test fun zoomAnchorsAtTouchAndPanStopsAtImageEdge() {
        val crop = PhotoCrop(ratio = 1f)
        assertEquals(CropWindow(200, 0, 800, 800, 1200, 800), crop.window(1200, 800))
        val zoomed = crop.transform(1200, 800, 2f, anchorX = .25f, anchorY = .75f)
        assertEquals(CropWindow(300, 300, 400, 400, 1200, 800), zoomed.window(1200, 800))
        val panned = zoomed.transform(1200, 800, 2f, dx = 1f, dy = -1f)
        assertEquals(CropWindow(0, 400, 400, 400, 1200, 800), panned.window(1200, 800))
    }

    @Test fun narrowAndOddImagesAlwaysHaveAValidCrop() {
        for (width in listOf(1, 3, 1079, 1600)) for (height in listOf(1, 5, 1080, 1599)) {
            assertEquals(CropWindow(0, 0, width, height, width, height), PhotoCrop().window(width, height))
            for (turns in 0..3) for (ratio in listOf(0f, 1f, 4f / 3, 8f / 5, 3f / 4)) {
                val crop = PhotoCrop(turns, ratio).transform(width, height, 100f, dx = -1f, dy = 1f)
                val window = crop.window(width, height)
                assertTrue(window.width > 0 && window.height > 0)
                assertTrue(window.left >= 0 && window.left + window.width <= window.imageWidth)
                assertTrue(window.top >= 0 && window.top + window.height <= window.imageHeight)
            }
        }
    }
}
