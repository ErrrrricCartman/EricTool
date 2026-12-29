package com.eric.tool.skip

import android.app.Activity
import android.content.Intent
import android.content.pm.ResolveInfo
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.ImageView
import android.widget.ListView
import android.widget.Switch
import android.widget.TextView
import com.eric.tool.R
import com.eric.tool.padForSystemBars
import java.text.Collator
import java.util.Locale
import kotlin.concurrent.thread

/** 选择哪些 App 不自动跳过广告。 */
class AppListActivity : Activity() {

    private class Item(val pkg: String, val label: String, val info: ResolveInfo)

    private lateinit var store: Store

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_app_list)
        findViewById<View>(R.id.root).padForSystemBars()
        store = Store(this)

        // 读取上百个 App 的名称比较慢，放到后台
        thread {
            val items = loadItems()
            runOnUiThread { if (!isDestroyed) bind(items) }
        }
    }

    private fun loadItems(): List<Item> {
        val excluded = store.excluded
        val byName = Collator.getInstance(Locale.CHINA)
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return packageManager.queryIntentActivities(launcher, 0)
            .distinctBy { it.activityInfo.packageName }
            .filter { it.activityInfo.packageName != packageName }
            .map { Item(it.activityInfo.packageName, it.loadLabel(packageManager).toString(), it) }
            .sortedWith { a, b ->
                val order = compareValues(a.pkg !in excluded, b.pkg !in excluded)
                if (order != 0) order else byName.compare(a.label, b.label)
            }
    }

    private fun bind(items: List<Item>) {
        val adapter = object : BaseAdapter() {
            override fun getCount() = items.size
            override fun getItem(position: Int) = items[position]
            override fun getItemId(position: Int) = position.toLong()
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val view = convertView ?: layoutInflater.inflate(R.layout.item_app, parent, false)
                val item = items[position]
                view.findViewById<TextView>(R.id.label).text = item.label
                view.findViewById<ImageView>(R.id.icon).setImageDrawable(item.info.loadIcon(packageManager))
                view.findViewById<Switch>(R.id.toggle).isChecked = item.pkg in store.excluded
                return view
            }
        }
        val list = findViewById<ListView>(R.id.list)
        list.adapter = adapter
        list.setOnItemClickListener { _, _, position, _ ->
            val pkg = items[position].pkg
            store.excluded = if (pkg in store.excluded) store.excluded - pkg else store.excluded + pkg
            adapter.notifyDataSetChanged()
        }
    }
}
