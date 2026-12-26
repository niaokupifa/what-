package com.whatorb.app.overlay

import android.view.View
import com.whatorb.app.data.WordHistoryItem
import com.whatorb.app.databinding.OverlayChatBarBinding
import com.whatorb.app.srs.ReviewQuality

/** Opening, revealing and dismissing a card must not change its schedule. */
internal class FloatingReview(
    private val views: OverlayChatBarBinding,
    private val card: WordHistoryItem,
    private val grade: (ReviewQuality) -> Unit
) {
    fun show() = with(views) {
        reviewRow.visibility = View.VISIBLE
        tvAnswer.text = card.query
        answerScroll.scrollTo(0, 0)
        setRevealed(false)
        btnReviewReveal.setOnClickListener {
            tvAnswer.text = card.answer
            answerScroll.scrollTo(0, 0)
            setRevealed(true)
        }
        btnReviewForgot.setOnClickListener { grade(ReviewQuality.FORGOT) }
        btnReviewHard.setOnClickListener { grade(ReviewQuality.HARD) }
        btnReviewEasy.setOnClickListener { grade(ReviewQuality.EASY) }
    }

    private fun setRevealed(revealed: Boolean) = with(views) {
        btnReviewReveal.visibility = if (revealed) View.GONE else View.VISIBLE
        val visible = if (revealed) View.VISIBLE else View.GONE
        btnReviewForgot.visibility = visible
        btnReviewHard.visibility = visible
        btnReviewEasy.visibility = visible
    }
}
