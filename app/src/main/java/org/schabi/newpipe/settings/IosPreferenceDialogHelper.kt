package org.schabi.newpipe.settings

import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.annotation.DrawableRes
import androidx.core.content.ContextCompat
import androidx.core.widget.ImageViewCompat
import androidx.preference.EditTextPreference
import androidx.preference.ListPreference
import androidx.preference.MultiSelectListPreference
import androidx.preference.Preference
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import org.schabi.newpipe.R
import org.schabi.newpipe.util.ThemeHelper

object IosPreferenceDialogHelper {

    private const val CORAL_ACCENT = 0xFFFF5244.toInt()
    private const val CORAL_TINT_FILL = 0x1CFF5244
    private const val CORAL_BADGE_BG = 0x33FF5244
    private const val CORAL_TEXT_SOFT = 0xFFFF7A6E.toInt()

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

    private fun isLightTheme(context: Context): Boolean {
        return ThemeHelper.getSettingsThemeStyle(context) == R.style.LightSettingsTheme
    }

    private fun createBottomSheetDialog(context: Context, contentView: View): Dialog {
        val isLight = isLightTheme(context)
        val density = context.resources.displayMetrics.density
        val sheetBg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(if (isLight) 0xFFFFFFFF.toInt() else 0xFF1A1718.toInt())
            val r = 26f * density
            cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
            setStroke((1f * density).toInt(), if (isLight) 0x14000000 else 0x1FFFFFFF)
        }
        contentView.findViewById<View>(R.id.ios_dialog_root)?.background = sheetBg
        contentView.findViewById<View>(R.id.ios_dialog_handle)?.background =
            GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 2f * density
                setColor(if (isLight) 0xFFD1D1D6.toInt() else 0xFF48484A.toInt())
            }

        contentView.findViewById<TextView>(R.id.ios_dialog_title)
            ?.setTextColor(if (isLight) 0xFF0F0F0F.toInt() else Color.WHITE)
        contentView.findViewById<TextView>(R.id.ios_dialog_subtitle)
            ?.setTextColor(if (isLight) 0xFF6E6E73.toInt() else 0xFFB0A29F.toInt())

        val cancelBtn = contentView.findViewById<TextView>(R.id.ios_dialog_cancel)
        val okBtn = contentView.findViewById<TextView>(R.id.ios_dialog_ok)
        cancelBtn?.apply {
            background = buildPillDrawable(
                fillColor = if (isLight) 0xFFE9E9EE.toInt() else 0xFF2C2C2E.toInt(),
                rippleColor = if (isLight) 0x18000000 else 0x26FFFFFF,
                radiusPx = 23f * density
            )
            setTextColor(if (isLight) 0xFF1C1C1E.toInt() else Color.WHITE)
        }
        okBtn?.apply {
            background = buildPillDrawable(
                fillColor = CORAL_ACCENT,
                rippleColor = 0x33FFFFFF,
                radiusPx = 23f * density
            )
            setTextColor(Color.WHITE)
        }

        return Dialog(context).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            setContentView(contentView)
            window?.apply {
                setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                setGravity(Gravity.BOTTOM)
                val maxW = (500 * density).toInt()
                val width = minOf(context.resources.displayMetrics.widthPixels, maxW)
                setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT)
                setDimAmount(0.62f)
                setWindowAnimations(android.R.style.Animation_InputMethod)
            }
        }
    }

    private fun capRecyclerMaxHeight(context: Context, rv: RecyclerView) {
        val maxH = (context.resources.displayMetrics.heightPixels * 0.52f).toInt()
        rv.post {
            if (rv.height > maxH) {
                val lp = rv.layoutParams
                lp.height = maxH
                rv.layoutParams = lp
            }
        }
    }

    private fun styleOptionCard(
        context: Context,
        holderView: View,
        selected: Boolean,
        label: CharSequence,
        subtext: CharSequence?,
        @DrawableRes iconRes: Int,
        swatchColor: Int?
    ) {
        val isLight = isLightTheme(context)
        val density = context.resources.displayMetrics.density
        val card = holderView.findViewById<View>(R.id.ios_dialog_card)
        val iconWrap = holderView.findViewById<FrameLayout>(R.id.ios_dialog_item_icon_wrap)
        val iconView = holderView.findViewById<ImageView>(R.id.ios_dialog_item_icon)
        val swatchView = holderView.findViewById<View>(R.id.ios_dialog_item_swatch)
        val textView = holderView.findViewById<TextView>(R.id.ios_dialog_item_text)
        val badgeView = holderView.findViewById<TextView>(R.id.ios_dialog_item_badge)
        val subtextView = holderView.findViewById<TextView>(R.id.ios_dialog_item_subtext)
        val radioWrap = holderView.findViewById<FrameLayout>(R.id.ios_dialog_item_radio)
        val checkView = holderView.findViewById<ImageView>(R.id.ios_dialog_item_check)

        val cardBg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 14f * density
            if (selected) {
                setColor(if (isLight) 0x12FF5244 else CORAL_TINT_FILL)
                setStroke((1.5f * density).toInt().coerceAtLeast(2), CORAL_ACCENT)
            } else {
                setColor(if (isLight) 0xFFF5F5F8.toInt() else 0xFF232022.toInt())
                setStroke((1f * density).toInt().coerceAtLeast(1), if (isLight) 0x18000000 else 0x1FFFFFFF)
            }
        }
        card.background = RippleDrawable(
            ColorStateList.valueOf(if (isLight) 0x14000000 else 0x22FFFFFF),
            cardBg,
            cardBg
        )

        iconWrap.visibility = View.VISIBLE
        iconWrap.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 9f * density
            setColor(
                when {
                    selected -> CORAL_BADGE_BG
                    isLight -> 0xFFE8E8ED.toInt()
                    else -> 0xFF322E30.toInt()
                }
            )
        }
        iconView.setImageDrawable(ContextCompat.getDrawable(context, iconRes))
        ImageViewCompat.setImageTintList(
            iconView,
            ColorStateList.valueOf(
                when {
                    selected -> CORAL_ACCENT
                    isLight -> 0xFF3A3A3C.toInt()
                    else -> 0xFFDADADA.toInt()
                }
            )
        )

        if (swatchColor != null) {
            swatchView.visibility = View.VISIBLE
            swatchView.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 6f * density
                setColor(swatchColor)
                setStroke((1f * density).toInt().coerceAtLeast(1), if (isLight) 0x33000000 else 0x33FFFFFF)
            }
        } else {
            swatchView.visibility = View.GONE
        }

        textView.text = label
        textView.setTextColor(if (isLight) 0xFF0F0F0F.toInt() else Color.WHITE)

        if (selected) {
            badgeView.visibility = View.VISIBLE
            badgeView.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 8f * density
                setColor(CORAL_BADGE_BG)
            }
            badgeView.setTextColor(if (isLight) CORAL_ACCENT else CORAL_TEXT_SOFT)
        } else {
            badgeView.visibility = View.GONE
        }

        if (!subtext.isNullOrBlank()) {
            subtextView.visibility = View.VISIBLE
            subtextView.text = subtext
            subtextView.setTextColor(if (isLight) 0xFF6E6E73.toInt() else 0xFFB0A29F.toInt())
        } else {
            subtextView.visibility = View.GONE
        }

        if (selected) {
            radioWrap.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(CORAL_ACCENT)
            }
            checkView.visibility = View.VISIBLE
        } else {
            radioWrap.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.TRANSPARENT)
                setStroke((1.5f * density).toInt().coerceAtLeast(2), if (isLight) 0xFFAEAEB2.toInt() else 0xFF7D6F6D.toInt())
            }
            checkView.visibility = View.GONE
        }
    }

    private fun resolveOptionMeta(label: String, value: String?): Triple<Int, Int?, String?> {
        val s = "${label.lowercase()} ${(value ?: "").lowercase()}"
        return when {
            s.contains("light") -> Triple(R.drawable.ic_wb_sunny, 0xFFEAEAEA.toInt(), null)
            s.contains("black") -> Triple(R.drawable.ic_palette, 0xFF000000.toInt(), null)
            s.contains("dark") -> Triple(R.drawable.ic_sleep_timer, 0xFF2C2C2E.toInt(), null)
            s.contains("auto") -> Triple(R.drawable.ic_stars, null, if (s.contains("device") || s.contains("system")) "Follow system" else null)
            s.contains("grid") || s.contains("card") -> Triple(R.drawable.ic_crop_portrait, null, null)
            s.contains("list") -> Triple(R.drawable.ic_list, null, null)
            s.contains("1080") || s.contains("720") || s.contains("1440") || s.contains("2160") -> Triple(R.drawable.ic_tv, null, null)
            s.contains("wifi") || s.contains("data") -> Triple(R.drawable.ic_trending_up, null, null)
            s.contains("min") || s.contains("hour") || s.contains("sec") || s.contains("off") -> Triple(R.drawable.ic_timer, null, null)
            s.contains("youtube") || s.contains("soundcloud") || s.contains("peertube") || s.contains("media") -> Triple(R.drawable.ic_public, null, null)
            else -> Triple(R.drawable.ic_playlist_play, null, null)
        }
    }

    private fun buildPillDrawable(fillColor: Int, rippleColor: Int, radiusPx: Float): RippleDrawable {
        val bg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx
            setColor(fillColor)
        }
        return RippleDrawable(ColorStateList.valueOf(rippleColor), bg, bg)
    }

    private fun showListDialog(context: Context, pref: ListPreference) {
        val entries = pref.entries ?: emptyArray()
        val values = pref.entryValues ?: emptyArray()
        var currentIdx = values.indexOfFirst { it?.toString() == pref.value }.coerceAtLeast(0)
        val subtitle = when (pref.key) {
            context.getString(R.string.theme_key) -> "Choose how NewPipe looks"
            context.getString(R.string.night_theme_key) -> "Preferred dark style for night"
            else -> "Select an option"
        }

        showSingleChoiceBottomSheet(
            context = context,
            title = pref.dialogTitle ?: pref.title ?: "",
            subtitle = subtitle,
            items = entries,
            itemValues = values.map { it?.toString() }.toTypedArray(),
            initialIndex = currentIdx,
            doneText = "Done"
        ) { selectedIdx ->
            val entryVal = values.getOrNull(selectedIdx)?.toString()
            if (entryVal != null && pref.callChangeListener(entryVal)) {
                pref.value = entryVal
            }
        }
    }

    @JvmStatic
    fun showSingleChoiceBottomSheet(
        context: Context,
        title: CharSequence,
        subtitle: CharSequence?,
        items: Array<out CharSequence>,
        itemValues: Array<String?>?,
        initialIndex: Int,
        doneText: CharSequence,
        onConfirmed: (Int) -> Unit
    ) {
        val view = LayoutInflater.from(context).inflate(R.layout.ios_dialog_list, null)
        val dialog = createBottomSheetDialog(context, view)

        view.findViewById<TextView>(R.id.ios_dialog_title).text = title
        val subtitleView = view.findViewById<TextView>(R.id.ios_dialog_subtitle)
        if (!subtitle.isNullOrBlank()) {
            subtitleView.visibility = View.VISIBLE
            subtitleView.text = subtitle
        } else {
            subtitleView.visibility = View.GONE
        }

        val okBtn = view.findViewById<TextView>(R.id.ios_dialog_ok)
        okBtn.visibility = View.VISIBLE
        okBtn.text = doneText

        var selectedIdx = initialIndex.coerceIn(0, (items.size - 1).coerceAtLeast(0))
        val rv = view.findViewById<RecyclerView>(R.id.ios_dialog_list)
        rv.layoutManager = LinearLayoutManager(context)
        rv.adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
                object : RecyclerView.ViewHolder(
                    LayoutInflater.from(parent.context)
                        .inflate(R.layout.ios_dialog_list_item, parent, false)
                ) {}

            override fun getItemCount(): Int = items.size

            override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
                val label = items[position].toString()
                val valStr = itemValues?.getOrNull(position)
                val (iconRes, swatchColor, extraSub) = resolveOptionMeta(label, valStr)
                styleOptionCard(
                    context = context,
                    holderView = holder.itemView,
                    selected = position == selectedIdx,
                    label = label,
                    subtext = extraSub,
                    iconRes = iconRes,
                    swatchColor = swatchColor
                )
                holder.itemView.setOnClickListener {
                    val prev = selectedIdx
                    selectedIdx = holder.bindingAdapterPosition
                    if (prev != RecyclerView.NO_POSITION) notifyItemChanged(prev)
                    notifyItemChanged(selectedIdx)
                }
            }
        }
        capRecyclerMaxHeight(context, rv)

        view.findViewById<View>(R.id.ios_dialog_cancel).setOnClickListener {
            dialog.dismiss()
        }
        okBtn.setOnClickListener {
            onConfirmed(selectedIdx)
            dialog.dismiss()
        }
        dialog.show()
    }

    @JvmStatic
    fun showConfirmationBottomSheet(
        context: Context,
        title: CharSequence,
        message: CharSequence?,
        confirmText: CharSequence,
        onConfirmed: () -> Unit
    ) {
        val view = LayoutInflater.from(context).inflate(R.layout.ios_dialog_list, null)
        val dialog = createBottomSheetDialog(context, view)
        val isLight = isLightTheme(context)

        view.findViewById<TextView>(R.id.ios_dialog_title).text = title
        view.findViewById<View>(R.id.ios_dialog_subtitle).visibility = View.GONE
        view.findViewById<View>(R.id.ios_dialog_list).visibility = View.GONE

        val msgView = view.findViewById<TextView>(R.id.ios_dialog_message)
        if (!message.isNullOrBlank()) {
            msgView.visibility = View.VISIBLE
            msgView.text = message
            msgView.setTextColor(if (isLight) 0xFF6E6E73.toInt() else 0xFFB0A29F.toInt())
        } else {
            msgView.visibility = View.GONE
        }

        val okBtn = view.findViewById<TextView>(R.id.ios_dialog_ok)
        okBtn.visibility = View.VISIBLE
        okBtn.text = confirmText

        view.findViewById<View>(R.id.ios_dialog_cancel).setOnClickListener {
            dialog.dismiss()
        }
        okBtn.setOnClickListener {
            onConfirmed()
            dialog.dismiss()
        }
        dialog.show()
    }

    private fun showMultiSelectDialog(context: Context, pref: MultiSelectListPreference) {
        val view = LayoutInflater.from(context).inflate(R.layout.ios_dialog_list, null)
        val dialog = createBottomSheetDialog(context, view)

        view.findViewById<TextView>(R.id.ios_dialog_title).text =
            pref.dialogTitle ?: pref.title
        val sub = view.findViewById<TextView>(R.id.ios_dialog_subtitle)
        sub.visibility = View.VISIBLE
        sub.text = "Select one or more options"

        val okBtn = view.findViewById<TextView>(R.id.ios_dialog_ok)
        okBtn.visibility = View.VISIBLE
        okBtn.text = "Done"

        val entries = pref.entries ?: emptyArray()
        val values = pref.entryValues ?: emptyArray()
        val selected = pref.values.toMutableSet()

        val rv = view.findViewById<RecyclerView>(R.id.ios_dialog_list)
        rv.layoutManager = LinearLayoutManager(context)
        rv.adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
                object : RecyclerView.ViewHolder(
                    LayoutInflater.from(parent.context)
                        .inflate(R.layout.ios_dialog_list_item, parent, false)
                ) {}

            override fun getItemCount(): Int = entries.size

            override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
                val entryVal = values.getOrNull(position)?.toString() ?: return
                val label = entries[position].toString()
                val (iconRes, swatchColor, extraSub) = resolveOptionMeta(label, entryVal)
                styleOptionCard(
                    context = context,
                    holderView = holder.itemView,
                    selected = selected.contains(entryVal),
                    label = label,
                    subtext = extraSub,
                    iconRes = iconRes,
                    swatchColor = swatchColor
                )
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
        capRecyclerMaxHeight(context, rv)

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
        val dialog = createBottomSheetDialog(context, view)
        val isLight = isLightTheme(context)
        val density = context.resources.displayMetrics.density

        view.findViewById<TextView>(R.id.ios_dialog_title).text =
            pref.dialogTitle ?: pref.title
        val editText = view.findViewById<EditText>(R.id.ios_dialog_edittext)
        editText.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 14f * density
            setColor(if (isLight) 0xFFF5F5F8.toInt() else 0xFF232022.toInt())
            setStroke((1f * density).toInt().coerceAtLeast(1), if (isLight) 0x1A000000 else 0x26FFFFFF)
        }
        editText.setTextColor(if (isLight) 0xFF0F0F0F.toInt() else Color.WHITE)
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
