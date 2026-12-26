package com.whatorb.app.ui

import android.view.View
import android.widget.TextView
import com.whatorb.app.data.SettingsRepository

/** Rebind after each successful lookup, including jumps within the same popup. */
internal fun TextView.bindFavorite(
    repo: SettingsRepository,
    query: String,
    onChange: () -> Unit = {}
) {
    val item = repo.loadHistory().firstOrNull { it.query.equals(query.trim(), ignoreCase = true) }
    visibility = if (item == null) View.GONE else View.VISIBLE
    if (item == null) return
    text = if (item.starred) "★ 已收藏" else "☆ 收藏"
    setOnClickListener {
        repo.toggleStar(item.id)
        bindFavorite(repo, query, onChange)
        onChange()
    }
}
