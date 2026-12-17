package app.editorcut.desktop.core.video

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TimelineTest {
    private fun video(sec: Long, path: String = "a.mp4") = Clip(0, path, ClipKind.Video, sec * US_PER_SECOND, 0, sec * US_PER_SECOND, 1920, 1080, true, 30.0)
    private fun photo() = Clip(0, "p.jpg", ClipKind.Photo, Timeline.MAX_PHOTO_US, 0, Timeline.PHOTO_US, 1000, 1500, false)

    @Test
    fun addTrimSplitJoin() {
        var p = Timeline.add(VideoProject(), listOf(video(10), photo(), video(4, "b.mp4")))
        assertEquals(listOf(1L, 2L, 3L), p.clips.map { it.id })
        assertEquals(17 * US_PER_SECOND, p.durationUs)
        // Trim the first clip to 2..7 s.
        p = Timeline.trim(p, 1, 2 * US_PER_SECOND, 7 * US_PER_SECOND)
        assertEquals(5 * US_PER_SECOND, p.clips[0].durationUs)
        // Split at 1 s on the timeline: 2..3 and 3..7 inside the file.
        p = Timeline.split(p, US_PER_SECOND)
        assertEquals(4, p.clips.size)
        assertEquals(2 * US_PER_SECOND to 3 * US_PER_SECOND, p.clips[0].inUs to p.clips[0].outUs)
        assertEquals(3 * US_PER_SECOND to 7 * US_PER_SECOND, p.clips[1].inUs to p.clips[1].outUs)
        assertEquals(12 * US_PER_SECOND, p.durationUs) // splitting changes nothing in length
        // Split a photo in its middle: two photos of 1.5 s.
        p = Timeline.split(p, 5 * US_PER_SECOND + 1_500_000)
        assertEquals(listOf(1_500_000L, 1_500_000L), p.clips.filter { it.kind == ClipKind.Photo }.map { it.durationUs })
        // Too close to a cut: nothing happens.
        assertEquals(p, Timeline.split(p, US_PER_SECOND + 50_000))
        // Reorder and delete.
        val last = p.clips.last().id
        p = Timeline.move(p, last, 0)
        assertEquals(last, p.clips.first().id)
        p = Timeline.remove(p, last)
        assertEquals(4, p.clips.size)
        assertEquals(p.clips.map { it.id }.toSet().size, p.clips.size, "ids stay unique")
    }

    @Test
    fun limitsAreKept() {
        var p = Timeline.add(VideoProject(), listOf(video(10)))
        p = Timeline.trim(p, 1, 9_990_000, 20 * US_PER_SECOND)
        assertTrue(p.clips[0].durationUs >= Timeline.MIN_CLIP_US)
        assertTrue(p.clips[0].outUs <= 10 * US_PER_SECOND)
        p = Timeline.trim(p, 1, -5, -1)
        assertEquals(0L, p.clips[0].inUs)
        p = Timeline.setVolume(p, 1, Float.NaN)
        assertEquals(1f, p.clips[0].volume)
        p = Timeline.setVolume(p, 1, 9f)
        assertEquals(2f, p.clips[0].volume)
        p = Timeline.add(VideoProject(), listOf(photo()))
        p = Timeline.setPhotoDuration(p, 1, Long.MAX_VALUE)
        assertEquals(Timeline.MAX_PHOTO_US, p.clips[0].durationUs)
        // Not more than MAX_CLIPS.
        val many = Timeline.add(VideoProject(), List(Timeline.MAX_CLIPS + 20) { video(1) })
        assertEquals(Timeline.MAX_CLIPS, many.clips.size)
    }

    @Test
    fun whereIsTime() {
        val p = Timeline.add(VideoProject(), listOf(video(2), video(3)))
        assertEquals(0 to 0L, p.at(0))
        assertEquals(1 to 500_000L, p.at(2_500_000))
        assertEquals(1 to 3 * US_PER_SECOND, p.at(99 * US_PER_SECOND))
        assertNull(VideoProject().at(0))
        assertEquals(2 * US_PER_SECOND, Timeline.snap(p, 2_080_000, 100_000))
        assertEquals(2_300_000L, Timeline.snap(p, 2_300_000, 100_000))
        assertEquals("1:05.3", formatTime(65_300_000))
        assertEquals("1:01:01", formatTime(3661 * US_PER_SECOND, tenths = false))
    }

    @Test
    fun frameSizes() {
        val wide = Timeline.add(VideoProject(), listOf(video(2)))
        assertEquals(1920 to 1080, wide.frameSize())
        assertEquals(1080 to 1920, Timeline.setAspect(wide, Aspect.Tall).frameSize())
        assertEquals(1536 to 1920, Timeline.setAspect(wide, Aspect.Portrait).frameSize())
        val tallPhoto = Timeline.add(VideoProject(), listOf(photo()))
        assertEquals(1280 to 1920, tallPhoto.frameSize())
        assertEquals(1920 to 1080, VideoProject().frameSize())
    }

    @Test
    fun badProjectsAreRepaired() {
        val raw = VideoProject(
            clips = listOf(
                video(5).copy(id = 3, inUs = 9 * US_PER_SECOND, outUs = 2 * US_PER_SECOND), // in after out
                video(5).copy(id = 3, fps = Double.NaN, volume = Float.POSITIVE_INFINITY), // same id
                video(5).copy(id = 7, path = "")
            ),
            nextId = 1
        )
        val p = Timeline.sanitized(raw)
        assertEquals(1, p.clips.size)
        assertNull(p.clips[0].fps)
        assertEquals(1f, p.clips[0].volume)
        assertTrue(p.nextId > p.clips.maxOf { it.id })
        // Saved and read back unchanged.
        val json = Json.encodeToString(VideoProject.serializer(), p)
        assertEquals(p, Json.decodeFromString(VideoProject.serializer(), json))
    }

    @Test
    fun projectFilesFromOthersAreMadeSafe() {
        val win = System.getProperty("os.name").lowercase().startsWith("windows")
        val local = if (win) "C:\\Videos\\a.mp4" else "/home/me/a.mp4"
        assertTrue(Timeline.isSafeLocalPath(local))
        for (bad in listOf("\\\\server\\share\\a.mp4", "//server/share/a.mp4", "\\\\?\\C:\\a.mp4", "\\\\.\\pipe\\x",
                           "a.mp4", "", "C:\\x\\a\nb.mp4", (if (win) "C:\\x\\CON.mp4" else "/x/CON.mp4"))) {
            assertFalse(Timeline.isSafeLocalPath(bad), bad)
        }
        val good = Clip(1, local, ClipKind.Video, 5_000_000, 0, 5_000_000, 640, 360, true)
        val p = VideoProject(listOf(good, good.copy(id = 2, path = "\\\\server\\x.mp4")), nextId = 3)
        assertEquals(listOf(1L), Timeline.sanitizedFromFile(p).clips.map { it.id })

        // Ids near the top are given again from 1; a photo always starts at 0.
        val huge = VideoProject(listOf(good.copy(id = Long.MAX_VALUE), good.copy(id = 5)), nextId = Long.MAX_VALUE)
        val fixed = Timeline.sanitized(huge)
        assertEquals(listOf(1L, 2L), fixed.clips.map { it.id })
        assertEquals(3L, fixed.nextId)
        val photo = Clip(1, local, ClipKind.Photo, 0, 2_000_000, 5_000_000, 100, 100, false)
        val fp = Timeline.sanitized(photo)
        assertEquals(0L to 3_000_000L, fp.inUs to fp.outUs)
    }
}
