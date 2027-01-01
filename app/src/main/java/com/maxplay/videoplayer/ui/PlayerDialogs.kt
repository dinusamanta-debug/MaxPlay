package com.maxplay.videoplayer.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.chip.Chip
import com.maxplay.videoplayer.R
import com.maxplay.videoplayer.data.EqualizerPresets
import com.maxplay.videoplayer.data.EqualizerSettings
import com.maxplay.videoplayer.data.SubtitleStyleSettings
import com.maxplay.videoplayer.databinding.DialogEqualizerBinding
import com.maxplay.videoplayer.databinding.DialogSubtitleStyleBinding
import java.util.Locale
import kotlin.math.roundToInt

object PlayerDialogs {

    fun showEqualizerSheet(
        context: Context,
        initial: EqualizerSettings,
        onChanged: (EqualizerSettings) -> Unit
    ) {
        val dialog = BottomSheetDialog(context)
        val binding = DialogEqualizerBinding.inflate(LayoutInflater.from(context))
        dialog.setContentView(binding.root)

        var state = initial.copy(bands = initial.bands.toMutableList())
        val bandSeekBars = mutableListOf<SeekBar>()
        val bandValueLabels = mutableListOf<TextView>()
        val presetChips = mutableMapOf<String, Chip>()
        var updatingFromPreset = false

        fun formatDb(db: Float): String {
            val rounded = db.roundToInt()
            return if (rounded > 0) "+$rounded dB" else "$rounded dB"
        }

        fun updateUiEnabled(enabled: Boolean) {
            val alpha = if (enabled) 1f else 0.45f
            binding.seekPreAmp.isEnabled = enabled
            binding.seekPreAmp.alpha = alpha
            binding.chipGroupPresets.alpha = alpha
            bandSeekBars.forEach {
                it.isEnabled = enabled
                it.alpha = alpha
            }
        }

        fun pushState() {
            onChanged(state.copy(bands = state.bands.toList()))
        }

        fun syncSlidersFromState() {
            updatingFromPreset = true
            binding.seekPreAmp.progress = (state.preAmp + 20f).roundToInt().coerceIn(0, 40)
            binding.tvPreAmpVal.text = formatDb(state.preAmp)
            for (i in 0 until EqualizerSettings.BAND_COUNT) {
                val v = state.bands.getOrElse(i) { 0f }
                bandSeekBars.getOrNull(i)?.progress = (v + 20f).roundToInt().coerceIn(0, 40)
                bandValueLabels.getOrNull(i)?.text = formatDb(v)
            }
            updatingFromPreset = false
        }

        // Build preset chips
        for (preset in EqualizerPresets.ALL) {
            val chip = Chip(context).apply {
                text = preset.name
                isCheckable = true
                isChecked = preset.name == state.presetName
                setOnClickListener {
                    if (!state.enabled) {
                        state = state.copy(enabled = true)
                        binding.switchEqEnabled.isChecked = true
                        updateUiEnabled(true)
                    }
                    state = state.copy(
                        presetName = preset.name,
                        preAmp = preset.preAmp,
                        bands = preset.bands
                    )
                    syncSlidersFromState()
                    pushState()
                }
            }
            presetChips[preset.name] = chip
            binding.chipGroupPresets.addView(chip)
        }

        // Build 10 band sliders
        val density = context.resources.displayMetrics.density
        for (i in 0 until EqualizerSettings.BAND_COUNT) {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = (6 * density).toInt()
                }
            }

            val label = TextView(context).apply {
                layoutParams = LinearLayout.LayoutParams((54 * density).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
                text = EqualizerSettings.BAND_LABELS[i]
                textSize = 12f
                setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
            }

            val seek = SeekBar(context).apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                max = 40
                progress = (state.bands.getOrElse(i) { 0f } + 20f).roundToInt().coerceIn(0, 40)
                progressTintList = ContextCompat.getColorStateList(context, R.color.mx_blue)
                thumbTintList = ContextCompat.getColorStateList(context, R.color.mx_cyan)
            }

