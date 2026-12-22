package dev.turbolauncher.runtime

import java.io.File
import java.io.IOException
import kotlinx.serialization.SerialName
import kotlinx.serialization.SerializationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Состояние телефона. На Android заполняется через [AndroidDeviceProbe]. */
data class DeviceState(
    val socModel: String,
    val totalRamMb: Int,
    val availableRamMb: Int,
    /** Порог, ниже которого Android начинает закрывать приложения. */
    val lowMemoryThresholdMb: Int,
    val screenWidthPx: Int,
    val screenHeightPx: Int,
)

/** [engineId] совпадает со значениями `renderer_values` в движке Amethyst. */
@Serializable
enum class Renderer(val engineId: String, val title: String, val runsSodium: Boolean, val experimental: Boolean) {
    @SerialName("gl4es")
    GL4ES("opengles2", "GL4ES (Krypton Wrapper)", runsSodium = false, experimental = false),

    @SerialName("mobileglues")
    MOBILE_GLUES("opengles_mobileglues", "MobileGlues", runsSodium = true, experimental = false),

    @SerialName("zink")
    ZINK("opengles3_desktopgl_zink_kopper", "Zink (Vulkan)", runsSodium = false, experimental = true);

    companion object {
        /**
         * До 1.17 игра использует старый OpenGL, для которого и создан GL4ES.
         * С 1.17 нужен OpenGL 3.2, и там MobileGlues позволяет запускать Sodium.
         */
        fun recommendedFor(version: GameVersion): Renderer =
            if (version < GameVersion.V1_17) GL4ES else MOBILE_GLUES
    }
}

@Serializable
enum class FpsPreset(
    val title: String,
    val resolutionScale: Float,
    val renderDistance: Int,
    val simulationDistance: Int,
    val fpsLimit: Int,
) {
    @SerialName("max_fps")
    MAX_FPS("Максимум FPS", 0.60f, 5, 5, 120),

    @SerialName("turbo")
    TURBO("Turbo", 0.72f, 7, 5, 60),

    @SerialName("quality")
    QUALITY("Качество", 0.85f, 9, 6, 60),
}

data class RamPlan(
    val heapMb: Int,
    /** Верхняя граница по формуле min(3072, totalRam * 0.45). */
    val ceilingMb: Int,
    /** Свободной памяти сейчас мало: стоит закрыть другие приложения перед запуском. */
    val memoryIsTight: Boolean,
)

/** Настройки запуска одного профиля. Хранятся в JSON рядом с профилем. */
@Serializable
data class TurboConfig(
    val schema: Int = SCHEMA,
    val gameVersion: String,
    val preset: FpsPreset,
    val renderer: Renderer,
    val resolutionScale: Float,
    val dynamicResolution: Boolean,
    val heapMb: Int,
    val javaMajor: Int,
    val jvmArgs: List<String>,
    val guiScale: Int,
) {
    companion object {
        const val SCHEMA = 1
    }
}

/** Авто-конфигуратор «Snapdragon 685 Turbo» (SM6225-AD, 4×A73 + 4×A53, Adreno 610). */
object Snapdragon685Profile {
    const val RAM_LIMIT_MB = 3072
    const val RAM_SHARE = 0.45
    const val MIN_HEAP_MB = 1024

    /** Память, которую игра занимает сверх кучи Java: текстуры, буферы, потоки, код. */
    const val NATIVE_OVERHEAD_MB = 600
    private const val HEAP_STEP_MB = 64
    private const val BIG_CORES = 4

    /** SM6225 без суффикса — это Snapdragon 680 с тем же графическим ядром. */
    fun matches(device: DeviceState): Boolean = device.socModel.trim().uppercase().startsWith("SM6225")

    fun planRam(device: DeviceState): RamPlan {
        require(device.totalRamMb > 0) { "Не удалось определить объём памяти" }
        val ceiling = minOf(RAM_LIMIT_MB, (device.totalRamMb * RAM_SHARE).toInt()).roundDown()
        val freeNow = device.availableRamMb - device.lowMemoryThresholdMb - NATIVE_OVERHEAD_MB
        val floor = minOf(MIN_HEAP_MB, ceiling)
        return RamPlan(
            heapMb = freeNow.roundDown().coerceIn(floor, ceiling),
            ceilingMb = ceiling,
            memoryIsTight = freeNow < ceiling,
        )
    }

