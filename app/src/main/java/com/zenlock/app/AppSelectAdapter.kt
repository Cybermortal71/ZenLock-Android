package com.zenlock.app

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.zenlock.app.databinding.ItemAppSelectBinding

/**
 * 应用选择列表适配器（添加应用时弹出）。
 */
class AppSelectAdapter(
    private val items: List<AppInfo>,
    private val onClick: (AppInfo) -> Unit
) : RecyclerView.Adapter<AppSelectAdapter.ViewHolder>() {

    class ViewHolder(val binding: ItemAppSelectBinding) :
        RecyclerView.ViewHolder(binding.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemAppSelectBinding.inflate(
            LayoutInflater.from(parent.context), parent, false
        )
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val app = items[position]
        holder.binding.tvLabel.text = app.label
        if (app.icon != null) {
            holder.binding.ivIcon.setImageDrawable(app.icon)
        } else {
            holder.binding.ivIcon.setImageResource(R.drawable.bg_app_icon_placeholder)
        }
        holder.binding.root.setOnClickListener { onClick(app) }
    }

    override fun getItemCount(): Int = items.size
}
