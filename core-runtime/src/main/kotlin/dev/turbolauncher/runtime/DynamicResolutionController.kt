package dev.turbolauncher.runtime

/**
 * Подбирает разрешение мира во время игры. На вход получает длительность каждого кадра,
 * возвращает новый масштаб, когда его пора сменить.
 *
 * Смена размера кадра сама вызывает короткую заминку, поэтому решения принимаются редко,
 * а масштаб, на котором игра уже просела, второй раз за сессию не пробуется.
 */
class DynamicResolutionController(
    startScale: Float,
    targetFps: Int,
    private val minScale: Float = 0.55f,
    maxScale: Float = 0.85f,
    private val step: Float = 0.05f,
) {
    init {
        require(targetFps > 0)
        require(minScale <= startScale && startScale <= maxScale)
    }

    var scale: Float = startScale
        private set

    private val targetNs = 1_000_000_000.0 / targetFps
    private val window = LongArray(WINDOW)
    private var filled = 0
    private var ceiling = maxScale
    private var cooldownNs = COOLDOWN_NS
    private var calmNs = 0L
    private var sinceRaiseNs = Long.MAX_VALUE

    fun onFrame(frameNs: Long): Float? {
        // Паузы дольше полусекунды — это загрузка мира или сворачивание, а не просадка графики.
        if (frameNs <= 0 || frameNs > 500_000_000L) {
            filled = 0
            return null
        }
        if (sinceRaiseNs != Long.MAX_VALUE) sinceRaiseNs += frameNs
        if (cooldownNs > 0) {
            cooldownNs -= frameNs
            return null
        }
        window[filled++] = frameNs
        if (filled < WINDOW) return null

        val windowNs = window.sum()
        window.sort()
        // Берём 75-й процентиль: одиночные рывки от сборщика мусора разрешением не лечатся.
        val typicalNs = window[WINDOW * 3 / 4]
        filled = 0

        if (typicalNs > targetNs * 1.2) {
            calmNs = 0
            if (sinceRaiseNs < REGRET_NS) ceiling = (scale - step).coerceAtLeast(minScale)
            return changeTo(scale - step)
        }
        calmNs = if (typicalNs < targetNs * 1.08) calmNs + windowNs else 0
        if (calmNs >= CALM_NS && scale < ceiling - EPSILON) {
            return changeTo(minOf(scale + step, ceiling))?.also { sinceRaiseNs = 0 }
        }
        return null
    }

    private fun changeTo(value: Float): Float? {
        val next = Math.round(value.coerceAtLeast(minScale) * 100) / 100f
        if (Math.abs(next - scale) < EPSILON) return null
        scale = next
        cooldownNs = COOLDOWN_NS
        calmNs = 0
        return next
    }

    private companion object {
        const val WINDOW = 120
        const val EPSILON = 0.001f
        const val COOLDOWN_NS = 5_000_000_000L
        const val CALM_NS = 20_000_000_000L
        const val REGRET_NS = 30_000_000_000L
    }
}
