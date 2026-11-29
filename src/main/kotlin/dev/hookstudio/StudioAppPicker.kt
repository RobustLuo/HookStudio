package dev.hookstudio

import java.awt.*
import java.awt.event.*
import java.awt.geom.Path2D
import javax.swing.*
import javax.swing.border.EmptyBorder
import javax.swing.plaf.basic.BasicListUI
import javax.swing.plaf.basic.BasicTextFieldUI

/** A compact application picker; the initial result count determines the window height. */
internal class StudioAppPicker(
    private val choices: List<AppChoice>,
    onAccept: (AppChoice) -> Unit,
    onCancel: () -> Unit
) : JPanel(BorderLayout(0, 20)) {
    private val model = DefaultListModel<AppChoice>()
    private val cards = CardLayout()
    private val results = studioPanel(cards)
    private val count = studioLabel("", 12, StudioColor.MUTED)
    private val search = AppPickerSearch()
    private val renderer = AppChoiceRenderer()
    val appList = JList(model)
    val filterField: JTextField get() = search.field
    val clearButton: JButton get() = search.clear
    val confirmButton = StudioButton("读取 APK", primary = true)
    val cancelButton = StudioButton("取消")

    init {
        name = "appPicker"
        border = EmptyBorder(24, 24, 22, 24)
        StudioTheme.bind(this) { background = StudioTheme.background }
        add(studioPanel(BorderLayout(0, 7)).apply {
            add(studioLabel("选择手机 App", 22, bold = true), BorderLayout.NORTH)
            add(studioLabel("选择一个应用，自动读取并校验 APK。", 12, StudioColor.MUTED), BorderLayout.SOUTH)
        }, BorderLayout.NORTH)
        appList.apply {
            name = "appPickerList"
            setUI(BasicListUI())
            selectionMode = ListSelectionModel.SINGLE_SELECTION
            fixedCellHeight = 80
            visibleRowCount = choices.size.coerceIn(1, 6)
            border = EmptyBorder(0, 0, 0, 0)
            cellRenderer = renderer
            getAccessibleContext().accessibleName = "手机应用列表"
            StudioTheme.bind(this) {
                background = StudioTheme.background
                foreground = StudioTheme.ink
                selectionBackground = StudioTheme.highlight
                selectionForeground = StudioTheme.ink
            }
            addListSelectionListener { confirmButton.isEnabled = selectedValue != null }
            addMouseMotionListener(object : MouseMotionAdapter() {
                override fun mouseMoved(e: MouseEvent) { setHoveredRow(rowAt(e.point)) }
            })
            addMouseListener(object : MouseAdapter() {
                override fun mouseExited(e: MouseEvent) { setHoveredRow(-1) }
                override fun mouseClicked(e: MouseEvent) {
                    if (SwingUtilities.isLeftMouseButton(e) && e.clickCount == 2 && rowAt(e.point) >= 0) confirmButton.doClick()
                }
            })
            inputMap.put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), "readApp")
            actionMap.put("readApp", object : AbstractAction() {
                override fun actionPerformed(e: ActionEvent) { confirmButton.doClick() }
            })
        }
        val scroll = studioScroll(appList, StudioColor.BACKGROUND).apply {
            name = "appPickerScroll"
            preferredSize = Dimension(560, appList.visibleRowCount * appList.fixedCellHeight)
            minimumSize = Dimension(0, 80)
            verticalScrollBar.unitIncrement = appList.fixedCellHeight
        }
        results.add(scroll, "list")
        results.add(emptyState(), "empty")
        val body = studioPanel(BorderLayout(0, 16))
        body.add(search, BorderLayout.NORTH)
        val listArea = studioPanel(BorderLayout(0, 10))
        listArea.add(studioPanel(BorderLayout()).apply {
            add(studioLabel("应用列表", 12, bold = true), BorderLayout.WEST)
            add(count, BorderLayout.EAST)
        }, BorderLayout.NORTH)
        listArea.add(results, BorderLayout.CENTER)
        body.add(listArea, BorderLayout.CENTER)
        add(body, BorderLayout.CENTER)

        confirmButton.name = "appPickerConfirm"
        confirmButton.addActionListener { appList.selectedValue?.let(onAccept) }
        cancelButton.addActionListener { onCancel() }
        add(object : JPanel(BorderLayout(12, 0)) {
            override fun paintComponent(g: Graphics) {
                super.paintComponent(g)
                g.color = StudioTheme.line
                g.drawLine(0, 0, width, 0)
            }
        }.apply {
            isOpaque = false
            border = EmptyBorder(16, 0, 0, 0)
            add(studioLabel("双击应用可直接读取", 12, StudioColor.MUTED), BorderLayout.CENTER)
            add(studioPanel(FlowLayout(FlowLayout.RIGHT, 8, 0)).apply {
                add(cancelButton)
                add(confirmButton)
            }, BorderLayout.EAST)
        }, BorderLayout.SOUTH)
        filterField.addActionListener { confirmButton.doClick() }
        filterField.inputMap.put(KeyStroke.getKeyStroke(KeyEvent.VK_DOWN, 0), "focusAppList")
        filterField.actionMap.put("focusAppList", object : AbstractAction() {
            override fun actionPerformed(e: ActionEvent) {
                if (!model.isEmpty) {
                    if (appList.selectedIndex < 0) appList.selectedIndex = 0
                    appList.requestFocusInWindow()
                    appList.ensureIndexIsVisible(appList.selectedIndex)
                }
            }
        })
        onTextChanged(filterField, ::filterChoices)
        filterChoices()
    }

    private fun emptyState() = studioPanel(GridBagLayout()).apply {
        name = "appPickerEmpty"
        add(studioPanel(BorderLayout(0, 8)).apply {
            add(studioLabel("没有匹配的应用", 14, bold = true).apply {
                horizontalAlignment = SwingConstants.CENTER
            }, BorderLayout.NORTH)
            add(studioLabel("换个名称或包名试试，或清除搜索。", 12, StudioColor.MUTED), BorderLayout.SOUTH)
        })
    }

    private fun filterChoices() {
        val previous = appList.selectedValue?.packageName
        val query = filterField.text.trim()
        val filtered = choices.filter { it.label.contains(query, true) || it.packageName.contains(query, true) }
        model.clear()
        filtered.forEach(model::addElement)
        setHoveredRow(-1)
        if (filtered.isNotEmpty()) {
            appList.selectedIndex = filtered.indexOfFirst { it.packageName == previous }.coerceAtLeast(0)
            appList.ensureIndexIsVisible(appList.selectedIndex)
        }
        confirmButton.isEnabled = appList.selectedValue != null
        count.text = if (query.isEmpty()) "${filtered.size} 个应用" else "${filtered.size} / ${choices.size} 个应用"
        cards.show(results, if (filtered.isEmpty()) "empty" else "list")
    }

    private fun rowAt(point: Point): Int = appList.locationToIndex(point).takeIf {
        it >= 0 && appList.getCellBounds(it, it)?.contains(point) == true
    } ?: -1

    private fun setHoveredRow(index: Int) {
        if (renderer.hoveredIndex != index) {
            renderer.hoveredIndex = index
            appList.repaint()
        }
    }
}

