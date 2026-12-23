package com.maxplay.videoplayer.ui

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.maxplay.videoplayer.R
import com.maxplay.videoplayer.data.FormatUtils
import com.maxplay.videoplayer.data.VideoItem
import com.maxplay.videoplayer.databinding.ItemQueueVideoBinding
import java.util.Locale

class QueueAdapter(
    private val items: List<VideoItem>,
    private val activeIndex: Int,
    private val onClick: (Int) -> Unit
) : RecyclerView.Adapter<QueueAdapter.QueueViewHolder>() {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): QueueViewHolder {
        val binding = ItemQueueVideoBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return QueueViewHolder(binding)
    }

    override fun onBindViewHolder(holder: QueueViewHolder, position: Int) {
        holder.bind(items[position], position == activeIndex, position)
    }

    override fun getItemCount(): Int = items.size

    inner class QueueViewHolder(
        private val binding: ItemQueueVideoBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(item: VideoItem, isCurrent: Boolean, position: Int) {
            val ctx = binding.root.context
            binding.tvQueueTitle.text = item.title
            binding.tvQueueTitle.setTextColor(
                ContextCompat.getColor(ctx, if (isCurrent) R.color.mx_blue else R.color.text_primary)
            )
            binding.imgQueueStatus.setImageResource(
                if (isCurrent) R.drawable.ic_play else R.drawable.ic_video_file
            )
            binding.imgQueueStatus.setColorFilter(
                ContextCompat.getColor(ctx, if (isCurrent) R.color.mx_blue else R.color.text_secondary)
            )

            val parts = mutableListOf<String>()
            if (item.durationMs > 0L) parts.add(FormatUtils.formatDuration(item.durationMs))
            parts.add(FormatUtils.formatSize(item.sizeBytes))
            if (item.extension.isNotBlank()) parts.add(item.extension.uppercase(Locale.US))
            binding.tvQueueMeta.text = parts.joinToString(" • ")

            binding.root.setOnClickListener { onClick(position) }
        }
    }
}
