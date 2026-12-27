package io.github.meteefilm.gebira.plugin

import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextArea
import com.intellij.util.ui.JBUI
import java.awt.BorderLayout
import javax.swing.*
import javax.swing.table.AbstractTableModel

class EntityDialog(private val ide: Project, private val source: Source) : DialogWrapper(ide) {
    private val sites = source.sites
    private val rules = sites.map { it.initial }.toMutableList()
    private val preview = JBTextArea().apply { isEditable = false; border = JBUI.Borders.empty(8) }
    private val status = JBLabel()
    private var edits = emptyList<TextEdit>()
    private val model = object : AbstractTableModel() {
        val labels = listOf("Property", "Type", "Required", "Exclude", "Soft delete", "D value")
        override fun getRowCount() = sites.size
        override fun getColumnCount() = labels.size
        override fun getColumnName(column: Int) = labels[column]
        override fun getColumnClass(column: Int) = if (column in 3..4) Boolean::class.javaObjectType else String::class.java
        override fun getValueAt(row: Int, column: Int): Any {
            val f = sites[row].field
            val rule = rules[row]
            return when (column) {
                0 -> f.name
                1 -> f.type.substringAfterLast('.')
                2 -> rule.required.ifEmpty { "None" }
                3 -> rule.excluded
                4 -> rule.soft != null
                else -> rule.soft.orEmpty()
            }
        }
        override fun isCellEditable(row: Int, column: Int): Boolean {
            val site = sites[row]
            val rule = rules[row]
            return !site.locked && when (column) {
                2 -> !rule.excluded
                3 -> !site.field.key && rule.required.isEmpty()
                4 -> site.softAllowed || rule.soft != null
                5 -> rule.soft != null
                else -> false
            }
        }
        override fun setValueAt(value: Any?, row: Int, column: Int) {
            if (!isCellEditable(row, column)) return
            val old = rules[row]
            rules[row] = when (column) {
                2 -> old.copy(required = value.toString().removePrefix("None"))
                3 -> old.copy(excluded = value == true)
                4 -> old.copy(soft = if (value == true) "" else null)
                else -> old.copy(soft = value.toString())
            }
            fireTableRowsUpdated(row, row)
            refresh()
        }
    }
    private val table = JTable(model).apply {
        rowHeight = JBUI.scale(34)
        tableHeader.reorderingAllowed = false
        putClientProperty("terminateEditOnFocusLost", true)
        columnModel.getColumn(2).cellEditor = DefaultCellEditor(JComboBox(arrayOf("None","Default","I","U","I + U")))
        listOf(150, 90, 105, 75, 95, 95).forEachIndexed { i, w -> columnModel.getColumn(i).preferredWidth = JBUI.scale(w) }
    }
    init {
        title = "Gebira · Configure Entity"
        setOKButtonText("Apply to Entity")
        init()
        refresh()
    }
    override fun createCenterPanel() = JPanel(BorderLayout(0, 12)).apply {
        preferredSize = JBUI.size(1390, 720)
        add(JBLabel("<html><b>${source.entity.name}</b> &nbsp; · &nbsp; Entity rules affect all services using this class.<br>" +
            "Required: Default includes inherited custom modes. I = insert, U = update. Exclude removes an update input, not read access.<br>" +
            "Soft delete assigns D value in mode D. Check existing service mappings before applying.</html>"), BorderLayout.NORTH)
        add(JSplitPane(JSplitPane.HORIZONTAL_SPLIT, JBScrollPane(table), JBScrollPane(preview)).apply {
            dividerLocation = JBUI.scale(685)
            resizeWeight = 0.5
        }, BorderLayout.CENTER)
        add(status, BorderLayout.SOUTH)
    }
    private fun refresh() {
        edits = emptyList()
        setOKActionEnabled(false)
        try {
            edits = sites.flatMapIndexed { i, site -> EntityRules.edits(site, rules[i]) }.sortedByDescending { it.start }
            preview.text = ConfigurationPatch.apply(source.snapshot, edits)
            preview.caretPosition = edits.minOfOrNull { it.start } ?: 0
            status.text = if (edits.isEmpty()) "No entity changes." else "Review ${edits.size} annotation edit(s) in ${source.file.name}."
            setErrorText(null)
            setOKActionEnabled(edits.isNotEmpty())
        } catch (e: IllegalArgumentException) {
            preview.text = ""
            status.text = "Review the entity rules."
            setErrorText(e.message)
        }
    }
    override fun doOKAction() {
        if (table.isEditing && !table.cellEditor.stopCellEditing()) return
        if (edits.isEmpty()) return
        val doc = FileDocumentManager.getInstance().getDocument(source.file)
        if (doc == null || !doc.isWritable || doc.text != source.snapshot) {
            setErrorText("Entity changed or read only. Reopen Gebira.")
            return
        }
        WriteCommandAction.runWriteCommandAction(ide) {
            for (edit in edits) doc.replaceString(edit.start, edit.end, edit.replacement)
        }
        super.doOKAction()
    }
}
