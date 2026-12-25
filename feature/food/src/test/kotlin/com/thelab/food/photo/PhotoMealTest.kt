package com.thelab.food.photo

import android.Manifest
import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.media.ExifInterface
import android.net.Uri
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.core.app.ActivityOptionsCompat
import androidx.core.content.FileProvider
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import com.thelab.core.FeatureVisibility
import com.thelab.core.LocalFeatureVisibility
import com.thelab.core.Navigator
import com.thelab.core.data.FOOD_ENTRY
import com.thelab.core.data.LabStore
import com.thelab.core.data.Nutrients
import com.thelab.core.data.TARGETS
import com.thelab.core.data.Targets
import com.thelab.core.ui.LabTheme
import com.thelab.food.AddFood
import com.thelab.food.FoodFeature
import com.thelab.food.log.LocalNow
import com.thelab.food.log.Slot
import com.thelab.food.log.TODAY
import com.thelab.food.log.at
import com.thelab.food.log.oats
import com.thelab.food.log.time
import com.thelab.testing.PIXEL_9_PRO
import com.thelab.testing.saveScreenshot
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
import java.time.LocalDate

/** The camera and the gallery are pretend ones. Everything else is real, with a drawn picture of a plate. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = PIXEL_9_PRO)
class PhotoMealTest {
    @get:Rule
    val compose = createComposeRule()

    /** `FileProvider` remembers its folder for as long as the process runs, but every test here has another one. */
    @Before
    fun forgetTheLastTestsFolder() {
        val field = FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }
        (field.get(null) as MutableMap<*, *>).clear()
    }

    private val app = RuntimeEnvironment.getApplication() as Application
    private val store = LabStore.of(app)
    private val stack = mutableStateListOf<NavKey>(AddFood())
    private var allowsCamera = true
    private var takesPicture = true
    private var fromGallery: Uri? = null

    private val phone = object : ActivityResultRegistryOwner {
        override val activityResultRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
                when (contract) {
                    is ActivityResultContracts.TakePicture -> {
                        if (takesPicture) app.contentResolver.openOutputStream(input as Uri)!!.use { it.write(cameraPhoto()) }
                        dispatchResult(requestCode, takesPicture)
                    }
                    is ActivityResultContracts.RequestPermission -> {
                        assertEquals(Manifest.permission.CAMERA, input)
                        dispatchResult(requestCode, allowsCamera)
                    }
                    else -> dispatchResult(requestCode, fromGallery)
                }
            }
        }
    }

    /** Lying on its side with a note to turn it, as phones save them, and with a made-up place. */
    private fun cameraPhoto(): ByteArray {
        val bitmap = Bitmap.createBitmap(2400, 1800, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).apply {
            fun dot(x: Float, y: Float, size: Float, color: Int) = drawCircle(x, y, size, Paint().also { it.color = color })
            drawColor(Color.rgb(120, 90, 70))
            dot(1200f, 900f, 800f, Color.WHITE)
            dot(900f, 800f, 300f, Color.rgb(200, 150, 80))
            dot(1500f, 1000f, 320f, Color.rgb(70, 140, 60))
        }
        val file = File.createTempFile("camera", ".jpg")
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        ExifInterface(file.path).apply {
            setAttribute(ExifInterface.TAG_ORIENTATION, "${ExifInterface.ORIENTATION_ROTATE_90}")
            setAttribute(ExifInterface.TAG_GPS_LATITUDE, "1/1,2/1,3/1")
            setAttribute(ExifInterface.TAG_GPS_LATITUDE_REF, "N")
            setAttribute(ExifInterface.TAG_GPS_LONGITUDE, "4/1,5/1,6/1")
            setAttribute(ExifInterface.TAG_GPS_LONGITUDE_REF, "E")
            setAttribute(ExifInterface.TAG_MODEL, "Made-up camera")
            saveAttributes()
        }
        return file.readBytes()
    }

    private fun folder() = File(app.cacheDir, "meal-photos").listFiles().orEmpty().toList()

    private fun show(first: NavKey = AddFood(), visibility: FeatureVisibility = FeatureVisibility()) {
        runBlocking {
            store.edit {
                add(FOOD_ENTRY, oats(0, "07:50"))
                addVersion(TARGETS, Targets(LocalDate.parse("2031-01-01"), Nutrients(2_800_000, 175_000, 340_000, 80_000, null), null, null))
            }
        }
        stack.apply { clear(); add(first) }
        val navigator = object : Navigator {
            override fun open(screen: NavKey) {
                stack += screen
            }
            override fun back() {
                stack.removeAt(stack.lastIndex)
            }
        }
        val provider = entryProvider<NavKey> { with(FoodFeature) { screens(navigator) } }
        compose.setContent {
            CompositionLocalProvider(
                LocalNow provides { time("12:20") },
                LocalFeatureVisibility provides visibility,
                LocalActivityResultRegistryOwner provides phone,
            ) {
                LabTheme { Surface(color = MaterialTheme.colorScheme.background) { key(stack.last()) { provider(stack.last()).Content() } } }
            }
        }
    }

    private fun waitFor(text: String) =
        compose.waitUntil(10_000) { compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty() }
    private fun waitUntilReady() =
        compose.waitUntil(10_000) { compose.onAllNodes(hasText("Share with Claude") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
    private fun picture(name: String) = compose.onNode(isRoot()).saveScreenshot(name)

    private fun openAndTake() {
        show()
        compose.onNodeWithText("Photo").performClick()
        compose.onNodeWithText("Take a photo").performClick()
        waitUntilReady()
    }

    @Test
    fun aPhotoIsSharedWithWhatIsLeftAndNothingElse() {
        show()
        waitFor("Quick add")
        picture("photo-add-food")
        compose.onNodeWithText("Photo").performClick()
        waitFor("How it works")
        picture("photo-start")
        compose.onNodeWithText("Take a photo").performClick()
        waitUntilReady()
        picture("photo-ready")
        val text = """
            I ate this. Estimate the portion, calories, protein, carbs, fat and fiber. If something you can't see could change the calories a lot, such as oil or a filling, ask me one short question first.
            Then suggest it as one food entry, marked as an estimate, with the connector of The Lab, the app I track my food in, so that I can approve it there. If you don't have that connector, write the numbers out for me instead.

            Eaten: Sat, Apr 5, 2031 at 12:20 PM (UTC-05:00)

            That day, without this meal:
            Calories: 2,573 kcal left
            Protein: 167.1 g left
            Carbs: 299.4 g left
            Fat: 76.1 g left
        """.trimIndent()
        compose.onNodeWithText(text).assertExists()
        assertNull("nothing leaves before the tap", shadowOf(app).nextStartedActivity)

        compose.onNodeWithText("Share with Claude").performClick()
        waitFor("Share again")
        val share = shadowOf(app).nextStartedActivity.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)!!
        assertEquals(Intent.ACTION_SEND to "image/jpeg", share.action to share.type)
        assertEquals(text, share.getStringExtra(Intent.EXTRA_TEXT))
        assertTrue(share.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        val shared = folder().single()
        assertEquals("the camera's own file is gone", MealPhotos.uriOf(app, shared), share.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java))
        assertEquals(1, runBlocking { store.read { all(FOOD_ENTRY) } }.size)
        picture("photo-shared")
    }

    @Test
    fun theSharedPhotoIsUprightSmallerAndSaysNothingAboutThePlace() {
        openAndTake()
        val shared = folder().single()
        val bitmap = BitmapFactory.decodeFile(shared.path)
        assertEquals(1176 to 1568, bitmap.width to bitmap.height)
        val notes = ExifInterface(shared.path)
        listOf(ExifInterface.TAG_GPS_LATITUDE, ExifInterface.TAG_GPS_LONGITUDE, ExifInterface.TAG_MODEL).forEach { assertNull(it, notes.getAttribute(it)) }
    }

    @Test
    @Config(qualifiers = "+night")
    fun dark() {
        openAndTake()
        picture("photo-ready-dark")
    }

    @Test
    fun largeTextStillFits() {
        RuntimeEnvironment.setFontScale(1.5f)
        openAndTake()
        picture("photo-ready-large-text")
    }

    @Test
    fun withoutTheCameraAPhotoCanStillBeChosen() {
        allowsCamera = false
        show(PhotoMeal())
        compose.onNodeWithText("Take a photo").performClick()
        waitFor("The Lab may not use the camera.")
        picture("photo-no-camera")
        val photo = File(app.cacheDir, "meal-photos/from-gallery.jpg").apply { parentFile!!.mkdirs(); writeBytes(cameraPhoto()) }
        fromGallery = MealPhotos.uriOf(app, photo)
        compose.onNodeWithText("Choose a photo").performClick()
        waitUntilReady()
        assertTrue("the owner's own photo stays", photo.exists())
    }

    @Test
    fun aBrokenPhotoSaysSoAndACancelledOneLeavesNothing() {
        val broken = File(app.cacheDir, "meal-photos/broken.jpg").apply { parentFile!!.mkdirs(); writeText("not a picture") }
        fromGallery = MealPhotos.uriOf(app, broken)
        show(PhotoMeal())
        compose.onNodeWithText("Choose a photo").performClick()
        waitFor("That photo can't be opened.")
        takesPicture = false
        compose.onNodeWithText("Take a photo").performClick()
        compose.waitUntil(10_000) { folder() == listOf(broken) }
        compose.onNodeWithText("Take a photo").assertIsEnabled()
        assertEquals(0, compose.onAllNodesWithText("Share with Claude").fetchSemanticsNodes().size)
    }

    @Test
    fun oldPhotosAreDeletedAndNewOnesStay() {
        val now = System.currentTimeMillis()
        val old = MealPhotos.newFile(app).apply { writeText("old"); setLastModified(now - 61 * 60_000) }
        val new = MealPhotos.newFile(app).apply { writeText("new") }
        MealPhotos.deleteOld(app, now)
        assertEquals(false to true, old.exists() to new.exists())
    }

    @Test
    fun plannedFoodHasNoPhotoButton() {
        show(AddFood(Slot(TODAY.plusDays(1), 12)))
        waitFor("Quick add")
        compose.onNodeWithText("Photo").assertDoesNotExist()
        compose.runOnIdle { stack.apply { clear(); add(AddFood(opened = 1)) } }
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Photo").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun theButtonCanBeHidden() {
        show(visibility = FeatureVisibility(setOf(PHOTO_PART.id)))
        waitFor("Quick add")
        compose.onNodeWithText("Photo").assertDoesNotExist()
    }

    @Test
    fun aLateSnackSaysWhichDayItCountsToward() {
        val text = photoText(Slot(TODAY.minusDays(1)).at(time("01:10")), null)
        assertTrue(text, text.endsWith("Eaten: Sat, Apr 5, 2031 at 1:10 AM (UTC-05:00)\nCount it toward the day before, Fri, Apr 4, 2031."))
        assertFalse("without this meal" in text)
    }
}
