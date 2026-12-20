package com.hippo.ehviewer.enhancements.preview

import android.content.Context
import android.content.DialogInterface
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.hippo.ehviewer.R

/**
 * Direct image-number jump dialog for GalleryPreviewsScene.
 *
 * Lets the user type an exact 1-based image number (or scrub via slider), displays live
 * mapping to the corresponding E-Hentai preview page, and supports either jumping within
 * the preview grid or opening the Reader directly at that image.
 */
object PreviewJumpDialog {

    interface Listener {
        fun onJumpToImageInPreview(target: PreviewJumpMath.JumpTarget)
        fun onOpenReaderAtImage(imageIndexZeroBased: Int)
    }

    @JvmStatic
    fun show(
        context: Context,
        totalImages: Int,
        totalPreviewPages: Int,
        previewPerPage: Int,
        currentImageOneBased: Int,
        listener: Listener
    ) {
        if (totalImages <= 0) return

        val view = LayoutInflater.from(context).inflate(R.layout.enh_dialog_preview_jump, null)
        val summaryView = view.findViewById<TextView>(R.id.enh_jump_summary)
        val inputLayout = view.findViewById<TextInputLayout>(R.id.enh_jump_input_layout)
        val inputEdit = view.findViewById<TextInputEditText>(R.id.enh_jump_input)
        val startView = view.findViewById<TextView>(R.id.enh_jump_start)
        val endView = view.findViewById<TextView>(R.id.enh_jump_end)
        val seekBar = view.findViewById<SeekBar>(R.id.enh_jump_seekbar)
        val mappingHint = view.findViewById<TextView>(R.id.enh_jump_mapping_hint)

        val initialImage = currentImageOneBased.coerceIn(1, totalImages)
        val safePreviewPages = totalPreviewPages.coerceAtLeast(1)

        summaryView.text = context.getString(
            R.string.enh_preview_jump_summary,
            totalImages,
            safePreviewPages
        )
        inputLayout.hint = context.getString(R.string.enh_preview_jump_input_hint, totalImages)
        startView.text = "1"
        endView.text = totalImages.toString()
        seekBar.max = (totalImages - 1).coerceAtLeast(0)
        seekBar.progress = initialImage - 1

        var suppressTextWatcher = false
        var suppressSeekListener = false

        val dialog = AlertDialog.Builder(context)
            .setTitle(R.string.enh_preview_jump_title)
            .setView(view)
            .setPositiveButton(R.string.enh_preview_jump_action, null)
            .setNeutralButton(
                context.getString(R.string.enh_preview_jump_read_action, initialImage),
                null
            )
            .setNegativeButton(android.R.string.cancel, null)
            .create()

        fun updateMappingAndButtons(imageNumber: Int) {
            val target = PreviewJumpMath.mapImageToPreviewPage(
                imageNumberOneBased = imageNumber,
                totalImages = totalImages,
                previewPages = safePreviewPages,
                previewPerPage = previewPerPage
            )
            mappingHint.text = context.getString(
                R.string.enh_preview_jump_mapping,
                target.imageNumberOneBased,
                totalImages,
                target.previewPageZeroBased + 1
            )
            dialog.getButton(DialogInterface.BUTTON_NEUTRAL)?.text =
                context.getString(R.string.enh_preview_jump_read_action, target.imageNumberOneBased)
        }

        fun submitJumpToPreview(): Boolean {
            val parsed = PreviewJumpMath.parseImageNumber(inputEdit.text?.toString(), totalImages)
            if (parsed == null) {
                inputLayout.error = context.getString(R.string.enh_preview_jump_error_range, totalImages)
                return false
            }
            val target = PreviewJumpMath.mapImageToPreviewPage(
                imageNumberOneBased = parsed,
                totalImages = totalImages,
                previewPages = safePreviewPages,
                previewPerPage = previewPerPage
            )
            dialog.dismiss()
            listener.onJumpToImageInPreview(target)
            return true
        }

        fun submitOpenReader(): Boolean {
            val parsed = PreviewJumpMath.parseImageNumber(inputEdit.text?.toString(), totalImages)
            if (parsed == null) {
                inputLayout.error = context.getString(R.string.enh_preview_jump_error_range, totalImages)
                return false
            }
            dialog.dismiss()
            listener.onOpenReaderAtImage(parsed - 1)
            return true
        }

        inputEdit.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (suppressTextWatcher) return
                val parsed = PreviewJumpMath.parseImageNumber(s?.toString(), totalImages)
                if (parsed != null) {
                    inputLayout.error = null
                    suppressSeekListener = true
                    seekBar.progress = parsed - 1
                    suppressSeekListener = false
                    updateMappingAndButtons(parsed)
                } else if (!s.isNullOrBlank()) {
                    inputLayout.error = context.getString(R.string.enh_preview_jump_error_range, totalImages)
                } else {
                    inputLayout.error = null
                }
            }
        })

        seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                if (suppressSeekListener) return
                val imageNumber = (progress + 1).coerceIn(1, totalImages)
                suppressTextWatcher = true
                inputEdit.setText(imageNumber.toString())
                inputEdit.setSelection(inputEdit.text?.length ?: 0)
                inputLayout.error = null
                suppressTextWatcher = false
                updateMappingAndButtons(imageNumber)
            }

            override fun onStartTrackingTouch(sb: SeekBar?) = Unit
            override fun onStopTrackingTouch(sb: SeekBar?) = Unit
        })

        inputEdit.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_DONE) {
                submitJumpToPreview()
                true
            } else {
                false
            }
        }

        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        dialog.show()

        suppressTextWatcher = true
        inputEdit.setText(initialImage.toString())
        inputEdit.selectAll()
        inputEdit.requestFocus()
        suppressTextWatcher = false
        updateMappingAndButtons(initialImage)

        dialog.getButton(DialogInterface.BUTTON_POSITIVE)?.setOnClickListener {
            submitJumpToPreview()
        }
        dialog.getButton(DialogInterface.BUTTON_NEUTRAL)?.setOnClickListener {
            submitOpenReader()
        }
    }
}
