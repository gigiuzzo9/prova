package com.simplylauncher

import android.graphics.Color
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView

class AppAdapter(
    private val onClick: (AppInfo) -> Unit,
    private val onLongPress: (AppInfo, View) -> Unit
) : ListAdapter<AppInfo, AppAdapter.AppViewHolder>(DiffCallback()) {

    private var draggingPackage: String? = null
    private var drawerTextColor: Int = Color.WHITE

    init {
        setHasStableIds(true)
    }

    override fun getItemId(position: Int): Long =
        getItem(position).packageName.hashCode().toLong()

    fun setDraggingPackage(pkg: String?) {
        if (draggingPackage == pkg) return
        val old = draggingPackage
        draggingPackage = pkg

        if (old != null) {
            val i = currentList.indexOfFirst { it.packageName == old }
            if (i >= 0) notifyItemChanged(i)
        }
        if (pkg != null) {
            val i = currentList.indexOfFirst { it.packageName == pkg }
            if (i >= 0) notifyItemChanged(i)
        }
    }

    fun setDrawerTextColor(color: Int) {
        if (drawerTextColor == color) return
        drawerTextColor = color
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): AppViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_app, parent, false)
        return AppViewHolder(view)
    }

    override fun onBindViewHolder(holder: AppViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class AppViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val icon: ImageView = itemView.findViewById(R.id.appIcon)
        private val label: TextView = itemView.findViewById(R.id.appLabel)
        private val density = itemView.context.resources.displayMetrics.density
        private val iconSizePx = (57 * density).toInt()
        private val iconPaddingCustom = (iconSizePx * 0.05f).toInt()

        fun bind(app: AppInfo) {
            val bmp = AppCache.getIconBitmap(app.packageName, iconSizePx)
            if (bmp != null) {
                icon.setImageBitmap(bmp)
            } else {
                icon.setImageDrawable(null)
            }

            val isCustom = PrefsSync.customIcons(itemView.context).containsKey(app.packageName)
            if (isCustom) {
                icon.setPadding(iconPaddingCustom, iconPaddingCustom, iconPaddingCustom, iconPaddingCustom)
            } else {
                icon.setPadding(0, 0, 0, 0)
            }

            label.text = app.label
            label.setTextColor(drawerTextColor)

            itemView.alpha = if (app.packageName == draggingPackage) 0f else 1f

            itemView.setOnClickListener { onClick(app) }
            itemView.setOnLongClickListener { view ->
                onLongPress(app, view)
                true
            }
        }
    }

    class DiffCallback : DiffUtil.ItemCallback<AppInfo>() {
        override fun areItemsTheSame(oldItem: AppInfo, newItem: AppInfo): Boolean {
            return oldItem.packageName == newItem.packageName
        }

        override fun areContentsTheSame(oldItem: AppInfo, newItem: AppInfo): Boolean {
            return oldItem.label == newItem.label &&
                   oldItem.packageName == newItem.packageName &&
                   oldItem.icon === newItem.icon
        }
    }
}
