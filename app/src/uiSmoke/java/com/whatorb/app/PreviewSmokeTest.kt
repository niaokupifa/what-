package com.whatorb.app

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.widget.EditText
import android.widget.TextView
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.whatorb.app.data.AiConfig
import com.whatorb.app.data.LookupMode
import com.whatorb.app.data.SettingsRepository
import com.whatorb.app.data.WordHistoryItem
import com.whatorb.app.databinding.OverlayChatBarBinding
import com.whatorb.app.ocr.cropSelection
import com.whatorb.app.overlay.FloatingReview
import com.whatorb.app.popup.QuickLookupPopupActivity
import com.whatorb.app.srs.ReviewQuality
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.concurrent.TimeUnit

/** Opt in with -PuiSmoke. Uses the packaged database and Android's SQLite bindings. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PreviewSmokeTest {
    private val loop get() = shadowOf(Looper.getMainLooper())

    private fun awaitUi(ready: () -> Boolean) {
        val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        do {
            loop.idleFor(25, TimeUnit.MILLISECONDS)
            if (ready()) return
            Thread.sleep(15)
        } while (System.nanoTime() < end)
        throw AssertionError("Timed out waiting for lookup UI")
    }

    private fun draw(view: View, name: String) {
        fun exact(n: Int) = View.MeasureSpec.makeMeasureSpec(n, View.MeasureSpec.EXACTLY)
        view.measure(exact(720), exact(1600))
        view.layout(0, 0, 720, 1600)
        val map = Bitmap.createBitmap(720, 1600, Bitmap.Config.ARGB_8888)
        try {
            view.draw(Canvas(map))
            System.getProperty("whatorb.screenshots")?.let { dir ->
                File(dir, "$name.png").outputStream().use { map.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
        } finally {
            map.recycle()
        }
    }

    @Test
    fun lookupFavoriteAndNavigation() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        try {
            loop.idle()
            val search = activity.findViewById<EditText>(R.id.etQuickSearch)
            draw(activity.window.decorView, "home")
            val dict = activity.dictionaryManager
            val cfg = AiConfig()
            runBlocking {
                assertEquals("thermodynamics", dict.lookupLocal(cfg, "thermodynamcs")?.lookupTerm)
                assertEquals("缓解", dict.lookupLocal(cfg, "缓解用英文怎么说")?.lookupTerm)
                assertTrue(dict.lookupLocal(cfg, "This sentence will be analyzed in a local dictionary.")!!.isSentence)
                assertNull(dict.lookupLocal(cfg.copy(lookupMode = LookupMode.MDX_ONLY), "This sentence has no MDX."))
            }
            search.setText("What does entropy mean?")
            activity.findViewById<View>(R.id.btnQuickSearch).performClick()
            val star = activity.findViewById<TextView>(R.id.btnQuickStar)
            awaitUi { star.isShown }
            assertTrue(activity.findViewById<TextView>(R.id.tvQuickResult).text.contains("熵"))
            star.performClick()
            val saved = activity.settingsRepo.loadHistory().first()
            assertEquals("entropy", saved.query)
            assertTrue(saved.starred)
            draw(activity.window.decorView, "answer")
            for (id in listOf(R.id.nav_dict, R.id.nav_history, R.id.nav_settings, R.id.nav_home)) {
                activity.findViewById<BottomNavigationView>(R.id.bottomNav).selectedItemId = id
                loop.idle()
                draw(activity.window.decorView, "page$id")
            }
            assertTrue(star.text.contains("已收藏"))

            search.setText("convetion")
            activity.findViewById<View>(R.id.btnQuickSearch).performClick()
            val alternatives = activity.findViewById<android.view.ViewGroup>(R.id.spellingAlternatives)
            awaitUi { alternatives.isShown }
            draw(activity.window.decorView, "suggestions")
            (0 until alternatives.childCount).map { alternatives.getChildAt(it) as TextView }
                .first { it.text.toString() == "convection" }.performClick()
            awaitUi { star.isShown }
            assertEquals("convection", search.text.toString())
            assertEquals("convection", activity.settingsRepo.loadHistory().first().query)
            assertFalse(alternatives.isShown)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun floatingCardRequiresAnExplicitGrade() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            val bar = OverlayChatBarBinding.inflate(LayoutInflater.from(controller.get()))
            var quality: ReviewQuality? = null
            val card = WordHistoryItem(2, "entropy", "熵", 1)
            FloatingReview(bar, card) { quality = it }.show()
            assertEquals(card.query, bar.tvAnswer.text.toString())
            assertEquals(View.GONE, bar.btnReviewHard.visibility)
            assertNull(quality)
            bar.btnReviewReveal.performClick()
            assertEquals(card.answer, bar.tvAnswer.text.toString())
            assertNull(quality)
            bar.btnReviewEasy.performClick()
            assertEquals(ReviewQuality.EASY, quality)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun sharedTextRequiresConsentEvenInAiOnlyMode() {
        val repo = SettingsRepository(RuntimeEnvironment.getApplication())
        val saved = repo.loadConfig()
        repo.saveConfig(AiConfig(lookupMode = LookupMode.AI_ONLY, apiKey = "dummy", baseUrl = "https://example.invalid"))
        val intent = Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_TEXT, "private example")
        val controller = Robolectric.buildActivity(QuickLookupPopupActivity::class.java, intent).setup()
        try {
            val popup = controller.get()
            val badge = popup.findViewById<TextView>(R.id.tvPopupBadge)
            awaitUi { badge.text != "正在查询…" }
            assertEquals("等待确认", badge.text.toString())
            assertTrue(popup.findViewById<View>(R.id.btnPopupAi).isEnabled)
            assertFalse(repo.loadHistory().any { it.query == "private example" })
        } finally {
            controller.pause().stop().destroy()
            repo.saveConfig(saved)
        }
    }

    @Test
    fun ocrCropKeepsFullFrameAliveAndExcludesRowPadding() {
        val full = Bitmap.createBitmap(IntArray(100), 10, 10, Bitmap.Config.ARGB_8888)
        val image = cropSelection(full, Rect(0, 0, 10, 10))
        assertFalse(image.isRecycled)
        image.recycle()
        val padded = Bitmap.createBitmap(48, 32, Bitmap.Config.ARGB_8888)
        val crop = cropSelection(padded, Rect(16, 0, 32, 32), 32)
        assertTrue(padded.isRecycled)
        assertEquals(24, crop.width)
        assertEquals(32, crop.height)
        crop.recycle()
    }
}
