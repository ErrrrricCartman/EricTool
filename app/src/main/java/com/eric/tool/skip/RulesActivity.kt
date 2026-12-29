package com.eric.tool.skip

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import com.eric.tool.R
import com.eric.tool.padForSystemBars

/** 自动点击规则：增删改，每条有自己的文字、监测时长和范围 */
class RulesActivity : Activity() {

    private lateinit var store: Store

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_rules)
        findViewById<View>(R.id.root).padForSystemBars()
        store = Store(this)
        findViewById<View>(R.id.addRule).setOnClickListener { edit(null) }
        render()
    }

    private fun render() {
        val container = findViewById<LinearLayout>(R.id.rules)
        container.removeAllViews()
        val rules = store.rules
        findViewById<View>(R.id.rulesEmpty).visibility = if (rules.isEmpty()) View.VISIBLE else View.GONE
        rules.forEachIndexed { index, rule ->
            if (index > 0) {
                container.addView(View(this, null, 0, R.style.Divider), LinearLayout.LayoutParams.MATCH_PARENT, 2)
            }
            val row = layoutInflater.inflate(R.layout.item_rule, container, false)
            row.findViewById<TextView>(R.id.ruleText).text = rule.text
            row.findViewById<TextView>(R.id.ruleDetail).text = getString(
                R.string.rule_detail, rule.seconds, getString(if (rule.anyApp) R.string.rule_scope_any else R.string.rule_scope_mini),
            )
            row.findViewById<Switch>(R.id.ruleSwitch).apply {
                isChecked = rule.enabled
                setOnCheckedChangeListener { _, on -> replace(rule.copy(enabled = on)) }
            }
            row.setOnClickListener { edit(store.rules.firstOrNull { it.id == rule.id }) }
            container.addView(row)
        }
    }

    private fun replace(rule: ClickRule) {
        val rules = store.rules
        store.rules = if (rules.any { it.id == rule.id }) rules.map { if (it.id == rule.id) rule else it } else rules + rule
    }

    private fun edit(rule: ClickRule?) {
        val pad = (20 * resources.displayMetrics.density).toInt()
        val text = EditText(this).apply {
            setHint(R.string.rule_text_hint)
            setSingleLine()
            setText(rule?.text)
        }
        val seconds = EditText(this).apply {
            setHint(R.string.rule_seconds_hint)
            inputType = InputType.TYPE_CLASS_NUMBER
            setText((rule?.seconds ?: 60).toString())
        }
        val any = CheckBox(this).apply {
            setText(R.string.rule_any)
            isChecked = rule?.anyApp == true
        }
        val label = TextView(this, null, 0, R.style.Hint).apply { setText(R.string.rule_seconds_label) }
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, 0)
            listOf(text, label, seconds, any).forEach { addView(it) }
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle(if (rule == null) R.string.rule_add else R.string.rule_edit)
            .setView(form)
            .setPositiveButton(R.string.rule_save, null)
            .setNegativeButton(android.R.string.cancel, null)
            .apply {
                if (rule != null) setNeutralButton(R.string.rule_delete) { _, _ ->
                    store.rules = store.rules.filter { it.id != rule.id }
                    render()
                }
            }
            .show()
        // 自己处理点击，填错时对话框不关
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val t = text.text.toString().trim()
            val n = seconds.text.toString().toIntOrNull() ?: 0
            if (t.isEmpty() || n !in ClickRule.MIN_SECONDS..ClickRule.MAX_SECONDS) {
                Toast.makeText(
                    this, getString(R.string.rule_invalid, ClickRule.MIN_SECONDS, ClickRule.MAX_SECONDS), Toast.LENGTH_SHORT,
                ).show()
                return@setOnClickListener
            }
            replace(ClickRule(rule?.id ?: System.currentTimeMillis(), t, n, any.isChecked, rule?.enabled ?: true))
            dialog.dismiss()
            render()
        }
    }
}
