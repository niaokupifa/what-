package com.whatorb.app.ui

import android.view.View
import android.widget.TextView
import com.whatorb.app.R
import com.whatorb.app.data.HistoryStore
import com.whatorb.app.data.WordHistoryItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** Bind only the active result. Ignore a late write if this view already shows another word. */
internal fun TextView.bindFavorite(history: HistoryStore, scope: CoroutineScope, item: WordHistoryItem?) {
    tag = item?.id
    visibility = if (item == null) View.GONE else View.VISIBLE
    isEnabled = true
    if (item == null) {
        setOnClickListener(null)
        return
    }
    setText(if (item.starred) R.string.star_saved else R.string.star_add)
    setOnClickListener {
        isEnabled = false
        scope.launch {
            history.setStar(item.id, !item.starred)
            val latest = history.find(item.query)
            if (tag == item.id) bindFavorite(history, scope, latest)
        }
    }
}
