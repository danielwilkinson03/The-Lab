package com.thelab.core.ui

import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.media.ExifInterface
import android.net.Uri
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.core.app.ActivityOptionsCompat
import androidx.core.content.FileProvider
import com.thelab.testing.PIXEL_9_PRO
import com.thelab.testing.saveScreenshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

/** Made-up cards. The gallery is a pretend one, and everything else is real. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = PIXEL_9_PRO)
class ShareCardsTest {
    @get:Rule
    val compose = createComposeRule()

    private val app = RuntimeEnvironment.getApplication() as Application
    private val folder = File(app.cacheDir, "share-cards")
    private var fromGallery: Uri? = null

    private val rows = ShareExtra("Exercises", rows = List(10) { "Made-up exercise ${it + 1}" to "${100 + 5 * it} lb × 8" })
    private val workout = ShareSubject(
        "workout", "Whole workout",
        ShareCard("Upper A", "30", "sets done", listOf(rows, ShareExtra("Time", listOf("Done in 52 min"))), "2030"),
        ShareCard("Upper A", "30", "sets done", listOf(ShareExtra("Exercises", rows = rows.rows.map { it.first to "3 sets" }), ShareExtra("Time", listOf("Done in 52 min"))), "2030"),
    )
    private val record = ShareSubject("bench", "Bench press record", ShareCard("New record", "190 lb × 8", "Bench press"), ShareCard("New record", "+2.7%", "Bench press"))
    private val run = ShareSubject("run", "Run", ShareCard("Run", "3 mi in 30:00", null))

    /** `FileProvider` remembers its folder for as long as the process runs, but every test here has another one. */
    @Before
    fun forgetTheLastTestsFolder() {
        val field = FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }
        (field.get(null) as MutableMap<*, *>).clear()
    }

    private val phone = object : ActivityResultRegistryOwner {
        override val activityResultRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
                dispatchResult(requestCode, fromGallery)
            }
        }
    }

    private fun show(subjects: List<ShareSubject>?, start: String? = null) = compose.setContent {
        CompositionLocalProvider(LocalActivityResultRegistryOwner provides phone) {
            LabTheme { LabHued(LabHue.ORANGE) { Surface(color = MaterialTheme.colorScheme.background) { ShareCardScreen(subjects, start, onBack = {}) } } }
        }
    }

    private fun shows(text: String) = compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()
    private fun tap(text: String) = compose.onNode(hasText(text) and hasClickAction()).performScrollTo().performClick()
    private fun picture(name: String) = compose.onNode(isRoot()).saveScreenshot(name)

    /** Taps Send, and gives the one file that would leave the phone. */
    private fun send(type: String): File {
        assertNull("nothing leaves before Send", shadowOf(app).nextStartedActivity)
        val before = folder.listFiles().orEmpty().toSet()
        compose.onNodeWithText("Send").performClick()
        var sheet: Intent? = null
        compose.waitUntil(10_000) { shadowOf(app).nextStartedActivity?.also { sheet = it } != null }
        assertEquals(Intent.ACTION_CHOOSER, sheet!!.action)
        val share = sheet!!.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)!!
        assertEquals(Intent.ACTION_SEND to type, share.action to share.type)
        assertEquals("only the picture goes along", setOf(Intent.EXTRA_STREAM), share.extras!!.keySet())
        assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, share.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION)
        val file = (folder.listFiles().orEmpty().toSet() - before).single()
        assertEquals(file.name, share.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)!!.lastPathSegment)
        return file
    }

    private fun File.keepAs(name: String): Bitmap {
        copyTo(File("build/screenshots/$name.$extension").apply { parentFile!!.mkdirs() }, overwrite = true)
        return BitmapFactory.decodeFile(path)
    }

    @Test
    fun sendsWhatItShows() {
        show(listOf(workout, record), start = "bench")
        assertTrue(shows("190 lb × 8"))
        picture("share-black")
        val black = send("image/png").keepAs("sent-black")
        assertTrue("${black.width}", black.width > 1000)
        assertEquals(Color.rgb(0x0F, 0x0F, 0x0E), black.getPixel(3, 3))
        tap("Chalk")
        picture("share-chalk")
        assertEquals(Color.rgb(0xF1, 0xF1, 0xED), send("image/png").keepAs("sent-chalk").getPixel(3, 3))
        tap("See-through")
        picture("share-see-through")
        assertEquals("nothing behind it", 0, Color.alpha(send("image/png").keepAs("sent-see-through").getPixel(3, 3)))
    }

    @Test
    fun weightsAndExtrasCanBeLeftOff() {
        show(listOf(workout, record))
        assertTrue(shows("100 lb × 8") && shows("and 2 more"))
        picture("share-workout")
        send("image/png").keepAs("sent-workout")
        tap("Weights")
        assertTrue(shows("3 sets"))
        assertTrue(!shows(" lb"))
        picture("share-workout-without-weights")
        tap("Time")
        assertTrue(!shows("52 min"))
        tap("Bench press record")
        assertTrue(shows("+2.7%"))
        assertTrue(!shows("190"))
        picture("share-record-without-weights")
    }

    @Test
    fun theChoicesAreThereNextTime() {
        app.getSharedPreferences("share_cards", 0).edit().putString("look", "CHALK").putBoolean("hide_weights", true).putStringSet("off", setOf("Exercises")).apply()
        show(listOf(workout))
        assertTrue(!shows("Made-up exercise") && shows("52 min"))
        picture("share-as-last-time")
    }

    /** A drawn gym: a bright window over a dark floor, with a note of a made-up place, as phones save them. */
    private fun photo(): File {
        val bitmap = Bitmap.createBitmap(1200, 1600, Bitmap.Config.ARGB_8888)
        for (y in 0 until 1600) for (x in 0 until 1200) bitmap.setPixel(x, y, if (y < 1100) Color.rgb(200, 205, 190) else Color.rgb(90, 80, 70))
        val file = File(app.cacheDir, "made-up.jpg")
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        ExifInterface(file.path).run {
            setAttribute(ExifInterface.TAG_GPS_LATITUDE, "10/1,0/1,0/1")
            setAttribute(ExifInterface.TAG_GPS_LATITUDE_REF, "N")
            setAttribute(ExifInterface.TAG_MODEL, "Made-up camera")
            saveAttributes()
        }
        return file
    }

    @Test
    fun goesOnAPhoto() {
        fromGallery = Uri.fromFile(photo())
        show(listOf(record))
        tap("See-through")
        tap("Put it on a photo")
        compose.waitUntil(10_000) { shows("Take the photo off") }
        compose.waitForIdle()
        picture("share-photo")
        val file = send("image/jpeg")
        val sent = file.keepAs("sent-photo")
        assertTrue("the photo is behind it", Color.red(sent.getPixel(30, 30)) in 190..210)
        ExifInterface(file.path).run {
            assertNull(getAttribute(ExifInterface.TAG_GPS_LATITUDE))
            assertNull(getAttribute(ExifInterface.TAG_MODEL))
        }
        tap("Take the photo off")
        assertEquals(0, Color.alpha(BitmapFactory.decodeFile(send("image/png").path).getPixel(3, 3)))
    }

    @Test
    fun aBrokenPhotoSaysSo() {
        fromGallery = Uri.fromFile(File(app.cacheDir, "broken.jpg").apply { writeText("not a photo") })
        show(listOf(run))
        tap("See-through")
        tap("Put it on a photo")
        compose.waitUntil(10_000) { shows("That photo can't be read") }
        picture("share-broken-photo")
        // It can still go without one.
        tap("Take the photo off")
        send("image/png")
    }

    @Test
    @Config(qualifiers = "+night")
    fun largeTextInTheDark() {
        RuntimeEnvironment.setFontScale(1.5f)
        show(listOf(workout, record), start = "bench")
        picture("share-large-text")
    }

    @Test
    fun nothingLeft() {
        show(emptyList())
        assertTrue(shows("There is nothing left to show") && compose.onAllNodes(hasText("Send")).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun picturesAreGoneAfterAnHour() {
        val old = File(folder.apply { mkdirs() }, "old.png").apply { writeText("made up") }
        val new = File(folder, "new.png").apply { writeText("made up") }
        val now = System.currentTimeMillis()
        old.setLastModified(now - 61 * 60_000)
        new.setLastModified(now - 59 * 60_000)
        ShareCards.deleteOld(app, now)
        assertEquals(listOf("new.png"), folder.list()!!.toList())
    }

    @Test
    fun percents() {
        assertEquals("2.7%", percentUp(185, 190))
        assertEquals("10%", percentUp(100, 110))
        assertNull(percentUp(100_000, 100_010))
        assertNull(percentUp(0, 10))
        assertNull(percentUp(10, 9))
    }
}
