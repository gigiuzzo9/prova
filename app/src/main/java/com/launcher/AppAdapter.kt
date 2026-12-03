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

    init {
        setHasStableIds(true)
    }

    override fun getItemId(position: Int): Long =
        getItem(position).packageName.hashCode().toLong()

    fun setDraggingPackage(pkg: String?) {
        if (draggingPackage == pkg) return
        draggingPackage = pkg
        // notifyDataSetChanged è pesante, ma necessario per l'alpha del drag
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
        
        // Calcoliamo la dimensione una volta sola per performance
        private val iconSizePx = (57 * itemView.context.resources.displayMetrics.density).toInt()

        fun bind(app: AppInfo) {
            // 1. Testo e Colore
            label.text = app.label
            label.setTextColor(drawerTextColor)

            // 2. Gestione Dragging (Alpha)
            itemView.alpha = if (app.packageName == draggingPackage) 0f else 1f

            // 3. Click Listeners
            itemView.setOnClickListener { onClick(app) }
            itemView.setOnLongClickListener { view ->
                onLongPress(app, view)
                true
            }

            // 4. CARICAMENTO IMMAGINE OTTIMIZZATO
            // Pulisci SEMPRE prima di caricare per evitare icone fantasma durante lo scroll veloce
            Glide.with(itemView.context).clear(icon)

            val highResBitmap = AppCache.getIconBitmap(app.packageName, iconSizePx * 3)
            
            if (highResBitmap != null) {
                // Se la bitmap è in cache RAM, caricala immediatamente con Glide
                Glide.with(itemView.context)
                    .load(highResBitmap)
                    .override(iconSizePx, iconSizePx)
                    .diskCacheStrategy(DiskCacheStrategy.NONE) // Non serve cachare su disco se è già in RAM
                    .placeholder(android.R.drawable.sym_def_app_icon) // Fallback visivo immediato
                    .error(android.R.drawable.sym_def_app_icon)
                    .into(icon)
            } else {
                // Se la cache è vuota (es. primo avvio o dopo invalidazione), 
                // carica l'icona di sistema direttamente per non lasciare buchi neri
                try {
                    val pm = itemView.context.packageManager
                    val ai = pm.getApplicationInfo(app.packageName, 0)
                    icon.setImageDrawable(pm.getApplicationIcon(ai))
                } catch (e: Exception) {
                    icon.setImageResource(android.R.drawable.sym_def_app_icon)
                }
                
                // Nota: Non usiamo Glide qui perché non abbiamo una bitmap pronta.
                // L'aggiornamento successivo della lista (quando la cache si riempie) 
                // triggererà un nuovo bind che userà il ramo 'if'.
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
            // Rimosso il controllo '===' sull'icona. 
            // Se il nome e il package sono uguali, consideriamo il contenuto uguale.
            // L'aggiornamento visivo dell'icona sarà gestito dal ricaricamento della lista 
            // o dall'invalidazione della cache che forza un nuovo bind.
            return oldItem.label == newItem.label &&
                   oldItem.packageName == newItem.packageName
        }
    }
}
