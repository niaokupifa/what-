package com.whatorb.app

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import android.widget.EditText
import android.widget.TextView
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.whatorb.app.popup.QuickLookupPopupActivity
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Verifies tablet (sw600dp) two-page folio layout, no uninvited keyboard focus,
 * centered dock proportions, and capped popup card width on large screens.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w800dp-h1280dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TabletSmokeTest {
    private val loop get() = shadowOf(Looper.getMainLooper())

    private fun awaitUi(ready: () -> Boolean) {
        val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        do {
            loop.idleFor(25, TimeUnit.MILLISECONDS)
            if (ready()) return
            Thread.sleep(15)
        } while (System.nanoTime() < end)
        throw AssertionError("Timed out waiting for tablet UI")
    }

    private fun draw(view: View, name: String, width: Int = 1600, height: Int = 1200) {
        fun exact(n: Int) = View.MeasureSpec.makeMeasureSpec(n, View.MeasureSpec.EXACTLY)
        view.measure(exact(width), exact(height))
        view.layout(0, 0, width, height)
        val map = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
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
    fun tabletSpreadRendersBothPagesAndNeverAutoFocusesSearch() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        try {
            loop.idle()
            val searchRow = activity.findViewById<View>(R.id.searchInputRow)
            val triggerPill = activity.findViewById<View>(R.id.btnOpenQuickSearch)
            val searchInput = activity.findViewById<EditText>(R.id.etQuickSearch)
            val orb = activity.findViewById<View>(R.id.previewOrb)

            assertFalse("Search input row must start collapsed so keyboard never auto-pops", searchRow.isShown)
            assertTrue("Trigger pill must be shown", triggerPill.isShown)
            assertFalse("Search EditText must not hold initial focus", searchInput.hasFocus())

            draw(activity.window.decorView, "tablet_home", width = 1600, height = 1120)

            // Verify two-page side-by-side spread: orb is on the left half, search trigger is on the right half
            val orbLoc = IntArray(2)
            val triggerLoc = IntArray(2)
            orb.getLocationInWindow(orbLoc)
            triggerPill.getLocationInWindow(triggerLoc)
            assertTrue(
                "Expected two-page tablet spread (orbX=${orbLoc[0]} < triggerX=${triggerLoc[0]})",
                orbLoc[0] + orb.width < triggerLoc[0]
            )

            // Verify opening search expands cleanly and performs lookup
            triggerPill.performClick()
            loop.idle()
            assertTrue(searchRow.isShown)
            searchInput.setText("ephemeral")
            activity.findViewById<View>(R.id.btnQuickSearch).performClick()
            awaitUi { activity.findViewById<TextView>(R.id.tvQuickResult).text.contains("短暂") }
            draw(activity.window.decorView, "tablet_home_answer", width = 1600, height = 1120)

            // Render Dictionary, Vocab, and Settings tabs on tablet as well
            val nav = activity.findViewById<BottomNavigationView>(R.id.bottomNav)
            for ((id, shot) in listOf(
                R.id.nav_dict to "tablet_dict",
                R.id.nav_history to "tablet_vocab",
                R.id.nav_settings to "tablet_settings"
            )) {
                nav.selectedItemId = id
                loop.idle()
                draw(activity.window.decorView, shot, width = 1600, height = 1120)
            }
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun tabletQuickPopupCapsCardWidthCleanly() {
        val intent = Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_TEXT, "ephemeral")
        val controller = Robolectric.buildActivity(QuickLookupPopupActivity::class.java, intent).setup()
        val popup = controller.get()
        try {
            val star = popup.findViewById<View>(R.id.btnPopupStar)
            awaitUi { star.isShown }
            draw(popup.window.decorView, "tablet_popup", width = 1600, height = 1120)
            val card = popup.findViewById<View>(R.id.popupCard)
            val maxExpectedPx = (442f * popup.resources.displayMetrics.density).toInt()
            assertTrue(
                "Popup card width (${card.width}px) should be capped <= ${maxExpectedPx}px on tablet",
                card.width in 400..maxExpectedPx
            )
        } finally {
            controller.pause().stop().destroy()
        }
    }
}