private class AppPickerSearch : JPanel(BorderLayout(0, 0)) {
    val field = object : JTextField(20) {
        override fun paintComponent(graphics: Graphics) {
            super.paintComponent(graphics)
            if (text.isEmpty()) {
                val g = pickerGraphics(graphics)
                g.font = font
                g.color = StudioTheme.muted
                g.drawString("搜索应用名称或包名", insets.left, (height - g.fontMetrics.height) / 2 + g.fontMetrics.ascent)
                g.dispose()
            }
        }
    }
    val clear = StudioButton("", compact = true).apply {
        icon = PickerGlyph(close = true)
        preferredSize = Dimension(30, 30)
        border = EmptyBorder(7, 7, 7, 7)
        toolTipText = "清除搜索"
        getAccessibleContext().accessibleName = "清除搜索"
        isVisible = false
        addActionListener { field.text = ""; field.requestFocusInWindow() }
    }

    init {
        isOpaque = false
        border = EmptyBorder(0, 12, 0, 8)
        preferredSize = Dimension(560, 44)
        field.apply {
            setUI(BasicTextFieldUI())
            name = "appPickerFilter"
            isOpaque = false
            font = StudioTheme.body
            border = EmptyBorder(10, 10, 10, 4)
            getAccessibleContext().accessibleName = "筛选应用名称或包名"
            StudioTheme.bind(this) {
                foreground = StudioTheme.ink
                caretColor = StudioTheme.accent
                selectionColor = StudioTheme.highlight
                selectedTextColor = StudioTheme.ink
            }
            addFocusListener(object : FocusAdapter() {
                override fun focusGained(e: FocusEvent) { this@AppPickerSearch.repaint() }
                override fun focusLost(e: FocusEvent) { this@AppPickerSearch.repaint() }
            })
        }
        add(JLabel(PickerGlyph()), BorderLayout.WEST)
        add(field, BorderLayout.CENTER)
        add(studioPanel(GridBagLayout()).apply { preferredSize = Dimension(34, 44); add(clear) }, BorderLayout.EAST)
        onTextChanged(field) { clear.isVisible = field.text.isNotEmpty() }
        StudioTheme.bind(this) { repaint() }
    }

    override fun paintComponent(graphics: Graphics) {
        val g = pickerGraphics(graphics)
        g.color = StudioTheme.input
        g.fillRoundRect(0, 0, width, height, StudioTheme.radius * 2, StudioTheme.radius * 2)
        g.color = if (field.isFocusOwner) StudioTheme.accent else StudioTheme.line
        g.stroke = BasicStroke(if (field.isFocusOwner) 1.5f else 1f)
        g.drawRoundRect(1, 1, width - 3, height - 3, StudioTheme.radius * 2, StudioTheme.radius * 2)
        g.dispose()
        super.paintComponent(graphics)
    }
}

