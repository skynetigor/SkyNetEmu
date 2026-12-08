package com.skynetemu.app.session

import android.content.Context
import android.graphics.Color
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.TextView

/** The sidebar's spinner look: light text on the sidebar's dark panel. Moved out of XServerDisplayActivity as it was. */
object SidebarSpinners {
    @JvmStatic
    fun adapter(context: Context, items: Array<String>): ArrayAdapter<String> =
        object : ArrayAdapter<String>(context, android.R.layout.simple_spinner_item, items) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val view = super.getView(position, convertView, parent) as TextView
                view.setTextColor(Color.parseColor("#EEF7FF"))
                view.textSize = 14f
                view.setSingleLine(true)
                return view
            }

            override fun getDropDownView(position: Int, convertView: View?, parent: ViewGroup): View {
                val view = super.getDropDownView(position, convertView, parent) as TextView
                view.setTextColor(Color.parseColor("#EEF7FF"))
                view.setBackgroundColor(Color.parseColor("#0E2231"))
                view.textSize = 14f
                return view
            }
        }
}
