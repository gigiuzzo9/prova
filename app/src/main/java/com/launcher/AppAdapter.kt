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
import com.bumptech.glide.request.RequestOptions

class AppAdapter(
    private val onClick: (AppInfo) -> Unit,
    private val onLongPress: (AppInfo, View) -> Unit
) : ListAdapter<AppInfo, AppAdapter.AppViewHolder>(DiffCallback()) {

    private var draggingPackage: String? = null
    private var drawerTextColor: Int = Color.WHITE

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
            // 1. Imposta sempre il testo prima di tutto
            label.text = app.label
            label.setTextColor(drawerTextColor)

            // 2. Gestione Dragging
            itemView.alpha = if (app.packageName == draggingPackage) 0f else 1f

            // 3. Gestione Click
            itemView.setOnClickListener { onClick(app) }
            itemView.setOnLongClickListener { view ->
                onLongPress(app, view)
                true
            }

            // 4. CARICAMENTO IMMAGINE ROBUSTO
            val highResBitmap = AppCache.getIconBitmap(app.packageName, iconSizePx * 3)
            
            if (highResBitmap != null) {
                // Se abbiamo la bitmap in cache, usiamo Glide per caricarla in modo efficiente
                Glide.with(itemView.context)
                    .asBitmap()
                    .load(highResBitmap)
                    .override(iconSizePx, iconSizePx)
                    .diskCacheStrategy(DiskCacheStrategy.NONE) // Non serve cachare bitmap già in memoria
                    .placeholder(android.R.drawable.sym_def_app_icon) // Fallback visivo immediato
                    .error(android.R.drawable.sym_def_app_icon)
                    .into(icon)
            } else {
                // SE LA CACHE È VUOTA (es. dopo crash):
                // A. Pulisci eventuali immagini precedenti da Glide
                Glide.with(itemView.context).clear(icon)
                
                // B. Imposta un'icona di default immediata (non lasciare null!)
                // Usa l'icona di sistema se possibile, altrimenti un placeholder generico
                try {
                    val pm = itemView.context.packageManager
                    val ai = pm.getApplicationInfo(app.packageName, 0)
                    icon.setImageDrawable(pm.getApplicationIcon(ai))
                } catch (e: Exception) {
                    icon.setImageResource(android.R.drawable.sym_def_app_icon)
                }
                
                // C. Opzionale: Ricarica asincrono se vuoi essere sicuro al 100%
                // Ma dato che AppRepository aggiorna la lista, questo bind verrà richiamato
                // quando la cache sarà pronta.
            }

            // 5. Padding per icone personalizzate
            val isCustom = PrefsSync.customIcons(itemView.context).containsKey(app.packageName)
            if (isCustom) {
                val pad = (iconSizePx * 0.05f).toInt()
                icon.setPadding(pad, pad, pad, pad)
            } else {
                icon.setPadding(0, 0, 0, 0)
            }
        }
    }

    class DiffCallback : DiffUtil.ItemCallback<AppInfo>() {
        override fun areItemsTheSame(oldItem: AppInfo, newItem: AppInfo): Boolean {
            return oldItem.packageName == newItem.packageName
        }

        override fun areContentsTheSame(oldItem: AppInfo, newItem: AppInfo): Boolean {
            // Importante: controlla anche l'icona se cambia dinamicamente
            return oldItem.label == newItem.label &&
                   oldItem.packageName == newItem.packageName
                   // Rimuovo il controllo === sull'icona perché potrebbe essere ricreata
                   // e causare refresh inutili o mancati aggiornamenti visivi
        }
    }
}
