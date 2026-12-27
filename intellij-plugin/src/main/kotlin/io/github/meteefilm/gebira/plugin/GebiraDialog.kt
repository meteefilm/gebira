package io.github.meteefilm.gebira.plugin

import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextArea
import com.intellij.ui.components.JBTextField
import com.intellij.util.ui.JBUI
import java.awt.*
import javax.swing.*
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener

class GebiraDialog(private val ide: Project, private val source: Source) : DialogWrapper(ide) {
    private val entity = source.entity
    private val schema = source.schema
    private val existing = source.existing
    private val initial = existing?.initial ?: Options(
        if ("CRUD" in schema.operations.values) listOf("CRUD") else listOf("FIND", "LIST", "UPDATE").filter { it in schema.operations.values },
        listOf("I", "U").filter { it in schema.modes.values }, "", entity.fields.filter { it.writable && !it.audit && !it.sensitive }.map { it.name }, emptyList(), emptyList(), "",
        mapOf("eq" to entity.fields.filter { it.key }.map { it.name }), "", false
    )
    private val operations = schema.operations.values.map { name ->
        JCheckBox(name, name in initial.operations).apply { if (name == "CHILDREN" && existing == null) isEnabled = false }
    }
    private val modes = schema.modes.values.map { JCheckBox(it, it in initial.modes) }
    private val dao = JCheckBox("Also create a DAO extension", initial.dao)
    private val name = JBTextField(initial.name)

    private val inputs = JBTextField(initial.inputs.joinToString(", "))
    private val writeOnly = JBTextField(initial.writeOnly.joinToString(", "))
    private val queries = JBTextField(initial.queries)
    private val hasExclude = existing?.service?.attributes?.any { it.key == "exclude" } == true
    private val writable = FieldGrid(entity.fields, listOf("Writable"), mapOf("Writable" to initial.writable),
        { field, _ -> field.writable && !field.audit && !field.sensitive }, ::refresh)
    private val filterKeys = schema.list.defaults.keys.filter { it in listFilters }
    private val filters = FieldGrid(entity.fields, filterKeys, initial.filters,
        { field, key -> !field.sensitive && (key != "like" || field.string) }, ::refresh)
    private val order = JComboBox((listOf("", initial.orderBy) + entity.fields.filterNot { it.sensitive }.map { it.name })
        .distinct().toTypedArray()).apply { selectedItem = initial.orderBy }
    private val preview = JTabbedPane()
    private val status = JBLabel()
    private var plan = emptyMap<String, String>()
    private var edits = emptyList<TextEdit>()

    init {
        title = if (existing == null) "Gebira · Generate Service" else "Gebira · Configure Service"
        setOKButtonText(if (existing == null) "Generate" else "Apply Changes")
        init()
        val textFields = listOf(name, inputs, writeOnly, queries)
        val change = object : DocumentListener {
            override fun insertUpdate(e: DocumentEvent?) = refresh()
            override fun removeUpdate(e: DocumentEvent?) = refresh()
            override fun changedUpdate(e: DocumentEvent?) = refresh()
        }
        textFields.forEach { it.document.addDocumentListener(change) }
        operations.forEach { box ->
            box.addActionListener {
                if (box.isSelected) {
                    if (box.text == "CRUD") operations.filter { it != box }.forEach { it.isSelected = false }
                    else operations.find { it.text == "CRUD" }?.isSelected = false
                }
                refresh()
            }
        }
        modes.forEach { box ->
            box.addActionListener {
                if (box.isSelected) {
                    if (box.text == "ALL") modes.filter { it != box }.forEach { it.isSelected = false }
                    else modes.find { it.text == "ALL" }?.isSelected = false
                }
                refresh()
            }
        }
        order.addActionListener { refresh() }
        dao.addActionListener { refresh() }
        refresh()
    }

