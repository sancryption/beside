package com.beside.android.camera

import com.beside.core.detection.DetectionImageMapping
import com.beside.core.detection.ImageBox
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class SearchCropTest {
    @Test fun targetCropStaysInTheCameraCropAndPreservesItsRotation() {
        val full = DetectionImageMapping(400, 300, 320, false, 20, 50, 350, 200, 90, true)
        val crop = checkNotNull(searchCrop(full, ImageBox(.85, .17, .92, .24)))
        assertEquals(230, crop.cropLeft)
        assertEquals(50, crop.cropTop)
        assertEquals(140, crop.cropWidth)
        assertEquals(80, crop.cropHeight)
        assertEquals(90, crop.rotationDegrees)
        assertNotNull(crop.sourceBox(72.0, 0.0, 245.0, 320.0))
    }
}
