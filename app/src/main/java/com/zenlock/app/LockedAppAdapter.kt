package com.zenlock.app

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.zenlock.app.databinding.ItemLockedAppBinding

/**
 * 已锁定应用列表适配器。
 */
class LockedAppAdapter(
    private val items: List<String>,
    private val onRemove: (String) -> Unit
) : RecyclerView.Adapter<LockedAppAdapter.ViewHolder>() {

    class ViewHolder(val binding: ItemLockedAppBinding) :
        RecyclerView.ViewHolder(binding.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemLockedAppBinding.inflate(
            LayoutInflater.from(parent.context), parent, false
        )
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val pkg = items[position]
        val context = holder.binding.root.context

        holder.binding.tvLabel.text = AppRepository.getAppLabel(context, pkg)
        val icon = AppRepository.getAppIcon(context, pkg)
        if (icon != null) {
            holder.binding.ivIcon.setImageDrawable(icon)
        } else {
            holder.binding.ivIcon.setImageResource(R.drawable.bg_app_icon_placeholder)
        }

        val seconds = Store.getTodayUsageSeconds(context, pkg)
        holder.binding.tvUsage.text = context.getString(
            R.string.main_today_usage, formatDuration(seconds)
        )

        holder.binding.btnRemove.setOnClickListener { onRemove(pkg) }
    }

    override fun getItemCount(): Int = items.size

    private fun formatDuration(seconds: Long): String {
        val m = seconds / 60
        return if (m < 60) "${m} 分钟" else "${m / 60} 小时 ${m % 60} 分"
    }
}
