package com.whatorb.app.ui

import android.content.ActivityNotFoundException
import android.net.Uri
import android.widget.EditText
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.whatorb.app.R
import com.whatorb.app.data.HistoryArchive
import com.whatorb.app.data.HistoryPolicy
import com.whatorb.app.data.HistoryStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

/** No storage permission, broad directory scan, or automatic clipboard access. */
internal class VocabularyFiles(
    private val fragment: Fragment,
    private val busy: (Boolean) -> Unit
) {
    private val context get() = fragment.requireContext()
    private val store get() = HistoryStore.get(context)
    private val scope get() = fragment.viewLifecycleOwner.lifecycleScope
    private val backup = fragment.registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri -> if (uri != null) save(uri, anki = false) }
    private val anki = fragment.registerForActivityResult(
        ActivityResultContracts.CreateDocument("text/tab-separated-values")
    ) { uri -> if (uri != null) save(uri, anki = true) }
    private val open = fragment.registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val resolver = context.contentResolver
            preview { HistoryArchive.read(requireNotNull(resolver.openInputStream(uri))) }
        }
    }

    fun showMenu() {
        val options = listOf(R.string.vocab_backup, R.string.vocab_open, R.string.vocab_paste,
            R.string.vocab_export, R.string.vocab_clear)
        MaterialAlertDialogBuilder(context)
            .setTitle(R.string.vocab_manage)
            .setItems(options.map { context.getString(it) }.toTypedArray()) { _, index ->
                when (options[index]) {
                    R.string.vocab_backup -> offerSave(false)
                    R.string.vocab_export -> offerSave(true)
                    R.string.vocab_open -> choose { open.launch(arrayOf("*/*")) }
                    R.string.vocab_paste -> paste()
                    R.string.vocab_clear -> clearRecent()
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun choose(action: () -> Unit) {
        try {
            action()
        } catch (_: ActivityNotFoundException) {
            message(R.string.vocab_no_files)
        }
    }

    private fun offerSave(asAnki: Boolean) {
        scope.launch {
            if (store.counts().total == 0) {
                message(R.string.vocab_nothing)
                return@launch
            }
            MaterialAlertDialogBuilder(context)
                .setTitle(if (asAnki) R.string.vocab_export else R.string.vocab_backup)
                .setMessage(R.string.vocab_before_save)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.vocab_save) { _, _ ->
                    choose {
                        val name = "WhatOrb-${LocalDate.now()}"
                        if (asAnki) anki.launch("$name.tsv") else backup.launch("$name.jsonl")
                    }
                }.show()
        }
    }

    private fun save(uri: Uri, anki: Boolean) {
        val resolver = context.contentResolver
        transfer(R.string.vocab_export_failed) {
            val cards = store.list()
            require(cards.isNotEmpty())
            withContext(Dispatchers.IO) {
                val out = requireNotNull(resolver.openOutputStream(uri, "wt"))
                HistoryArchive.write(cards, out, anki)
            }
            message(R.string.vocab_export_done, cards.size)
        }
    }

    private fun paste() {
        val field = EditText(context).apply {
            hint = context.getString(R.string.vocab_paste_hint)
            minLines = 3
            maxLines = 6
            importantForAutofill = android.view.View.IMPORTANT_FOR_AUTOFILL_NO
        }
        MaterialAlertDialogBuilder(context)
            .setTitle(R.string.vocab_paste)
            .setView(field)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.vocab_preview) { _, _ ->
                val data = field.text.toString()
                preview { HistoryArchive.readText(data) }
            }.show()
    }

    private fun preview(read: () -> HistoryArchive.Snapshot) {
        transfer(R.string.vocab_bad_file) {
            val archive = withContext(Dispatchers.IO) { read() }
            val cards = archive.cards
            val progress = if (archive.hasProgress) R.string.vocab_progress_included else R.string.vocab_progress_missing
            MaterialAlertDialogBuilder(context)
                .setTitle(context.getString(R.string.vocab_preview_title, cards.size, cards.count { it.starred }))
                .setMessage(context.getString(R.string.vocab_merge_note, context.getString(progress), HistoryPolicy.MAX_RECENT))
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.vocab_merge) { _, _ ->
                    transfer(R.string.vocab_bad_file) {
                        val result = store.restore(cards)
                        if (result != null) message(R.string.vocab_merged, result.added, result.duplicates, result.full)
                    }
                }.show()
        }
    }

    private fun clearRecent() {
        MaterialAlertDialogBuilder(context)
            .setTitle(R.string.vocab_clear)
            .setIcon(R.drawable.ic_delete)
            .setMessage(R.string.vocab_clear_note)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.vocab_remove) { _, _ ->
                scope.launch {
                    val count = store.clearRecent()
                    if (count >= 0) message(R.string.vocab_cleared, count)
                }
            }.show()
    }

    private fun transfer(error: Int, action: suspend () -> Unit) {
        scope.launch {
            busy(true)
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                message(error)
            } finally {
                busy(false)
            }
        }
    }

    private fun message(id: Int, vararg args: Any) {
        Toast.makeText(context, context.getString(id, *args), Toast.LENGTH_LONG).show()
    }
}
