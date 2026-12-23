package com.maxplay.videoplayer.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.maxplay.videoplayer.data.FormatUtils
import com.maxplay.videoplayer.data.VideoFolder
import com.maxplay.videoplayer.databinding.ItemFolderBinding

class FolderAdapter(
    private val onFolderClick: (VideoFolder) -> Unit
) : ListAdapter<VideoFolder, FolderAdapter.FolderViewHolder>(DIFF) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): FolderViewHolder {
        val binding = ItemFolderBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return FolderViewHolder(binding)
    }

    override fun onBindViewHolder(holder: FolderViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class FolderViewHolder(
        private val binding: ItemFolderBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(folder: VideoFolder) {
            binding.tvFolderName.text = folder.folderName
            binding.tvFolderCount.text = folder.videoCount.toString()

            val countText = if (folder.videoCount == 1) "1 video" else "${folder.videoCount} videos"
            val sizeText = FormatUtils.formatSize(folder.totalSizeBytes)
            val dateText = FormatUtils.formatDate(folder.latestModifiedSec)
            binding.tvFolderMeta.text = listOf(countText, sizeText, dateText)
                .filter { it.isNotBlank() }
                .joinToString(" • ")

            val newCount = folder.newCount
            if (newCount > 0) {
                binding.tvFolderNewBadge.visibility = View.VISIBLE
                binding.tvFolderNewBadge.text = if (newCount > 9) "9+" else "$newCount"
            } else {
                binding.tvFolderNewBadge.visibility = View.GONE
            }

            binding.root.setOnClickListener { onFolderClick(folder) }
        }
    }

    companion object {
        private val DIFF = object : DiffUtil.ItemCallback<VideoFolder>() {
            override fun areItemsTheSame(oldItem: VideoFolder, newItem: VideoFolder): Boolean =
                oldItem.folderPath == newItem.folderPath && oldItem.folderName == newItem.folderName

            override fun areContentsTheSame(oldItem: VideoFolder, newItem: VideoFolder): Boolean =
                oldItem == newItem
        }
    }
}
