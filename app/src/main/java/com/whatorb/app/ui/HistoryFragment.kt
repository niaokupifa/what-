package com.whatorb.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.whatorb.app.MainActivity
import com.whatorb.app.R
import com.whatorb.app.data.WordHistoryItem
import com.whatorb.app.databinding.FragmentHistoryBinding
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class HistoryFragment : Fragment() {

    private var _binding: FragmentHistoryBinding? = null
    private val binding get() = _binding!!

    private var starredOnly = false
    private var filterText = ""
    private lateinit var adapter: HistoryAdapter

    private val host: MainActivity
        get() = requireActivity() as MainActivity

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentHistoryBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        adapter = HistoryAdapter(
            onCopy = { item ->
                val cm = requireContext().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText(item.query, item.answer))
                Toast.makeText(requireContext(), "已复制「${item.query}」释义", Toast.LENGTH_SHORT).show()
            },
            onToggleStar = { item ->
                val nowStarred = host.settingsRepo.toggleStar(item.id)
                Toast.makeText(
                    requireContext(),
                    if (nowStarred) "已收藏（永久保留，不会自动过期）" else "已取消收藏",
                    Toast.LENGTH_SHORT
                ).show()
                refreshList()
            },
            onDelete = { item ->
                host.settingsRepo.deleteHistoryItem(item.id)
                refreshList()
            }
        )

        binding.rvHistory.layoutManager = LinearLayoutManager(requireContext())
        binding.rvHistory.adapter = adapter
        binding.rvHistory.itemAnimator = null

        binding.chipGroupHistoryFilter.setOnCheckedStateChangeListener { _, checkedIds ->
            starredOnly = checkedIds.firstOrNull() == R.id.chipFilterStarred
            refreshList()
        }

        binding.etFilterHistory.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                filterText = s?.toString()?.trim().orEmpty()
                refreshList()
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        binding.btnClearUnstarred.setOnClickListener {
            val removed = host.settingsRepo.clearUnstarredHistory()
            refreshList()
            Toast.makeText(
                requireContext(),
                if (removed > 0) "已清空 $removed 条未收藏记录" else "没有可清理的未收藏记录",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    override fun onResume() {
        super.onResume()
        refreshList()
    }

    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        if (!hidden && _binding != null) {
            refreshList()
        }
    }

    fun refreshList() {
        val b = _binding ?: return
        val cfg = host.settingsRepo.loadConfig()
        b.tvRetentionNotice.text = if (cfg.historyRetentionDays > 0) {
            "未收藏记录将在 ${cfg.historyRetentionDays} 天后自动清理 · 点 ⭐ 收藏可永久保留"
        } else {
            "已关闭自动过期清理（可在「设置」页随时修改清理周期）"
        }

        val all = host.settingsRepo.loadHistory()
        val filtered = all.filter { item ->
            val matchStar = !starredOnly || item.starred
            val matchQuery = filterText.isEmpty() ||
                item.query.contains(filterText, ignoreCase = true) ||
                item.answer.contains(filterText, ignoreCase = true)
            matchStar && matchQuery
        }

        adapter.submitList(filtered)
        b.tvHistoryEmpty.visibility = if (filtered.isEmpty()) View.VISIBLE else View.GONE
        if (filtered.isEmpty()) {
            b.tvHistoryEmpty.text = when {
                starredOnly -> "还没有收藏的生词\n点击任意查词卡片右上角的 ☆ 即可永久收藏"
                filterText.isNotEmpty() -> "没有匹配「$filterText」的记录"
                else -> "还没有查词记录\n开启悬浮球或在首页快捷查词试试吧！"
            }
        }
    }

    override fun onDestroyView() {
        _binding = null
        super.onDestroyView()
    }
}

private class HistoryAdapter(
    private val onCopy: (WordHistoryItem) -> Unit,
    private val onToggleStar: (WordHistoryItem) -> Unit,
    private val onDelete: (WordHistoryItem) -> Unit
) : ListAdapter<WordHistoryItem, HistoryAdapter.VH>(DIFF) {

    private val timeFmt = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())

    class VH(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val tvQuery: TextView = itemView.findViewById(R.id.tvHistoryQuery)
        val tvTime: TextView = itemView.findViewById(R.id.tvHistoryTime)
        val tvAnswer: TextView = itemView.findViewById(R.id.tvHistoryAnswer)
        val btnStar: ImageButton = itemView.findViewById(R.id.btnStar)
        val btnDelete: ImageButton = itemView.findViewById(R.id.btnDelete)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_history, parent, false)
        return VH(view)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = getItem(position)
        holder.tvQuery.text = item.query
        holder.tvAnswer.text = item.answer
        holder.tvTime.text = if (item.timestamp > 0) timeFmt.format(Date(item.timestamp)) else ""
        holder.btnStar.setImageResource(
            if (item.starred) R.drawable.ic_star_filled else R.drawable.ic_star_outline
        )

        holder.itemView.setOnClickListener { onCopy(item) }
        holder.btnStar.setOnClickListener { onToggleStar(item) }
        holder.btnDelete.setOnClickListener { onDelete(item) }
    }

    companion object {
        private val DIFF = object : DiffUtil.ItemCallback<WordHistoryItem>() {
            override fun areItemsTheSame(a: WordHistoryItem, b: WordHistoryItem): Boolean = a.id == b.id
            override fun areContentsTheSame(a: WordHistoryItem, b: WordHistoryItem): Boolean = a == b
        }
    }
}
