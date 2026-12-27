package io.github.meteefilm.gebira.plugin

import com.intellij.ui.components.JBScrollPane
import com.intellij.util.ui.JBUI
import javax.swing.*
import javax.swing.table.AbstractTableModel

class FieldGrid(
    private val fields: List<Field>,
    private val columns: List<String>,
    initial: Map<String, List<String>>,
    private val allowed: (Field, String) -> Boolean,
    private val changed: () -> Unit
) : AbstractTableModel() {
    private val selected = columns.associateWith { initial[it].orEmpty().toMutableList() }
    fun values(key: String) = selected[key].orEmpty().toList()
    override fun getRowCount() = fields.size
    override fun getColumnCount() = columns.size + 1
    override fun getColumnName(column: Int) = if (column == 0) "Property" else columns[column - 1]
    override fun getColumnClass(column: Int) = if (column == 0) String::class.java else Boolean::class.javaObjectType
    override fun getValueAt(row: Int, column: Int): Any {
        val name = fields[row].name
        return if (column == 0) name else name in selected.getValue(getColumnName(column))
    }
    override fun isCellEditable(row: Int, column: Int) =
        column > 0 && (allowed(fields[row], getColumnName(column)) || getValueAt(row, column) == true)

    override fun setValueAt(value: Any?, row: Int, column: Int) {
        if (!isCellEditable(row, column)) return
        val names = selected.getValue(getColumnName(column))
        val name = fields[row].name
        if (value == true) {
            if (name !in names) names.add(name)
        } else names.removeAll { it == name }
        fireTableRowsUpdated(row, row)
        changed()
    }

    fun pane(enabled: Boolean = true): JBScrollPane {
        val grid = object : JTable(this@FieldGrid) {
            override fun prepareRenderer(renderer: javax.swing.table.TableCellRenderer, row: Int, column: Int): java.awt.Component {
                val cell = super.prepareRenderer(renderer, row, column)
                cell.isEnabled = column == 0 || (isEnabled && isCellEditable(row, column))
                return cell
            }
        }.apply {
            isEnabled = enabled
            rowHeight = JBUI.scale(31)
            fillsViewportHeight = true
            tableHeader.reorderingAllowed = false
            putClientProperty("terminateEditOnFocusLost", true)
            for (i in 0 until columnCount) {
                val col = columnModel.getColumn(i)
                col.minWidth = JBUI.scale(if (i == 0) 150 else maxOf(38, 12 + col.headerValue.toString().length * 8))
                col.preferredWidth = col.minWidth
            }
            autoResizeMode = JTable.AUTO_RESIZE_ALL_COLUMNS
        }
        return JBScrollPane(grid)
    }
}