    private fun caption(text: String) = JBLabel(text).apply { foreground = UIManager.getColor("Label.disabledForeground") }
    private fun row(vararg items: Component) = JPanel(FlowLayout(FlowLayout.LEFT, 5, 2)).also { p ->
        items.forEach { p.add(it) }
    }
    private fun form(rows: List<Pair<String, JComponent>>, footer: JComponent? = null): JComponent {
        val panel = JPanel(GridBagLayout()).apply { border = JBUI.Borders.empty(12) }
        fun add(label: String, component: JComponent, line: Int) {
            val labelComponent = JBLabel(label).apply { labelFor = component }
            panel.add(labelComponent, GridBagConstraints().apply {
                gridx = 0; gridy = line; anchor = GridBagConstraints.NORTHWEST; insets = JBUI.insets(6,0,6,10)
            })
            panel.add(component, GridBagConstraints().apply {
                gridx = 1; gridy = line; weightx = 1.0; fill = GridBagConstraints.HORIZONTAL; anchor = GridBagConstraints.NORTHWEST
                insets = JBUI.insets(3,0,3,0)
            })
        }
        rows.forEachIndexed { i, (label, component) -> add(label, component, i) }
        if (footer != null) panel.add(footer, GridBagConstraints().apply {
            gridx = 0; gridy = rows.size; gridwidth = 2; weightx = 1.0; fill = GridBagConstraints.HORIZONTAL
        })
        panel.add(JPanel(), GridBagConstraints().apply { gridx = 0; gridy = rows.size + 1; weighty = 1.0 })
        return JBScrollPane(panel)
    }

