package com.whatorb.app.ocr

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import com.whatorb.app.overlay.FloatingOrbService

/**
 * Transparent trampoline activity that requests Android MediaProjection screen capture consent
 * and delivers the resulting token back to [FloatingOrbService].
 */
class ScreenCapturePermissionActivity : Activity() {

    private var startSelectionAfterGrant = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        startSelectionAfterGrant = intent.getBooleanExtra(EXTRA_START_SELECTION, true)

        val projectionManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        @Suppress("DEPRECATION")
        startActivityForResult(projectionManager.createScreenCaptureIntent(), REQ_CAPTURE)
    }

    @Deprecated("Uses classic Activity result API to remain ultra-lightweight without AppCompat theme overhead")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_CAPTURE) {
            val serviceIntent = Intent(this, FloatingOrbService::class.java).apply {
                action = FloatingOrbService.ACTION_MEDIA_PROJECTION_RESULT
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_RESULT_DATA, data)
                putExtra(EXTRA_START_SELECTION, startSelectionAfterGrant)
            }
            startService(serviceIntent)
        }
        finish()
        overridePendingTransition(0, 0)
    }

    companion object {
        private const val REQ_CAPTURE = 9021
        const val EXTRA_RESULT_CODE = "mp_result_code"
        const val EXTRA_RESULT_DATA = "mp_result_data"
        const val EXTRA_START_SELECTION = "start_selection_after_grant"

        fun launch(context: Context, startSelectionAfterGrant: Boolean = true) {
            val intent = Intent(context, ScreenCapturePermissionActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION
                putExtra(EXTRA_START_SELECTION, startSelectionAfterGrant)
            }
            context.startActivity(intent)
        }
    }
}
