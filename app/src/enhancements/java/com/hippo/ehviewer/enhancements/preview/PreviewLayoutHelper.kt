package com.hippo.ehviewer.enhancements.preview

import android.content.Context
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.SwitchCompat
import com.hippo.ehviewer.R
import com.hippo.ehviewer.Settings
import com.hippo.ehviewer.client.EhUrl
import com.hippo.ehviewer.enhancements.EnhancementSettings
import com.hippo.widget.SimpleGridAutoSpanLayout
import com.hippo.widget.recyclerview.AutoGridLayoutManager

/**
 * Controls manual preview column counts (Auto / 2 / 3 / 4 / 5), one-shot E-Hentai Large
 * thumbnail requests (ts_l), and instant client-side clarity sharpening.
 */
object PreviewLayoutHelper {

    interface DisplaySettingsListener {
        fun onDisplaySettingsApplied(
            columnsChanged: Boolean,
            sharpenChanged: Boolean,
            largeModeChanged: Boolean,
            largeModeEnabled: Boolean
        )
    }

    private val COLUMN_CHOICES = intArrayOf(
        EnhancementSettings.PREVIEW_COLUMNS_AUTO,
        2,
        3,
        4,
        5
    )

    @JvmStatic
    fun applyColumns(
        layoutManager: AutoGridLayoutManager,
        context: Context,
        fallbackColumnWidthPx: Int
    ) {
        val fixedColumns = EnhancementSettings.getPreviewColumnCount(context)
        if (fixedColumns > 0) {
            layoutManager.setColumnSize(-1)
            layoutManager.spanCount = fixedColumns
        } else {
            layoutManager.setColumnSize(fallbackColumnWidthPx)
        }
    }

    @JvmStatic
    fun applyColumns(
        gridLayout: SimpleGridAutoSpanLayout,
        context: Context,
        fallbackColumnWidthPx: Int
    ) {
        val fixedColumns = EnhancementSettings.getPreviewColumnCount(context)
        if (fixedColumns > 0) {
            gridLayout.setColumnSize(-1)
            gridLayout.setColumnCount(fixedColumns)
        } else {
            gridLayout.setColumnSize(fallbackColumnWidthPx)
            gridLayout.setStrategy(SimpleGridAutoSpanLayout.STRATEGY_SUITABLE_SIZE)
        }
    }

    /**
     * Builds the preview page URL, optionally appending E-Hentai's inline_set query
     * (`ts_l` for 200x300 large thumbnails, `ts_m` for standard thumbnails).
     */
    @JvmStatic
    fun buildPreviewPageUrl(
        gid: Long,
        token: String,
        page: Int,
        inlineThumbSet: String?
    ): String {
        val base = EhUrl.getGalleryDetailUrl(gid, token, page, false)
        if (inlineThumbSet.isNullOrEmpty()) return base
        val sep = if (base.contains('?')) '&' else '?'
        return "$base${sep}inline_set=$inlineThumbSet"
    }

    @JvmStatic
    fun showDisplayDialog(
        context: Context,
        listener: DisplaySettingsListener
    ) {
        val density = context.resources.displayMetrics.density
        val padH = (20 * density).toInt()
        val padV = (12 * density).toInt()

        val initialColumns = EnhancementSettings.getPreviewColumnCount(context)
        val initialSharpen = EnhancementSettings.isPreviewSharpenEnabled(context)
        val initialLarge = EnhancementSettings.isPreviewLargeModePreferred(context)

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padH, padV, padH, padV)
        }

        val colTitle = TextView(context).apply {
            text = context.getString(R.string.enh_preview_columns_title)
            textSize = 14f
            setPadding(0, 0, 0, (6 * density).toInt())
        }
        root.addView(colTitle)

        val radioGroup = RadioGroup(context).apply {
            orientation = RadioGroup.VERTICAL
        }
        val labels = context.resources.getStringArray(R.array.enh_preview_columns_entries)
        for (i in COLUMN_CHOICES.indices) {
            val cols = COLUMN_CHOICES[i]
            val rb = RadioButton(context).apply {
                id = 1000 + i
                text = labels.getOrElse(i) { if (cols == 0) "Auto" else cols.toString() }
                tag = cols
                setPadding((8 * density).toInt(), (6 * density).toInt(), 0, (6 * density).toInt())
            }
            radioGroup.addView(rb)
            if (cols == initialColumns) {
                radioGroup.check(rb.id)
            }
        }
        root.addView(radioGroup)

        val sharpenSwitch = SwitchCompat(context).apply {
            text = context.getString(R.string.enh_preview_sharpen_title)
            isChecked = initialSharpen
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, (14 * density).toInt(), 0, (6 * density).toInt())
        }
        root.addView(sharpenSwitch)

        val sharpenHint = TextView(context).apply {
            text = context.getString(R.string.enh_preview_sharpen_summary)
            textSize = 12f
            alpha = 0.72f
        }
        root.addView(sharpenHint)

        val largeSwitch = SwitchCompat(context).apply {
            text = context.getString(R.string.enh_preview_large_mode_title)
            isChecked = initialLarge
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, (14 * density).toInt(), 0, (6 * density).toInt())
        }
        root.addView(largeSwitch)

        val largeHint = TextView(context).apply {
            text = context.getString(R.string.enh_preview_large_mode_summary)
            textSize = 12f
            alpha = 0.72f
        }
        root.addView(largeHint)

        AlertDialog.Builder(context)
            .setTitle(R.string.enh_preview_display_dialog_title)
            .setView(root)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val checkedId = radioGroup.checkedRadioButtonId
                val checkedView = radioGroup.findViewById<RadioButton?>(checkedId)
                val selectedCols = (checkedView?.tag as? Int) ?: initialColumns
                val selectedSharpen = sharpenSwitch.isChecked
                val selectedLarge = largeSwitch.isChecked

                val columnsChanged = selectedCols != initialColumns
                val sharpenChanged = selectedSharpen != initialSharpen
                val largeChanged = selectedLarge != initialLarge

                EnhancementSettings.setPreviewColumnCount(context, selectedCols)
                EnhancementSettings.setPreviewSharpenEnabled(context, selectedSharpen)
                EnhancementSettings.setPreviewLargeModePreferred(context, selectedLarge)

                if (selectedLarge && Settings.getThumbResolution() < 2) {
                    androidx.preference.PreferenceManager.getDefaultSharedPreferences(context.applicationContext)
                        .edit()
                        .putString(Settings.KEY_THUMB_RESOLUTION, "2")
                        .apply()
                }

                listener.onDisplaySettingsApplied(
                    columnsChanged = columnsChanged,
                    sharpenChanged = sharpenChanged,
                    largeModeChanged = largeChanged,
                    largeModeEnabled = selectedLarge
                )
            }
            .show()
    }
}