    override fun createCenterPanel(): JComponent {
        val header = JPanel().apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            border = JBUI.Borders.empty(4,0,10,0)
            add(JBLabel(entity.name).apply { font = font.deriveFont(Font.BOLD, font.size2D + 5) })
            add(caption("${entity.pkg}   ·   ${entity.table}"))
        }
        val settings = JTabbedPane()
        val service = mutableListOf<Pair<String,JComponent>>(
            "Operations" to row(*operations.toTypedArray()),
            "Update modes" to row(*modes.toTypedArray()),
            "API name" to name,
            "Writable" to writable.pane(!hasExclude).apply { preferredSize = JBUI.size(430, 228) },
            "Extra inputs" to inputs,
            "Write-only" to writeOnly,
            "Queries class" to queries
        )
        if (existing == null) service.add("DAO" to dao)
        val hint = if (hasExclude) "Writable is derived from exclude. Edit exclude in the service to change it."
            else "Separate extra inputs and write-only names with commas."
        settings.addTab("Service", form(service, JBLabel("<html>$hint<br>Blank API name uses the library default.</html>")))
        settings.addTab("List filters", JPanel(BorderLayout(0, 10)).apply {
            border = JBUI.Borders.empty(12)
            add(JBLabel("Select one or more filters per property. LIKE requires a String."), BorderLayout.NORTH)
            add(filters.pane(), BorderLayout.CENTER)
            add(JPanel(BorderLayout(10, 0)).apply {
                add(JBLabel("Order by"), BorderLayout.WEST)
                add(order, BorderLayout.CENTER)
            }, BorderLayout.SOUTH)
        })
        val fields = entity.fields.map { field ->
            arrayOf(field.name, field.type.substringAfterLast('.'), if (field.key) "Primary key" else if (field.writable && !field.audit && !field.sensitive) "Writable" else "Read only")
        }.toTypedArray()
        val table = JTable(object : javax.swing.table.DefaultTableModel(fields, arrayOf("Property", "Type", "Access")) {
            override fun isCellEditable(row: Int, column: Int) = false
        }).apply { autoCreateRowSorter = true; fillsViewportHeight = true }
        settings.addTab("Fields", JBScrollPane(table))
        val split = JSplitPane(JSplitPane.HORIZONTAL_SPLIT, settings, preview).apply {
            settings.minimumSize = JBUI.size(630, 300)
            settings.preferredSize = JBUI.size(655, 640)
            preview.minimumSize = JBUI.size(240, 300)
            dividerLocation = JBUI.scale(655)
            resizeWeight = 0.5; isContinuousLayout = true; border = JBUI.Borders.empty()
        }
        return JPanel(BorderLayout(0,8)).apply {
            preferredSize = JBUI.size(1390, 755)
            add(header, BorderLayout.NORTH)
            add(split, BorderLayout.CENTER)
            add(status, BorderLayout.SOUTH)
        }
    }

    private fun values(field: JBTextField) = field.text.split(',').map { it.trim() }.filter { it.isNotEmpty() }
    private fun options() = Options(operations.filter { it.isSelected }.map { it.text }, modes.filter { it.isSelected }.map { it.text },
        name.text.trim(), writable.values("Writable"), values(inputs), values(writeOnly), queries.text.trim(),
        filterKeys.associateWith { filters.values(it) }, order.selectedItem.toString(), dao.isSelected)

    private fun previewText(label: String, text: String) {
        preview.addTab(label, JBScrollPane(JBTextArea(text).apply {
            isEditable = false; font = Font(Font.MONOSPACED, Font.PLAIN, font.size)
            caretPosition = 0; border = JBUI.Borders.empty(8)
        }))
    }

    private fun refresh() {
        val target = options()
        modes.forEach { it.isEnabled = target.update }
        val index = preview.selectedIndex
        preview.removeAll()
        plan = emptyMap()
        edits = emptyList()
        setOKActionEnabled(false)
        try {
            require(!source.readOnlyAssembly || !target.update) { "Children and extra mappings require read-only operations." }
            Generator.validate(entity, target, schema, existing != null)
            if (existing == null) {
                val files = Generator.render(entity, target, schema)
                OutputFiles.targets(source.root, files)
                files.forEach { (path, text) -> previewText(path.substringAfterLast('/'), text) }
                plan = files
                status.text = "Creates ${files.size} source file(s). The Maven processor generates the base classes."
                setOKActionEnabled(true)
            } else {
                edits = ConfigurationPatch.edits(existing, target, schema)
                previewText(source.file.name, ConfigurationPatch.apply(existing.original, edits))
                status.text = if (edits.isEmpty()) "No configuration changes." else "${edits.size} annotation edit(s). Review before applying."
                setOKActionEnabled(edits.isNotEmpty())
            }
            setErrorText(null)
        } catch (ex: Exception) {
            status.text = "Review the configuration."
            setErrorText(ex.message ?: "Invalid configuration.")
        }
        val description = listOf(schema.service, schema.list).joinToString("\n\n") { a ->
            a.name + "\n" + a.defaults.entries.joinToString("\n") { (key, value) ->
                "$key = " + (value?.joinToString(", ", "[", "]") ?: "(required)")
            }
        }
        previewText("Annotation schema", description)
        if (index in 0 until preview.tabCount) preview.selectedIndex = index
    }

    override fun doOKAction() {
        val document = FileDocumentManager.getInstance().getDocument(source.file)
        if (document == null || document.text != source.snapshot) {
            setErrorText("Source changed. Reopen Gebira to review the latest version.")
            return
        }
        val config = options()
        if (config.permanentDeletion &&
            (existing == null || !initial.permanentDeletion || config.modes != initial.modes) &&
            Messages.showYesNoDialog(ide, "Enable permanent deletion mode for ${entity.name}?", "Gebira", Messages.getWarningIcon()) != Messages.YES) return
        try {
            if (existing == null) {
                if (plan.isEmpty()) return
                OutputFiles.create(source.root, plan)
                LocalFileSystem.getInstance().refreshIoFiles(plan.keys.map { source.root.resolve(it).toFile() }, true, false, null)
            } else {
                if (edits.isEmpty()) return
                WriteCommandAction.runWriteCommandAction(ide) {
                    require(document.text == existing.original) { "Service changed. Reopen Gebira." }
                    for (edit in edits) document.replaceString(edit.start, edit.end, edit.replacement)
                }
            }
            super.doOKAction()
        } catch (ex: Exception) {
            setErrorText(ex.message ?: "Could not apply configuration.")
        }
    }
}