private class PickerGlyph(private val close: Boolean = false) : Icon {
    override fun getIconWidth() = 16
    override fun getIconHeight() = 16
    override fun paintIcon(component: Component, graphics: Graphics, x: Int, y: Int) {
        val g = pickerGraphics(graphics)
        g.translate(x, y)
        g.color = StudioTheme.muted
        g.stroke = BasicStroke(1.6f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
        if (close) {
            g.drawLine(5, 5, 11, 11)
            g.drawLine(11, 5, 5, 11)
        } else {
            g.drawOval(2, 2, 9, 9)
            g.drawLine(10, 10, 14, 14)
        }
        g.dispose()
    }
}

/** Reused for every row instead of allocating a theme-bound component tree on every repaint. */
private class AppChoiceRenderer : JPanel(BorderLayout(14, 0)), ListCellRenderer<AppChoice> {
    var hoveredIndex = -1
    private var selected = false
    private var hovered = false
    private var focused = false
    private val title = studioLabel("", 14, bold = true)
    private val packageName = studioLabel("", 12, StudioColor.MUTED)
    private val avatar = AppMonogram()
    private val selection = object : JComponent() {
        init { preferredSize = Dimension(24, 24) }
        override fun paintComponent(graphics: Graphics) {
            val g = pickerGraphics(graphics)
            val y = (height - 20) / 2
            g.stroke = BasicStroke(1.5f)
            g.color = if (selected) StudioTheme.accent else StudioTheme.line
            if (selected) {
                g.fillOval(2, y, 20, 20)
                g.color = StudioTheme.accentInk
                g.stroke = BasicStroke(1.8f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
                g.draw(Path2D.Float().apply { moveTo(8.0, y + 10.0); lineTo(11.0, y + 13.0); lineTo(16.0, y + 7.0) })
            } else g.drawOval(2, y, 20, 20)
            g.dispose()
        }
    }

    init {
        isOpaque = false
        border = EmptyBorder(12, 16, 20, 16)
        title.putClientProperty("html.disable", true)
        packageName.putClientProperty("html.disable", true)
        add(avatar, BorderLayout.WEST)
        add(studioPanel(GridLayout(2, 1, 0, 3)).apply { add(title); add(packageName) }, BorderLayout.CENTER)
        add(selection, BorderLayout.EAST)
    }

    override fun getListCellRendererComponent(list: JList<out AppChoice>, value: AppChoice, index: Int, isSelected: Boolean, cellHasFocus: Boolean): Component {
        selected = isSelected
        hovered = index == hoveredIndex
        focused = cellHasFocus
        title.text = value.label
        packageName.text = value.packageName
        avatar.text = value.label.trim().ifEmpty { value.packageName }.let { it.substring(0, it.offsetByCodePoints(0, 1)) }
        avatar.selected = selected
        getAccessibleContext().accessibleName = "${value.label}，${value.packageName}"
        return this
    }

    override fun paintComponent(graphics: Graphics) {
        val g = pickerGraphics(graphics)
        g.color = when {
            selected -> blend(StudioTheme.surface, StudioTheme.highlight, 0.55f)
            hovered -> StudioTheme.raised
            else -> StudioTheme.surface
        }
        g.fillRoundRect(1, 1, width - 3, height - 10, StudioTheme.radius * 2, StudioTheme.radius * 2)
        if (selected || focused) {
            g.color = if (focused) StudioTheme.accent else blend(StudioTheme.line, StudioTheme.accent, 0.5f)
            g.stroke = BasicStroke(if (focused) 1.6f else 1f)
            g.drawRoundRect(1, 1, width - 3, height - 10, StudioTheme.radius * 2, StudioTheme.radius * 2)
        }
        g.dispose()
        super.paintComponent(graphics)
    }
}

private class AppMonogram : JComponent() {
    var text = ""
    var selected = false
    init { preferredSize = Dimension(40, 40) }
    override fun paintComponent(graphics: Graphics) {
        val g = pickerGraphics(graphics)
        val y = (height - 40) / 2
        g.color = if (selected) StudioTheme.accent else StudioTheme.raised
        g.fillRoundRect(0, y, 40, 40, 22, 22)
        g.color = if (selected) StudioTheme.accentInk else StudioTheme.muted
        g.font = StudioTheme.body.deriveFont(Font.BOLD, 18f)
        g.drawString(text, (40 - g.fontMetrics.stringWidth(text)) / 2, y + (40 - g.fontMetrics.height) / 2 + g.fontMetrics.ascent)
        g.dispose()
    }
}

private fun pickerGraphics(graphics: Graphics) = (graphics.create() as Graphics2D).apply {
    setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
    setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
}

private fun blend(base: Color, tint: Color, amount: Float) = Color(
    (base.red + (tint.red - base.red) * amount).toInt(),
    (base.green + (tint.green - base.green) * amount).toInt(),
    (base.blue + (tint.blue - base.blue) * amount).toInt()
)
