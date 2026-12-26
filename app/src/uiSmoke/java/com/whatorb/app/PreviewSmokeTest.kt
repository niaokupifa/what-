package com.whatorb.app

import android.content.DialogInterface
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.view.descendants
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
import org.robolectric.shadows.ShadowDialog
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

    private fun draw(view: View, name: String, height: Int = 1600) {
        fun exact(n: Int) = View.MeasureSpec.makeMeasureSpec(n, View.MeasureSpec.EXACTLY)
        view.measure(exact(720), exact(height))
        view.layout(0, 0, 720, height)
        val map = Bitmap.createBitmap(720, height, Bitmap.Config.ARGB_8888)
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
            awaitUi { star.text.contains("已收藏") }
            val saved = runBlocking { activity.settingsRepo.history.list().first() }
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
            assertEquals("convection", runBlocking { activity.settingsRepo.history.list().first().query })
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
            assertFalse(runBlocking { repo.history.find("private example") != null })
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

    @Test
    fun favoriteReviewKeepsGradesAccessibleForLongDefinitions() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        try {
            loop.idle()
            val store = activity.settingsRepo.history
            runBlocking {
                val card = store.remember("convection", "n. 对流\n" + "Heat transfer between a surface and a moving fluid.\n".repeat(24))!!
                store.setStar(card.id, true)
                store.remember("conduction", "n. 热传导")
                store.remember("radiation", "n. 辐射")
            }
            activity.findViewById<BottomNavigationView>(R.id.bottomNav).selectedItemId = R.id.nav_history
            loop.idle()
            fun view(id: Int) = activity.findViewById<View>(id)
            fun text(id: Int) = activity.findViewById<TextView>(id).text.toString()
            val list = activity.findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.rvHistory)
            awaitUi { list.adapter?.itemCount == 3 && view(R.id.btnStartFlashcards).isEnabled }
            draw(activity.window.decorView, "vocab")
            view(R.id.chipFilterStarred).performClick()
            awaitUi { list.adapter?.itemCount == 1 && view(R.id.btnStartFlashcards).isEnabled }
            view(R.id.btnStartFlashcards).performClick()
            loop.idle()
            assertEquals("convection", text(R.id.tvFlashcardWord))
            assertEquals("剩余 1 张", text(R.id.tvFlashcardRemain))
            assertFalse(view(R.id.flashcardGradeRow).isShown)
            view(R.id.btnRevealCard).performClick()
            draw(activity.window.decorView, "review")
            val easy = view(R.id.btnGradeEasy)
            val rect = Rect()
            assertTrue(easy.getGlobalVisibleRect(rect))
            assertEquals(easy.height, rect.height())
            assertTrue(view(R.id.flashcardScroll).canScrollVertically(1))
            easy.performClick()
            awaitUi { text(R.id.tvFlashcardMastery) == "本轮已完成" }
            assertEquals(1, runBlocking { store.find("convection")!!.reviewCount })
            assertEquals(0, runBlocking { store.find("conduction")!!.reviewCount })
            assertEquals(2, runBlocking { store.due().count })
            view(R.id.btnStartFlashcards).performClick()
            assertTrue(view(R.id.listPanel).isShown)
            view(R.id.btnManage).performClick()
            loop.idle()
            val menu = ShadowDialog.getLatestDialog()
            assertTrue(menu.isShowing)
            menu.dismiss()
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun pastedLegacyDeckRequiresApprovalAndPreservesLocalCards() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        try {
            loop.idle()
            val store = activity.settingsRepo.history
            val local = runBlocking { store.remember("heat", "热量")!! }
            activity.findViewById<BottomNavigationView>(R.id.bottomNav).selectedItemId = R.id.nav_history
            loop.idle()

            fun previewImport(): AlertDialog {
                activity.findViewById<View>(R.id.btnManage).performClick()
                loop.idle()
                val menu = ShadowDialog.getLatestDialog() as AlertDialog
                val list = menu.listView
                val pasteIndex = (0 until list.count).first {
                    list.getItemAtPosition(it) == activity.getString(R.string.vocab_paste)
                }
                list.performItemClick(list.getChildAt(pasteIndex), pasteIndex, pasteIndex.toLong())
                loop.idle()
                val paste = ShadowDialog.getLatestDialog() as AlertDialog
                val input = (paste.window!!.decorView as android.view.ViewGroup).descendants.filterIsInstance<EditText>().single()
                input.setText("entropy\t熵<br>n.\tWhatOrb_Starred\nHEAT\t热\tWhatOrb_Starred\n")
                paste.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
                awaitUi { ShadowDialog.getLatestDialog() !== paste && ShadowDialog.getLatestDialog().isShowing }
                val confirm = ShadowDialog.getLatestDialog() as AlertDialog
                assertTrue(confirm.findViewById<TextView>(android.R.id.message)!!.text.contains("不含复习进度"))
                assertEquals(listOf(local), runBlocking { store.list() })
                return confirm
            }
            previewImport().getButton(DialogInterface.BUTTON_NEGATIVE).performClick()
            loop.idle()
            assertEquals(listOf(local), runBlocking { store.list() })
            previewImport().getButton(DialogInterface.BUTTON_POSITIVE).performClick()
            val list = activity.findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.rvHistory)
            awaitUi { list.adapter?.itemCount == 2 }
            val result = runBlocking { store.find("entropy")!! }
            assertTrue(result.starred)
            assertEquals("熵\nn.", result.answer)
            assertEquals(0, result.reviewCount)
            assertEquals(local, runBlocking { store.find("heat") })
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun continuousReviewUpdatesCountersAndResyncsAfterExit() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        try {
            loop.idle()
            val store = activity.settingsRepo.history
            val now = System.currentTimeMillis()
            runBlocking {
                store.restore(listOf(
                    WordHistoryItem(0, "entropy", "熵", now, true, 3, 15, reviewCount = 3),
                    WordHistoryItem(0, "enthalpy", "焓", now - 10, true, 2, 6, reviewCount = 2)
                ))
            }
            activity.findViewById<BottomNavigationView>(R.id.bottomNav).selectedItemId = R.id.nav_history
            loop.idle()
            fun view(id: Int) = activity.findViewById<View>(id)
            fun text(id: Int) = activity.findViewById<TextView>(id).text.toString()
            fun stats(due: Int, mastered: Int) = activity.getString(R.string.vocab_stats, due, mastered)
            awaitUi { text(R.id.tvSrsStats) == stats(2, 1) && view(R.id.btnStartFlashcards).isEnabled }
            view(R.id.btnStartFlashcards).performClick()
            assertEquals("entropy", text(R.id.tvFlashcardWord))
            view(R.id.btnRevealCard).performClick()
            view(R.id.btnGradeForgot).performClick()
            view(R.id.btnGradeForgot).performClick()
            awaitUi { text(R.id.tvSrsStats) == stats(1, 0) }
            assertEquals("enthalpy", text(R.id.tvFlashcardWord))
            assertFalse(view(R.id.flashcardGradeRow).isShown)
            runBlocking { store.remember("heat", "热量") }
            loop.idle()
            view(R.id.btnRevealCard).performClick()
            view(R.id.btnGradeEasy).performClick()
            awaitUi { text(R.id.tvSrsStats) == stats(0, 1) }
            assertEquals(4, runBlocking { store.find("entropy")!!.reviewCount })
            assertEquals(3, runBlocking { store.find("enthalpy")!!.reviewCount })
            view(R.id.btnStartFlashcards).performClick()
            awaitUi { text(R.id.tvSrsStats) == stats(1, 1) }
            assertTrue(view(R.id.listPanel).isShown)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun shortSearchViewportLeavesRoomForResultsAndPreservesTheQuery() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        try {
            loop.idle()
            runBlocking {
                activity.settingsRepo.history.remember("entropy", "熵")
                activity.settingsRepo.history.remember("enthalpy", "焓")
            }
            activity.findViewById<BottomNavigationView>(R.id.bottomNav).selectedItemId = R.id.nav_history
            loop.idle()
            val list = activity.findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.rvHistory)
            val search = activity.findViewById<EditText>(R.id.etFilterHistory)
            val panel = activity.findViewById<View>(R.id.listPanel).parent as View
            val finish = activity.findViewById<View>(R.id.btnFinishSearch)
            awaitUi { list.adapter?.itemCount == 2 }
            search.requestFocus()
            search.setText("焓")
            awaitUi { list.adapter?.itemCount == 1 }
            // Simulate 260 dp remaining above the keyboard and bottom tab bar.
            val originalHeight = panel.layoutParams.height
            panel.layoutParams = panel.layoutParams.apply { height = 520 }
            loop.idleFor(250, TimeUnit.MILLISECONDS)
            assertEquals(520, panel.height)
            assertTrue(finish.isShown)
            assertTrue("Visible list height was ${list.height}px", list.height >= 200)
            draw(panel, "shortSearch", 520)
            assertEquals("enthalpy", list.getChildAt(0).findViewById<TextView>(R.id.tvHistoryQuery).text.toString())
            finish.performClick()
            panel.layoutParams = panel.layoutParams.apply { height = originalHeight }
            loop.idleFor(250, TimeUnit.MILLISECONDS)
            assertFalse(finish.isShown)
            assertEquals("焓", search.text.toString())
            val review = activity.findViewById<View>(R.id.btnStartFlashcards)
            assertTrue(review.isShown)
            review.performClick()
            assertEquals("enthalpy", activity.findViewById<TextView>(R.id.tvFlashcardWord).text.toString())
        } finally {
            controller.pause().stop().destroy()
        }
    }
}
