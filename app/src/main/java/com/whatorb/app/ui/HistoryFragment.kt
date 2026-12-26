package com.whatorb.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.whatorb.app.MainActivity
import com.whatorb.app.R
import com.whatorb.app.data.HistoryPolicy
import com.whatorb.app.data.WordHistoryItem
import com.whatorb.app.databinding.FragmentHistoryBinding
import com.whatorb.app.databinding.ItemHistoryBinding
import com.whatorb.app.srs.ReviewQuality
import com.whatorb.app.srs.SrsEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class HistoryFragment : Fragment(R.layout.fragment_history) {
    private var views: FragmentHistoryBinding? = null
    private val repo get() = (requireActivity() as MainActivity).settingsRepo
    private val transfers = VocabularyFiles(this) { busy ->
        views?.transferProgress?.isVisible = busy
        views?.btnManage?.isEnabled = !busy
    }
    private val exitReview = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() = setReview(false)
    }

    private var loaded = emptyList<WordHistoryItem>()
    private var queue = ArrayDeque<WordHistoryItem>()
    private var masteredCount = 0
    private var reviewing = false
    private var revealedId: Long? = null
    private var grading = false
    private var filterJob: Job? = null
    private var loadJob: Job? = null
    private lateinit var adapter: HistoryAdapter

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val b = FragmentHistoryBinding.bind(view)
        views = b
        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, exitReview)
        adapter = HistoryAdapter(::openCard) { item ->
            viewLifecycleOwner.lifecycleScope.launch { repo.history.setStar(item.id, !item.starred) }
        }
        b.rvHistory.layoutManager = LinearLayoutManager(requireContext())
        b.rvHistory.adapter = adapter
        b.rvHistory.itemAnimator = null
        b.btnManage.setOnClickListener { transfers.showMenu() }
        b.chipGroupHistoryFilter.setOnCheckedStateChangeListener { _, _ -> filter() }
        b.etFilterHistory.doAfterTextChanged { filter(debounce = true) }
        b.etFilterHistory.setOnFocusChangeListener { _, _ -> fitList() }
        b.etFilterHistory.setOnEditorActionListener { _, action, _ ->
            if (action != EditorInfo.IME_ACTION_DONE) return@setOnEditorActionListener false
            finishSearch()
            true
        }
        b.btnFinishSearch.setOnClickListener { finishSearch() }
        b.root.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> fitList() }
        b.btnStartFlashcards.isEnabled = false
        b.btnStartFlashcards.setOnClickListener { setReview(!reviewing) }
        b.btnRevealCard.setOnClickListener {
            revealedId = queue.firstOrNull()?.id
            renderCard()
        }
        b.btnGradeForgot.setOnClickListener { grade(ReviewQuality.FORGOT) }
        b.btnGradeHard.setOnClickListener { grade(ReviewQuality.HARD) }
        b.btnGradeEasy.setOnClickListener { grade(ReviewQuality.EASY) }
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                // While reviewing, advance the current queue in memory. Reconcile external
                // edits on resume, tab return, or when leaving the review screen.
                var resumed = true
                repo.history.changes.collectLatest {
                    if (!isHidden && (resumed || !reviewing)) reload()
                    resumed = false
                }
            }
        }
    }

    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        exitReview.isEnabled = !hidden && reviewing
        if (!hidden && views != null) reload()
    }

    private fun reload() {
        val b = views ?: return
        if (!reviewing) b.btnStartFlashcards.isEnabled = false
        val days = repo.loadConfig().historyRetentionDays
        b.tvRetentionNotice.text = if (days > 0) {
            getString(R.string.vocab_retention, HistoryPolicy.MAX_RECENT, days)
        } else getString(R.string.vocab_retention_no_expiry, HistoryPolicy.MAX_RECENT)
        filterJob?.cancel()
        loadJob?.cancel()
        loadJob = viewLifecycleOwner.lifecycleScope.launch {
            loaded = repo.history.list()
            filter()
        }
    }

    // One filtered snapshot drives the list, due count and queue. Typing never reads SQLite.
    private fun filter(debounce: Boolean = false) {
        val b = views ?: return
        val stars = b.chipGroupHistoryFilter.checkedChipId == R.id.chipFilterStarred
        val query = b.etFilterHistory.text.toString().trim()
        val snapshot = loaded
        filterJob?.cancel()
        if (!reviewing) b.btnStartFlashcards.isEnabled = false
        filterJob = viewLifecycleOwner.lifecycleScope.launch {
            if (debounce) delay(90)
            val (results, due, mastered) = withContext(Dispatchers.Default) {
                val results = HistoryPolicy.filter(snapshot, stars, query)
                Triple(results, ArrayDeque(SrsEngine.getDueItems(results)), SrsEngine.countMastered(results))
            }
            val previous = queue.firstOrNull()?.id
            queue = due
            masteredCount = mastered
            if (previous != due.firstOrNull()?.id) revealedId = null
            b.tvReviewScope.setText(when {
                query.isNotEmpty() -> R.string.vocab_review_filter
                stars -> R.string.vocab_review_stars
                else -> R.string.vocab_review_all
            })
            b.tvSrsStats.text = getString(R.string.vocab_stats, due.size, mastered)
            b.btnStartFlashcards.isEnabled = true
            b.tvHistoryEmpty.isVisible = results.isEmpty()
            b.tvHistoryEmpty.setText(when {
                query.isNotEmpty() -> R.string.vocab_empty_filter
                stars -> R.string.vocab_empty_stars
                else -> R.string.vocab_empty
            })
            adapter.submitList(results)
            renderCard()
        }
    }

    // The activity applies IME insets. Leaves room for results on short screens
    // without losing the search or the current favourite filter.
    private fun fitList() {
        val b = views ?: return
        if (b.root.height == 0) return
        val compact = b.root.height < 420 * resources.displayMetrics.density
        val typing = compact && !reviewing && b.etFilterHistory.hasFocus()
        b.historyHeading.isVisible = !typing && !(compact && reviewing)
        b.reviewSummary.isVisible = !typing
        b.tvRetentionNotice.isVisible = !compact
        b.btnFinishSearch.isVisible = typing
    }

    private fun finishSearch() {
        val b = views ?: return
        b.etFilterHistory.clearFocus()
        WindowCompat.getInsetsController(requireActivity().window, b.root).hide(WindowInsetsCompat.Type.ime())
    }

    private fun setReview(open: Boolean) {
        val b = views ?: return
        finishSearch()
        reviewing = open
        fitList()
        exitReview.isEnabled = open && !isHidden
        revealedId = null
        b.listPanel.isVisible = !open
        b.flashcardPanel.isVisible = open
        b.btnManage.isVisible = !open
        b.btnStartFlashcards.setText(if (open) R.string.vocab_stop else R.string.vocab_begin)
        renderCard()
        if (open) {
            // A waiting card may have become due while the list was open.
            filter()
        } else {
            reload()
        }
    }

    private fun renderCard() {
        if (!reviewing) return
        val b = views ?: return
        val card = queue.firstOrNull()
        val revealed = card != null && revealedId == card.id
        b.tvSrsStats.text = getString(R.string.vocab_stats, queue.size, masteredCount)
        b.tvFlashcardMastery.text = card?.let(SrsEngine::masteryLabel) ?: getString(R.string.vocab_done)
        b.tvFlashcardRemain.text = getString(R.string.vocab_remaining, queue.size)
        b.tvFlashcardWord.text = card?.query ?: getString(R.string.vocab_empty_due)
        b.tvFlashcardBack.gravity = if (revealed) Gravity.START else Gravity.CENTER
        b.tvFlashcardBack.isVisible = card != null
        b.tvFlashcardBack.text = if (revealed) card?.answer else getString(R.string.vocab_remember)
        b.btnRevealCard.isVisible = card != null && !revealed && !grading
        b.flashcardGradeRow.isVisible = revealed && !grading
        b.flashcardScroll.scrollTo(0, 0)
    }

    private fun grade(quality: ReviewQuality) {
        val current = queue.firstOrNull() ?: return
        if (!reviewing || grading || revealedId != current.id) return
        // Finish grading against the visible snapshot, even if a refresh is in flight.
        filterJob?.cancel()
        loadJob?.cancel()
        grading = true
        views?.flashcardGradeRow?.isVisible = false
        viewLifecycleOwner.lifecycleScope.launch {
            val updated = repo.history.review(current.id, quality)
            grading = false
            revealedId = null
            if (!reviewing || updated == null) {
                reload()
                return@launch
            }
            if (queue.firstOrNull()?.id == current.id) {
                val message = if (quality == ReviewQuality.FORGOT) getString(R.string.vocab_next_minutes)
                    else getString(R.string.vocab_next_days, updated.intervalDays)
                Toast.makeText(requireContext(), message, Toast.LENGTH_SHORT).show()
                queue.removeFirst()
                if (SrsEngine.isMastered(current)) masteredCount--
                if (SrsEngine.isMastered(updated)) masteredCount++
            }
            renderCard()
        }
    }

    private fun openCard(item: WordHistoryItem) {
        val ctx = requireContext()
        val info = getString(R.string.vocab_reviews, item.reviewCount, SrsEngine.masteryLabel(item))
        MaterialAlertDialogBuilder(ctx)
            .setTitle(item.query.take(90))
            .setMessage("$info\n\n${item.answer}")
            .setPositiveButton(android.R.string.ok, null)
            .setNeutralButton(R.string.vocab_copy) { _, _ ->
                val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("WhatOrb", item.answer))
                Toast.makeText(ctx, R.string.vocab_copied, Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton(R.string.vocab_remove) { _, _ ->
                MaterialAlertDialogBuilder(ctx)
                    .setTitle(R.string.vocab_remove_title)
                    .setMessage(getString(R.string.vocab_remove_body, item.query.take(60)))
                    .setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton(R.string.vocab_remove) { _, _ ->
                        viewLifecycleOwner.lifecycleScope.launch { repo.history.remove(item.id) }
                    }.show()
            }.show()
    }

    override fun onDestroyView() {
        views?.rvHistory?.adapter = null
        views = null
        loaded = emptyList()
        queue = ArrayDeque()
        masteredCount = 0
        reviewing = false
        revealedId = null
        grading = false
        exitReview.isEnabled = false
        super.onDestroyView()
    }
}