            val valText = TextView(context).apply {
                layoutParams = LinearLayout.LayoutParams((54 * density).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
                gravity = Gravity.END
                textSize = 11.5f
                text = formatDb(state.bands.getOrElse(i) { 0f })
                setTextColor(ContextCompat.getColor(context, R.color.text_primary))
            }

            seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (!fromUser || updatingFromPreset) return
                    val db = (progress - 20).toFloat()
                    valText.text = formatDb(db)
                    val newBands = state.bands.toMutableList()
                    if (i in newBands.indices) newBands[i] = db
                    state = state.copy(presetName = "Custom", bands = newBands)
                    binding.chipGroupPresets.clearCheck()
                    pushState()
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
                override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
            })

            bandSeekBars.add(seek)
            bandValueLabels.add(valText)

            row.addView(label)
            row.addView(seek)
            row.addView(valText)
            binding.containerEqBands.addView(row)
        }

        // Preamp
        binding.seekPreAmp.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser || updatingFromPreset) return
                val db = (progress - 20).toFloat()
                binding.tvPreAmpVal.text = formatDb(db)
                state = state.copy(presetName = "Custom", preAmp = db)
                binding.chipGroupPresets.clearCheck()
                pushState()
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })

        // Enable toggle
        binding.switchEqEnabled.isChecked = state.enabled
        syncSlidersFromState()
        updateUiEnabled(state.enabled)

        binding.switchEqEnabled.setOnCheckedChangeListener { _, isChecked ->
            state = state.copy(enabled = isChecked)
            updateUiEnabled(isChecked)
            pushState()
        }

        binding.btnEqReset.setOnClickListener {
            val flat = EqualizerPresets.ALL.first()
            state = state.copy(presetName = flat.name, preAmp = flat.preAmp, bands = flat.bands)
            presetChips[flat.name]?.isChecked = true
            syncSlidersFromState()
            pushState()
        }

        binding.btnEqDone.setOnClickListener { dialog.dismiss() }

        dialog.show()
    }

    fun showSubtitleStyleSheet(
        context: Context,
        initial: SubtitleStyleSettings,
        onApply: (SubtitleStyleSettings) -> Unit
    ) {
        val dialog = BottomSheetDialog(context)
        val binding = DialogSubtitleStyleBinding.inflate(LayoutInflater.from(context))
        dialog.setContentView(binding.root)

        var state = initial

        fun updatePreview() {
            val preview = binding.tvSubPreview
            preview.textSize = state.fontSizeDisplaySp()
            preview.setTextColor(0xFF000000.toInt() or state.colorRgb)
            preview.setTypeface(preview.typeface, if (state.bold) Typeface.BOLD else Typeface.NORMAL)

            val bgArgb = (state.bgOpacity.coerceIn(0, 255) shl 24) or (state.bgColorRgb and 0x00FFFFFF)
            val gd = GradientDrawable().apply {
                setColor(bgArgb)
                cornerRadius = 6f * context.resources.displayMetrics.density
            }
            preview.background = gd
            if (state.outlineThickness > 0) {
                preview.setShadowLayer(state.outlineThickness.toFloat(), 1.5f, 1.5f, Color.BLACK)
            } else {
                preview.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
            }
            val lp = preview.layoutParams as ViewGroup.MarginLayoutParams
            lp.bottomMargin = ((state.marginPx / 160f) * 38f * context.resources.displayMetrics.density)
                .roundToInt()
                .coerceAtLeast((6 * context.resources.displayMetrics.density).toInt())
            preview.layoutParams = lp

            binding.tvSubMarginVal.text = String.format(Locale.US, "%d px", state.marginPx)
        }

        fun <T> populateChips(
            group: com.google.android.material.chip.ChipGroup,
            options: List<Pair<String, T>>,
            selectedValue: T,
            onSelect: (T) -> Unit
        ) {
            group.removeAllViews()
            for ((label, value) in options) {
                val chip = Chip(context).apply {
                    text = label
                    isCheckable = true
                    isChecked = (value == selectedValue)
                    setOnClickListener {
                        onSelect(value)
                        updatePreview()
                    }
                }
                group.addView(chip)
            }
        }

        fun rebuildAllChips() {
            populateChips(binding.chipGroupSubSize, SubtitleStyleSettings.SIZE_OPTIONS, state.relFontSize) {
                state = state.copy(relFontSize = it)
            }
            populateChips(binding.chipGroupSubColor, SubtitleStyleSettings.COLOR_OPTIONS, state.colorRgb) {
                state = state.copy(colorRgb = it)
            }
            populateChips(binding.chipGroupSubBgOpacity, SubtitleStyleSettings.BG_OPACITY_OPTIONS, state.bgOpacity) {
                state = state.copy(bgOpacity = it)
            }
            populateChips(binding.chipGroupSubBgColor, SubtitleStyleSettings.BG_COLOR_OPTIONS, state.bgColorRgb) {
                state = state.copy(bgColorRgb = it)
            }
            populateChips(binding.chipGroupSubOutline, SubtitleStyleSettings.OUTLINE_OPTIONS, state.outlineThickness) {
                state = state.copy(outlineThickness = it)
            }
            binding.switchSubBold.isChecked = state.bold
            binding.seekSubMargin.progress = state.marginPx.coerceIn(0, 160)
            updatePreview()
        }

        binding.switchSubBold.setOnCheckedChangeListener { _, isChecked ->
            state = state.copy(bold = isChecked)
            updatePreview()
        }

        binding.seekSubMargin.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                state = state.copy(marginPx = progress)
                updatePreview()
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })

        binding.btnSubStyleReset.setOnClickListener {
            state = SubtitleStyleSettings()
            rebuildAllChips()
        }

        binding.btnSubStyleApply.setOnClickListener {
            dialog.dismiss()
            onApply(state)
        }

        rebuildAllChips()
        dialog.show()
    }
}
