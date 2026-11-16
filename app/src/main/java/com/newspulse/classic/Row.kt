package com.newspulse.classic

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.ImageView
import android.widget.TextView

data class Row(
    val id: String,
    val title: String,
    val sub: String = "",
    val extra: String = "",
    val icon: Int = R.drawable.ic_dot,
    val action: (() -> Unit)? = null
)

/** 传统 ListView + BaseAdapter，不引入 RecyclerView / ViewBinding。 */
class RowAdapter(private val ctx: Context, private var rows: List<Row>) : BaseAdapter() {

    fun update(list: List<Row>) {
        rows = list
        notifyDataSetChanged()
    }

    override fun getCount(): Int = rows.size
    override fun getItem(position: Int): Row = rows[position]
    override fun getItemId(position: Int): Long = position.toLong()

    override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
        val view = convertView
            ?: LayoutInflater.from(ctx).inflate(R.layout.item_row, parent, false)
        val row = rows[position]
        view.findViewById<ImageView>(R.id.row_icon).setImageResource(row.icon)
        view.findViewById<TextView>(R.id.row_title).text = row.title
        val sub = view.findViewById<TextView>(R.id.row_sub)
        sub.text = row.sub
        sub.visibility = if (row.sub.isEmpty()) View.GONE else View.VISIBLE
        view.findViewById<TextView>(R.id.row_extra).text = row.extra
        return view
    }
}