private class HistoryAdapter(
    private val open: (WordHistoryItem) -> Unit,
    private val star: (WordHistoryItem) -> Unit
) : ListAdapter<WordHistoryItem, HistoryAdapter.Holder>(DIFF) {
    private val clock = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())
    class Holder(val row: ItemHistoryBinding) : RecyclerView.ViewHolder(row.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        Holder(ItemHistoryBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    override fun onBindViewHolder(holder: Holder, position: Int) = with(holder.row) {
        val item = getItem(position)
        tvHistoryQuery.text = item.query
        val first = item.answer.substringBefore('\n')
        val answer = if (first == item.query || first.startsWith("${item.query}  /")) {
            item.answer.substringAfter('\n', item.answer)
        } else item.answer
        tvHistoryAnswer.text = answer.take(350)
        tvHistoryTime.text = listOf(SrsEngine.masteryLabel(item), clock.format(Date(item.timestamp))).joinToString(" · ")
        btnStar.setImageResource(if (item.starred) R.drawable.ic_star_filled else R.drawable.ic_star_outline)
        btnStar.contentDescription = root.context.getString(if (item.starred) R.string.vocab_unstar else R.string.vocab_star)
        root.setOnClickListener { open(item) }
        btnStar.setOnClickListener { star(item) }
    }

    companion object {
        private val DIFF = object : DiffUtil.ItemCallback<WordHistoryItem>() {
            override fun areItemsTheSame(a: WordHistoryItem, b: WordHistoryItem) = a.id == b.id
            override fun areContentsTheSame(a: WordHistoryItem, b: WordHistoryItem) = a == b
        }
    }
}
