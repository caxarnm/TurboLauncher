package dev.turbolauncher.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DynamicResolutionControllerTest {
    private fun DynamicResolutionController.play(seconds: Int, frameMs: (Float) -> Double): List<Float> {
        val changes = mutableListOf<Float>()
        var elapsed = 0.0
        while (elapsed < seconds * 1000.0) {
            val ms = frameMs(scale)
            onFrame((ms * 1_000_000).toLong())?.let(changes::add)
            elapsed += ms
        }
        return changes
    }

    @Test fun `heavy scene lowers the scale down to the limit`() {
        val controller = DynamicResolutionController(0.72f, 60)
        controller.play(120) { 40.0 }
        assertEquals(0.55f, controller.scale, 0.001f)
    }

    @Test fun `light scene raises it slowly`() {
        val controller = DynamicResolutionController(0.72f, 60)
        assertTrue(controller.play(20) { 16.6 }.isEmpty())
        controller.play(200) { 16.6 }
        assertEquals(0.85f, controller.scale, 0.001f)
    }

    @Test fun `scale settles instead of bouncing`() {
        val controller = DynamicResolutionController(0.72f, 60)
        // Телефон тянет 60 FPS только до масштаба 0,75.
        val changes = controller.play(600) { scale -> if (scale > 0.75f) 25.0 else 16.6 }
        assertEquals(0.72f, controller.scale, 0.001f)
        assertEquals(2, changes.size)
    }

    @Test fun `loading pauses and rare spikes are ignored`() {
        val controller = DynamicResolutionController(0.72f, 60, maxScale = 0.72f)
        var frame = 0
        val changes = controller.play(120) { if (++frame % 10 == 0) 80.0 else if (frame % 501 == 0) 900.0 else 16.6 }
        assertTrue(changes.isEmpty())
    }
}