    /**
     * Флаги для запуска. -Xms и -Xmx здесь не указываются: движок сам добавляет их из настройки памяти.
     *
     * Парсер движка удаляет аргументы с двумя знаками «=» и склеивает аргументы с запятой,
     * поэтому ни одного такого флага в списке быть не должно (см. Snapdragon685ProfileTest).
     */
    fun jvmFlags(javaMajor: Int): List<String> = buildList {
        add("-XX:+UnlockExperimentalVMOptions")
        add("-XX:+UseG1GC")
        add("-XX:MaxGCPauseMillis=50")
        add("-XX:G1NewSizePercent=20")
        add("-XX:G1ReservePercent=15")
        add("-XX:G1HeapWastePercent=5")
        add("-XX:InitiatingHeapOccupancyPercent=30")
        add("-XX:+ParallelRefProcEnabled")
        add("-XX:+DisableExplicitGC")
        add("-XX:ParallelGCThreads=$BIG_CORES")
        add("-XX:ConcGCThreads=1")
        add("-XX:-UsePerfData")
        if (javaMajor >= 9) {
            add("-Xlog:disable")
            add("-Xlog:all=error:stderr")
        }
    }

    fun build(
        device: DeviceState,
        gameVersion: String,
        preset: FpsPreset = FpsPreset.TURBO,
        renderer: Renderer? = null,
        minimumJava: Int = 0,
    ): TurboConfig {
        val version = GameVersion.parse(gameVersion)
        // Java 16 давно не обновляется; версии 1.17 нормально работают на 17.
        val java = maxOf(version.requiredJava, minimumJava).let { if (it == 16) 17 else it }
        return TurboConfig(
            gameVersion = gameVersion,
            preset = preset,
            renderer = renderer ?: Renderer.recommendedFor(version),
            resolutionScale = preset.resolutionScale,
            dynamicResolution = true,
            heapMb = planRam(device).heapMb,
            javaMajor = java,
            jvmArgs = jvmFlags(java),
            guiScale = crispGuiScale(device, preset.resolutionScale),
        )
    }

    /**
     * Интерфейс игры рисуется в том же кадре, что и мир, поэтому отдельно его разрешение не поднять.
     * Чёткость даёт целый масштаб: берём наибольший, при котором меню помещается (320×240 точек).
     */
    fun crispGuiScale(device: DeviceState, scale: Float): Int {
        val width = maxOf(device.screenWidthPx, device.screenHeightPx) * scale
        val height = minOf(device.screenWidthPx, device.screenHeightPx) * scale
        return minOf((width / 320).toInt(), (height / 240).toInt()).coerceIn(1, 4)
    }

    private fun Int.roundDown() = this / HEAP_STEP_MB * HEAP_STEP_MB
}

/** Значения для SharedPreferences движка. Ключи сверены с LauncherPreferences.java в Amethyst. */
fun TurboConfig.toEnginePreferences(): Map<String, Any> = mapOf(
    "resolutionRatio" to Math.round(resolutionScale * 100),
    "allocation" to heapMb,
    "force_vsync" to false,
    // SurfaceView обходится дешевле TextureView: кадр не копируется лишний раз.
    "alternate_surface" to true,
    // Режим занижает частоты ради ровного нагрева, а у 685 и так мало запаса.
    "sustainedPerformance" to false,
    // Прижимает поток к одному ядру; у 685 четыре одинаковых быстрых ядра, планировщик справится лучше.
    "bigCoreAffinity" to false,
    // false = использовать встроенный драйвер Turnip для Zink.
    "zinkPreferSystemDriver" to false,
)

/** Чтение и запись JSON. Повреждённый или устаревший файл возвращает null, и профиль настраивается заново. */
class TurboConfigStore(private val file: File) {
    fun load(): TurboConfig? {
        if (!file.isFile) return null
        return try {
            json.decodeFromString(TurboConfig.serializer(), file.readText())
                .takeIf { it.schema == TurboConfig.SCHEMA }
        } catch (_: SerializationException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    fun save(config: TurboConfig) {
        val parent = file.absoluteFile.parentFile!!
        if (!parent.isDirectory && !parent.mkdirs()) throw IOException("Не удалось создать папку $parent")
        val temp = File(parent, file.name + ".tmp")
        temp.writeText(json.encodeToString(TurboConfig.serializer(), config))
        if (!temp.renameTo(file)) {
            file.delete()
            if (!temp.renameTo(file)) throw IOException("Не удалось сохранить $file")
        }
    }

    private companion object {
        val json = Json {
            prettyPrint = true
            encodeDefaults = true
            ignoreUnknownKeys = true
        }
    }
}
