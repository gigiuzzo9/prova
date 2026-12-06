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
import com.bumptech.glide.Glide
import com.bumptech.glide.load.engine.DiskCacheStrategy
import com.bumptech.glide.request.target.DrawableImageViewTarget
import com.bumptech.glide.request.transition.Transition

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
        draggingPackage = pkg
        notifyDataSetChanged()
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
        private val iconSizePx = (57 * itemView.context.resources.displayMetrics.density).toInt()

        fun bind(app: AppInfo) {
            // Esattamente come Fossify: passa il Drawable a Glide, non una Bitmap
            val placeholderDrawable = itemView.context.resources
                .getDrawable(android.R.drawable.sym_def_app_icon)

            Glide.with(itemView.context)
                .load(app.icon)
                .placeholder(placeholderDrawable)
                .diskCacheStrategy(DiskCacheStrategy.RESOURCE)
                .into(object : DrawableImageViewTarget(icon) {
                    override fun onResourceReady(
                        resource: android.graphics.drawable.Drawable,
                        transition: Transition<in android.graphics.drawable.Drawable>?
                    ) {
                        super.onResourceReady(resource, transition)
                        itemView.tag = true
                    }
                })

            val isCustom = PrefsSync.customIcons(itemView.context).containsKey(app.packageName)
            if (isCustom) {
                val pad = (iconSizePx * 0.05f).toInt()
                icon.setPadding(pad, pad, pad, pad)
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
