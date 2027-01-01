package com.maxplay.videoplayer.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.bumptech.glide.load.engine.DiskCacheStrategy
import com.bumptech.glide.load.resource.drawable.DrawableTransitionOptions
import com.maxplay.videoplayer.R
import com.maxplay.videoplayer.data.FormatUtils
import com.maxplay.videoplayer.data.VideoItem
import com.maxplay.videoplayer.databinding.ItemVideoGridBinding
import com.maxplay.videoplayer.databinding.ItemVideoListBinding
import java.io.File

class VideoAdapter(
    private var isGrid: Boolean,
    private val showFolderName: Boolean,
    private val onVideoClick: (VideoItem, Int) -> Unit,
    private val onVideoMenuClick: (VideoItem, View) -> Unit
) : ListAdapter<VideoItem, RecyclerView.ViewHolder>(DIFF) {

    fun setGridMode(grid: Boolean) {
        if (isGrid != grid) {
            isGrid = grid
            notifyDataSetChanged()
        }
    }

    override fun getItemViewType(position: Int): Int = if (isGrid) VIEW_GRID else VIEW_LIST

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return if (viewType == VIEW_GRID) {
            GridViewHolder(ItemVideoGridBinding.inflate(inflater, parent, false))
        } else {
            ListViewHolder(ItemVideoListBinding.inflate(inflater, parent, false))
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        val item = getItem(position)
        when (holder) {
            is ListViewHolder -> holder.bind(item, position)
            is GridViewHolder -> holder.bind(item, position)
        }
    }

    private fun loadThumbnail(target: android.widget.ImageView, item: VideoItem) {
        val model: Any = if (item.path.isNotBlank() && File(item.path).exists()) {
            File(item.path)
        } else {
            item.contentUri
        }
        Glide.with(target)
            .load(model)
            .frame(1_500_000L)
            .override(384, 216)
            .timeout(4000)
            .diskCacheStrategy(DiskCacheStrategy.RESOURCE)
            .centerCrop()
            .placeholder(R.drawable.bg_thumbnail_placeholder)
            .error(R.drawable.ic_video_file)
            .transition(DrawableTransitionOptions.withCrossFade(120))
            .into(target)
    }

    inner class ListViewHolder(
        private val binding: ItemVideoListBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(item: VideoItem, position: Int) {
            binding.tvVideoTitle.text = item.title
            binding.tvFormatBadge.text = item.badgeLabel
            binding.tvDuration.text = if (item.durationMs > 0L) {
                FormatUtils.formatDuration(item.durationMs)
            } else {
                item.extension.uppercase()
            }

            val metaParts = mutableListOf<String>()
            metaParts.add(FormatUtils.formatSize(item.sizeBytes))
            if (item.resolutionLabel.isNotBlank()) metaParts.add(item.resolutionLabel)
            if (showFolderName && item.folderName.isNotBlank()) metaParts.add(item.folderName)
            binding.tvVideoMeta.text = metaParts.joinToString(" • ")

            val subParts = mutableListOf<String>()
            val date = FormatUtils.formatDate(item.dateModifiedSec)
            if (date.isNotBlank()) subParts.add(date)
            if (item.lastPositionMs > 5000L) {
                subParts.add("Left off ${FormatUtils.formatDuration(item.lastPositionMs)}")
            }
            binding.tvVideoSubMeta.text = subParts.joinToString(" • ")
            binding.tvVideoSubMeta.visibility = if (subParts.isEmpty()) View.GONE else View.VISIBLE

            binding.tvNewBadge.visibility = if (item.isNew) View.VISIBLE else View.GONE

            val progress = item.progressPercent
            if (progress in 1..98) {
                binding.progressWatched.visibility = View.VISIBLE
                binding.progressWatched.progress = progress
            } else {
                binding.progressWatched.visibility = View.GONE
            }

            loadThumbnail(binding.imgThumb, item)

            binding.root.setOnClickListener { onVideoClick(item, position) }
            binding.btnVideoMenu.setOnClickListener { onVideoMenuClick(item, it) }
        }
    }

    inner class GridViewHolder(
        private val binding: ItemVideoGridBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(item: VideoItem, position: Int) {
            binding.tvVideoTitle.text = item.title
            binding.tvFormatBadge.text = item.badgeLabel
            binding.tvDuration.text = if (item.durationMs > 0L) {
                FormatUtils.formatDuration(item.durationMs)
            } else {
                item.extension.uppercase()
            }

            val metaParts = mutableListOf<String>()
            metaParts.add(FormatUtils.formatSize(item.sizeBytes))
            if (item.resolutionLabel.isNotBlank()) metaParts.add(item.resolutionLabel)
            binding.tvVideoMeta.text = metaParts.joinToString(" • ")

            val progress = item.progressPercent
            if (progress in 1..98) {
                binding.progressWatched.visibility = View.VISIBLE
                binding.progressWatched.progress = progress
            } else {
                binding.progressWatched.visibility = View.GONE
            }

            loadThumbnail(binding.imgThumb, item)

            binding.root.setOnClickListener { onVideoClick(item, position) }
            binding.btnVideoMenu.setOnClickListener { onVideoMenuClick(item, it) }
        }
    }

    companion object {
        private const val VIEW_LIST = 0
        private const val VIEW_GRID = 1

        private val DIFF = object : DiffUtil.ItemCallback<VideoItem>() {
            override fun areItemsTheSame(oldItem: VideoItem, newItem: VideoItem): Boolean =
                oldItem.stableKey == newItem.stableKey

            override fun areContentsTheSame(oldItem: VideoItem, newItem: VideoItem): Boolean =
                oldItem == newItem
        }
    }
}
