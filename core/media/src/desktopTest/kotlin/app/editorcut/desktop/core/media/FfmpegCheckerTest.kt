package app.editorcut.desktop.core.media

import app.editorcut.desktop.core.media.ffmpeg.FfmpegBuild
import app.editorcut.desktop.core.media.ffmpeg.FfmpegChecker
import app.editorcut.desktop.core.media.ffmpeg.FfmpegLocator
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FfmpegCheckerTest {

    private val lgplText = "FFmpeg is free software; you can redistribute it and/or modify it under the terms " +
        "of the GNU Lesser General Public License as published by the Free Software Foundation"
    private val gplText = "FFmpeg is free software; you can redistribute it and/or modify it under the terms " +
        "of the GNU General Public License as published by the Free Software Foundation"

    private fun build(flags: List<String>, lic: String = lgplText) = FfmpegBuild("9.1", flags, lic)

    @Test
    fun acceptsOurBuild() {
        val flags = FfmpegChecker.parseConfigure("  configuration:\n    --disable-network\n    --enable-libvpx\n")
        assertEquals(listOf("--disable-network", "--enable-libvpx"), flags)
        assertTrue(FfmpegChecker.problems(build(flags), "ffmpeg version 9.1").isEmpty())
    }

    @Test
    fun rejectsGplNonfreeAndNetwork() {
        val p = FfmpegChecker.problems(build(listOf("--enable-gpl", "--enable-libx264", "--enable-nonfree"), gplText), "")
        assertTrue(p.any { "LGPL" in it })
        assertTrue(p.any { "--enable-gpl" in it })
        assertTrue(p.any { "--enable-libx264" in it })
        assertTrue(p.any { "--enable-nonfree" in it })
        assertTrue(p.any { "network" in it })
        assertTrue(FfmpegChecker.problems(build(listOf("--disable-network")), "libpostproc 59").any { "postproc" in it })
    }

    @Test
    fun acceptsTheRealWrappedLicenceText() {
        val real = "ffmpeg is free software; you can redistribute it and/or\nmodify it under the terms of the GNU Lesser General Public\n" +
            "License as published by the Free Software Foundation; either\nversion 2.1 of the License, or (at your option) any later version.\n"
        assertTrue(FfmpegChecker.problems(build(listOf("--disable-network"), real), "").isEmpty())
        val gpl = "ffmpeg is free software; you can redistribute it and/or modify\nit under the terms of the GNU General Public\nLicense as published by"
        assertTrue(FfmpegChecker.problems(build(listOf("--disable-network"), gpl), "").any { "LGPL" in it })
    }

    @Test
    fun parsesVersion() {
        assertEquals("9.1", FfmpegChecker.parseVersion("ffmpeg version 9.1 Copyright (c) 2000-2026"))
        assertEquals("unknown", FfmpegChecker.parseVersion("hello"))
    }

    @Test
    fun locatorNeedsBothPrograms() {
        val dir = Files.createTempDirectory("ec-ff").toFile()
        val props = mapOf(FfmpegLocator.OVERRIDE_PROPERTY to dir.path)
        assertNull(FfmpegLocator.locate(Platform.LinuxX64, { props[it] }, { null }))
        File(dir, "ffmpeg").writeText("x")
        assertNull(FfmpegLocator.locate(Platform.LinuxX64, { props[it] }, { null }))
        File(dir, "ffprobe").writeText("x")
        assertEquals(dir.absoluteFile, FfmpegLocator.locate(Platform.LinuxX64, { props[it] }, { null })?.dir)
        assertNull(FfmpegLocator.locate(Platform.WindowsX64, { props[it] }, { null }), "needs .exe on Windows")
        assertNull(FfmpegLocator.locate(null, { props[it] }, { null }))
        // An installed app (resources folder set) ignores the override.
        val installed = mapOf(FfmpegLocator.OVERRIDE_PROPERTY to dir.path, "compose.application.resources.dir" to File(dir, "res").path)
        assertNull(FfmpegLocator.locate(Platform.LinuxX64, { installed[it] }, { null }))
        assertNull(FfmpegLocator.locate(Platform.LinuxX64, { installed[it] }, { if (it == FfmpegLocator.OVERRIDE_ENV) dir.path else null }))
        dir.deleteRecursively()
    }
}
