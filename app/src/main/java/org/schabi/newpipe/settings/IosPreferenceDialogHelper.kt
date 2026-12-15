package org.schabi.newpipe.settings

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.EditText
import android.widget.TextView
import androidx.preference.EditTextPreference
import androidx.preference.ListPreference
import androidx.preference.MultiSelectListPreference
import androidx.preference.Preference
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import org.schabi.newpipe.R

object IosPreferenceDialogHelper {

    @JvmStatic
    fun showIfSupported(context: Context, preference: Preference): Boolean {
        return when (preference) {
            is ListPreference -> {
                showListDialog(context, preference)
                true
            }

            is MultiSelectListPreference -> {
                showMultiSelectDialog(context, preference)
                true
            }

            is EditTextPreference -> {
                showEditTextDialog(context, preference)
                true
            }

            else -> false
        }
    }

    private fun createRoundedDialog(context: Context, contentView: View): Dialog {
        return Dialog(context).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            setContentView(contentView)
            window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            val margin = (24 * context.resources.displayMetrics.density).toInt()
            val width = context.resources.displayMetrics.widthPixels - margin * 2
            window?.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
    }

    private fun showListDialog(context: Context, pref: ListPreference) {
        val view = LayoutInflater.from(context).inflate(R.layout.ios_dialog_list, null)
        val dialog = createRoundedDialog(context, view)

        view.findViewById<TextView>(R.id.ios_dialog_title).text =
            pref.dialogTitle ?: pref.title
        val rv = view.findViewById<RecyclerView>(R.id.ios_dialog_list)
        rv.layoutManager = LinearLayoutManager(context)

        val entries = pref.entries ?: emptyArray()
        val values = pref.entryValues ?: emptyArray()
        val selectedValue = pref.value

        rv.adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = object : RecyclerView.ViewHolder(
                LayoutInflater.from(parent.context)
                    .inflate(R.layout.ios_dialog_list_item, parent, false)
            ) {}

            override fun getItemCount(): Int = entries.size

            override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
                val tv = holder.itemView.findViewById<TextView>(R.id.ios_dialog_item_text)
                val check = holder.itemView.findViewById<View>(R.id.ios_dialog_item_check)
                val entryVal = values.getOrNull(position)?.toString()
                val isSelected = entryVal != null && entryVal == selectedValue
                tv.text = entries[position]
                tv.setTextColor(
                    if (isSelected) Color.parseColor("#0A84FF") else Color.WHITE
                )
                check.visibility = if (isSelected) View.VISIBLE else View.INVISIBLE

                holder.itemView.setOnClickListener {
                    if (entryVal != null && pref.callChangeListener(entryVal)) {
                        pref.value = entryVal
                    }
                    dialog.dismiss()
                }
            }
        }

        view.findViewById<View>(R.id.ios_dialog_cancel).setOnClickListener {
            dialog.dismiss()
        }
        dialog.show()
    }

    private fun showMultiSelectDialog(context: Context, pref: MultiSelectListPreference) {
        val view = LayoutInflater.from(context).inflate(R.layout.ios_dialog_list, null)
        val dialog = createRoundedDialog(context, view)

        view.findViewById<TextView>(R.id.ios_dialog_title).text =
            pref.dialogTitle ?: pref.title
        val okBtn = view.findViewById<View>(R.id.ios_dialog_ok)
        okBtn.visibility = View.VISIBLE

        val rv = view.findViewById<RecyclerView>(R.id.ios_dialog_list)
        rv.layoutManager = LinearLayoutManager(context)

        val entries = pref.entries ?: emptyArray()
        val values = pref.entryValues ?: emptyArray()
        val selected = pref.values.toMutableSet()

        rv.adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = object : RecyclerView.ViewHolder(
                LayoutInflater.from(parent.context)
                    .inflate(R.layout.ios_dialog_list_item, parent, false)
            ) {}

            override fun getItemCount(): Int = entries.size

            override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
                val tv = holder.itemView.findViewById<TextView>(R.id.ios_dialog_item_text)
                val check = holder.itemView.findViewById<View>(R.id.ios_dialog_item_check)
                val entryVal = values.getOrNull(position)?.toString() ?: return
                val isSelected = selected.contains(entryVal)
                tv.text = entries[position]
                tv.setTextColor(
                    if (isSelected) Color.parseColor("#0A84FF") else Color.WHITE
                )
                check.visibility = if (isSelected) View.VISIBLE else View.INVISIBLE

                holder.itemView.setOnClickListener {
                    if (selected.contains(entryVal)) {
                        selected.remove(entryVal)
                    } else {
                        selected.add(entryVal)
                    }
                    notifyItemChanged(holder.bindingAdapterPosition)
                }
            }
        }

        view.findViewById<View>(R.id.ios_dialog_cancel).setOnClickListener {
            dialog.dismiss()
        }
        okBtn.setOnClickListener {
            if (pref.callChangeListener(selected)) {
                pref.values = selected
            }
            dialog.dismiss()
        }
        dialog.show()
    }

    private fun showEditTextDialog(context: Context, pref: EditTextPreference) {
        val view = LayoutInflater.from(context).inflate(R.layout.ios_dialog_edittext, null)
        val dialog = createRoundedDialog(context, view)

        view.findViewById<TextView>(R.id.ios_dialog_title).text =
            pref.dialogTitle ?: pref.title
        val editText = view.findViewById<EditText>(R.id.ios_dialog_edittext)
        editText.setText(pref.text ?: "")
        editText.setSelection(editText.text.length)

        view.findViewById<View>(R.id.ios_dialog_cancel).setOnClickListener {
            dialog.dismiss()
        }
        view.findViewById<View>(R.id.ios_dialog_ok).setOnClickListener {
            val newValue = editText.text.toString()
            if (pref.callChangeListener(newValue)) {
                pref.text = newValue
            }
            dialog.dismiss()
        }
        dialog.show()
    }
}
