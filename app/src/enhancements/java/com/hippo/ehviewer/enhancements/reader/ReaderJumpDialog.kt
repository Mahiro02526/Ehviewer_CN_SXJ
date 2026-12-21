package com.hippo.ehviewer.enhancements.reader

import android.content.Context
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.hippo.ehviewer.R
import com.hippo.ehviewer.enhancements.preview.PreviewJumpMath

/**
 * Direct numeric page-jump dialog triggered from the Reader HUD progress badge or SeekBar
 * page labels in GalleryActivity. Works across both Modern Reader and Legacy GL modes.
 */
object ReaderJumpDialog {

    @JvmStatic
    @JvmOverloads
    fun show(
        context: Context,
        totalPages: Int,
        currentPageZeroBased: Int,
        onJumpToPageZeroBased: (Int) -> Unit,
        onDismiss: (() -> Unit)? = null,
        bookmarksCount: Int = 0,
        onOpenBookmarks: (() -> Unit)? = null
    ) {
        if (totalPages <= 0) return

        val view = LayoutInflater.from(context).inflate(R.layout.enh_dialog_preview_jump, null)
        val summaryView = view.findViewById<TextView>(R.id.enh_jump_summary)
        val inputLayout = view.findViewById<TextInputLayout>(R.id.enh_jump_input_layout)
        val inputEdit = view.findViewById<TextInputEditText>(R.id.enh_jump_input)
        val startView = view.findViewById<TextView>(R.id.enh_jump_start)
        val endView = view.findViewById<TextView>(R.id.enh_jump_end)
        val seekBar = view.findViewById<SeekBar>(R.id.enh_jump_seekbar)
        val mappingHint = view.findViewById<TextView>(R.id.enh_jump_mapping_hint)

        val initialOneBased = (currentPageZeroBased + 1).coerceIn(1, totalPages)

        summaryView.text = context.getString(R.string.enh_reader_jump_summary, initialOneBased, totalPages)
        inputLayout.hint = context.getString(R.string.enh_preview_jump_input_hint, totalPages)
        startView.text = "1"
        endView.text = totalPages.toString()
        seekBar.max = (totalPages - 1).coerceAtLeast(0)
        seekBar.progress = initialOneBased - 1
        mappingHint.visibility = View.GONE

        var suppressTextWatcher = false
        var suppressSeekListener = false

        val builder = AlertDialog.Builder(context)
            .setTitle(R.string.enh_reader_jump_title)
            .setView(view)
            .setPositiveButton(android.R.string.ok, null)
            .setNegativeButton(android.R.string.cancel, null)

        if (onOpenBookmarks != null && bookmarksCount > 0) {
            builder.setNeutralButton(context.getString(R.string.enh_bookmarks_button, bookmarksCount)) { _, _ ->
                onOpenBookmarks.invoke()
            }
        }

        val dialog = builder.create()

        fun submitJump(): Boolean {
            val parsed = PreviewJumpMath.parseImageNumber(inputEdit.text?.toString(), totalPages)
            if (parsed == null) {
                inputLayout.error = context.getString(R.string.enh_preview_jump_error_range, totalPages)
                return false
            }
            dialog.dismiss()
            onJumpToPageZeroBased(parsed - 1)
            return true
        }

        inputEdit.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (suppressTextWatcher) return
                val parsed = PreviewJumpMath.parseImageNumber(s?.toString(), totalPages)
                if (parsed != null) {
                    inputLayout.error = null
                    suppressSeekListener = true
                    seekBar.progress = parsed - 1
                    suppressSeekListener = false
                } else if (!s.isNullOrBlank()) {
                    inputLayout.error = context.getString(R.string.enh_preview_jump_error_range, totalPages)
                } else {
                    inputLayout.error = null
                }
            }
        })

        seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                if (suppressSeekListener) return
                val targetOneBased = (progress + 1).coerceIn(1, totalPages)
                suppressTextWatcher = true
                inputEdit.setText(targetOneBased.toString())
                inputEdit.setSelection(inputEdit.text?.length ?: 0)
                inputLayout.error = null
                suppressTextWatcher = false
            }

            override fun onStartTrackingTouch(sb: SeekBar?) = Unit
            override fun onStopTrackingTouch(sb: SeekBar?) = Unit
        })

        inputEdit.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_DONE) {
                submitJump()
                true
            } else {
                false
            }
        }

        dialog.setOnDismissListener {
            onDismiss?.invoke()
        }

        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        dialog.show()

        suppressTextWatcher = true
        inputEdit.setText(initialOneBased.toString())
        inputEdit.selectAll()
        inputEdit.requestFocus()
        suppressTextWatcher = false

        dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.setOnClickListener {
            submitJump()
        }
    }
}
