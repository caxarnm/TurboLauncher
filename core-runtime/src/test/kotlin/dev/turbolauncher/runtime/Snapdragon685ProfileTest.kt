package dev.turbolauncher.runtime

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class Snapdragon685ProfileTest {
    @get:Rule val temp = TemporaryFolder()

    private fun phone(total: Int, free: Int = total, threshold: Int = 220) =
        DeviceState("SM6225-AD", total, free, threshold, 1080, 2400)

    @Test fun `ram never exceeds the formula`() {
        val expected = mapOf(3600 to 1600, 5500 to 2432, 7400 to 3072, 11500 to 3072)
        expected.forEach { (total, heap) ->
            val plan = Snapdragon685Profile.planRam(phone(total))
            assertEquals("$total MB", heap, plan.heapMb)
            assertTrue(plan.heapMb <= minOf(3072.0, total * 0.45))
        }
    }

    @Test fun `busy phone gets a smaller heap with a warning`() {
        val plan = Snapdragon685Profile.planRam(phone(5500, free = 2500))
        assertEquals(1664, plan.heapMb)
        assertTrue(plan.memoryIsTight)
        assertEquals(1024, Snapdragon685Profile.planRam(phone(5500, free = 900)).heapMb)
        assertEquals(896, Snapdragon685Profile.planRam(phone(2000, free = 300)).heapMb)
    }

    @Test fun `chip is recognised`() {
        assertTrue(Snapdragon685Profile.matches(phone(5500)))
        assertFalse(Snapdragon685Profile.matches(phone(5500).copy(socModel = "MT6789")))
    }

    @Test fun `java and renderer follow the game version`() {
        fun config(version: String) = Snapdragon685Profile.build(phone(5500), version)
        assertEquals(8 to Renderer.GL4ES, config("1.12.2").run { javaMajor to renderer })
        assertEquals(17 to Renderer.MOBILE_GLUES, config("1.17.1").run { javaMajor to renderer })
        assertEquals(17 to Renderer.MOBILE_GLUES, config("1.20.1").run { javaMajor to renderer })
        assertEquals(21 to Renderer.MOBILE_GLUES, config("1.21.1").run { javaMajor to renderer })
        assertEquals(25, config("26.1").javaMajor)
        assertEquals(21, config("24w14a").javaMajor)
        assertEquals(21, Snapdragon685Profile.build(phone(5500), "1.20.1", minimumJava = 21).javaMajor)
        assertEquals(Renderer.GL4ES, Snapdragon685Profile.build(phone(5500), "1.21.1", renderer = Renderer.GL4ES).renderer)
    }

    @Test fun `versions are compared as numbers`() {
        assertTrue(GameVersion.parse("1.9.4") < GameVersion.parse("1.12.2"))
        assertTrue(GameVersion.parse("1.21.11") > GameVersion.parse("1.21.2"))
        assertTrue(GameVersion.parse("26.1") > GameVersion.parse("1.21.11"))
        assertEquals(GameVersion.parse("1.21"), GameVersion.parse("1.21.0"))
    }

    /** Парсер движка молча теряет флаги с двумя «=» и ломает флаги с запятой или пробелом. */
    @Test fun `flags survive the engine parser`() {
        for (java in listOf(8, 17, 21, 25)) {
            val flags = Snapdragon685Profile.jvmFlags(java)
            assertTrue(flags.none { flag -> flag.count { it == '=' } > 1 || ',' in flag || ' ' in flag })
            assertTrue(flags.none { it.startsWith("-Xms") || it.startsWith("-Xmx") })
            assertEquals(java >= 9, flags.any { it.startsWith("-Xlog") })
        }
    }

    @Test fun `turbo preset gives the requested engine settings`() {
        val config = Snapdragon685Profile.build(phone(5500), "1.21.1")
        val prefs = config.toEnginePreferences()
        assertEquals(72, prefs["resolutionRatio"])
        assertEquals(2432, prefs["allocation"])
        assertEquals(3, config.guiScale)
    }

    @Test fun `config survives saving and a damaged file is ignored`() {
        val file = File(temp.root, "profile/turbo.json")
        val store = TurboConfigStore(file)
        assertNull(store.load())
        val config = Snapdragon685Profile.build(phone(5500), "1.21.1", FpsPreset.QUALITY, Renderer.ZINK)
        store.save(config)
        store.save(config)
        assertEquals(config, store.load())
        file.writeText("{\"schema\": 1")
        assertNull(store.load())
    }

    @Test fun `options keep player settings`() {
        val config = Snapdragon685Profile.build(phone(5500), "1.21.1")
        val existing = "renderDistance:12\nkey_key.jump:key.keyboard.space\nlang:ru_ru\n"
        val soft = GameOptions.merge(existing, GameOptions.forConfig(config), overwrite = false)
        assertTrue(soft.contains("renderDistance:12"))
        assertTrue(soft.contains("key_key.jump:key.keyboard.space"))
        val hard = GameOptions.merge(existing, GameOptions.forConfig(config), overwrite = true)
        assertTrue(hard.contains("renderDistance:7") && !hard.contains("renderDistance:12"))
        assertTrue(hard.contains("lang:ru_ru"))
        val old = GameOptions.forConfig(Snapdragon685Profile.build(phone(5500), "1.12.2"))
        assertFalse("simulationDistance" in old || "graphicsMode" in old)
        assertEquals("false", old["fancyGraphics"])
    }
}
