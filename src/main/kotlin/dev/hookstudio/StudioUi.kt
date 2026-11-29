package dev.hookstudio

import java.awt.*
import java.awt.event.FocusAdapter
import java.awt.event.FocusEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.geom.RoundRectangle2D
import javax.swing.*
import javax.swing.border.EmptyBorder
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener
import javax.swing.plaf.basic.*

private fun Graphics.smooth(): Graphics2D = (create() as Graphics2D).apply {
    setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
    setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
}

internal class StudioLabel(text: String, size: Int, tone: StudioColor, bold: Boolean) : JLabel(text) {
    var tone: StudioColor = tone
        set(value) { field = value; foreground = StudioTheme.color(value); repaint() }
    init {
        font = StudioTheme.body.deriveFont(if (bold) Font.BOLD else Font.PLAIN, size.toFloat())
        StudioTheme.bind(this) { foreground = StudioTheme.color(this.tone) }
    }
}

internal fun studioLabel(text: String, size: Int = 13, tone: StudioColor = StudioColor.INK, bold: Boolean = false) =
    StudioLabel(text, size, tone, bold)

internal fun studioPanel(layout: LayoutManager = BorderLayout()): JPanel = JPanel(layout).apply { isOpaque = false }

internal fun studioCopy(text: String, size: Int = 12): JTextArea = JTextArea(text).apply {
    isEditable = false
    isFocusable = false
    isOpaque = false
    lineWrap = true
    wrapStyleWord = true
    font = StudioTheme.body.deriveFont(size.toFloat())
    StudioTheme.bind(this) { foreground = StudioTheme.muted }
    border = EmptyBorder(0, 0, 0, 0)
}

internal class StudioRootPanel : JPanel(BorderLayout(0, 18)) {
    init { StudioTheme.bind(this) { background = StudioTheme.background } }
}

internal open class StudioSurface(layout: LayoutManager = BorderLayout(), private val fill: StudioColor = StudioColor.SURFACE) : JPanel(layout) {
    init {
        isOpaque = false
        border = EmptyBorder(18, 20, 18, 20)
        StudioTheme.bind(this) { background = StudioTheme.color(fill) }
    }

    override fun paintComponent(graphics: Graphics) {
        val g = graphics.smooth()
        g.color = StudioTheme.color(fill)
        g.fillRoundRect(0, 0, width, height, StudioTheme.radius * 2, StudioTheme.radius * 2)
        g.color = StudioTheme.line
        g.drawRoundRect(0, 0, width - 1, height - 1, StudioTheme.radius * 2, StudioTheme.radius * 2)
        g.dispose()
        super.paintComponent(graphics)
    }
}

internal open class StudioButton(text: String, private val primary: Boolean = false, compact: Boolean = false) : JButton(text) {
    init {
        setUI(object : BasicButtonUI() {
            override fun paintText(g: Graphics, component: JComponent, bounds: Rectangle, text: String) {
                g.color = if (!component.isEnabled) StudioTheme.muted else if (primary) StudioTheme.accentInk else StudioTheme.ink
                BasicGraphicsUtils.drawStringUnderlineCharAt(g, text, displayedMnemonicIndex, bounds.x, bounds.y + g.fontMetrics.ascent)
            }
        })
        isOpaque = false
        isContentAreaFilled = false
        isBorderPainted = false
        isFocusPainted = false
        StudioTheme.bind(this) { foreground = if (primary) StudioTheme.accentInk else StudioTheme.ink }
        font = StudioTheme.body.deriveFont(if (primary) Font.BOLD else Font.PLAIN, if (compact) 12f else 13f)
        border = if (compact) EmptyBorder(7, 12, 7, 12) else EmptyBorder(11, 16, 11, 16)
        cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
        addFocusListener(object : FocusAdapter() {
            override fun focusGained(e: FocusEvent) = repaint()
            override fun focusLost(e: FocusEvent) = repaint()
        })
    }

    override fun paintComponent(graphics: Graphics) {
        val g = graphics.smooth()
        g.color = when {
            !isEnabled -> StudioTheme.surface
            model.isPressed -> if (primary) StudioTheme.palette.accentPressed else StudioTheme.highlight
            model.isRollover -> if (primary) StudioTheme.palette.accentHover else StudioTheme.highlight
            primary -> StudioTheme.accent
            else -> StudioTheme.raised
        }
        g.fillRoundRect(0, 0, width, height, StudioTheme.radius * 2, StudioTheme.radius * 2)
        g.color = if (isFocusOwner) StudioTheme.accent else if (primary && isEnabled) StudioTheme.accent else StudioTheme.line
        g.stroke = BasicStroke(if (isFocusOwner) 2f else 1f)
        g.drawRoundRect(1, 1, width - 3, height - 3, StudioTheme.radius * 2, StudioTheme.radius * 2)
        g.dispose()
        super.paintComponent(graphics)
    }

    override fun createToolTip(): JToolTip = StudioToolTip().also { it.component = this }
}

internal class StudioTextField(private val hint: String, columns: Int = 20) : JTextField(columns) {
    init {
        setUI(BasicTextFieldUI())
        isOpaque = false
        StudioTheme.bind(this) {
            background = StudioTheme.input
            foreground = StudioTheme.ink
            caretColor = StudioTheme.accent
            selectionColor = StudioTheme.highlight
            selectedTextColor = StudioTheme.ink
            disabledTextColor = StudioTheme.muted
        }
        font = StudioTheme.body
        border = EmptyBorder(11, 12, 11, 12)
        minimumSize = Dimension(70, 40)
        addFocusListener(object : FocusAdapter() {
            override fun focusGained(e: FocusEvent) = repaint()
            override fun focusLost(e: FocusEvent) = repaint()
        })
        getAccessibleContext().accessibleDescription = hint
    }

    override fun paintComponent(graphics: Graphics) {
        val g = graphics.smooth()
        g.color = StudioTheme.input
        g.fillRoundRect(0, 0, width, height, StudioTheme.radius * 2, StudioTheme.radius * 2)
        g.color = if (isFocusOwner) StudioTheme.accent else StudioTheme.line
        g.stroke = BasicStroke(if (isFocusOwner) 1.5f else 1f)
        g.drawRoundRect(1, 1, width - 3, height - 3, StudioTheme.radius * 2, StudioTheme.radius * 2)
        if (text.isEmpty() && !isFocusOwner) {
            g.font = font
            g.color = StudioTheme.muted
            g.drawString(hint, insets.left, (height - g.fontMetrics.height) / 2 + g.fontMetrics.ascent)
        }
        g.dispose()
        super.paintComponent(graphics)
    }

    override fun createToolTip(): JToolTip = StudioToolTip().also { it.component = this }
}

internal class StudioStepButton(private val number: Int, title: String, private val detail: String) : JButton(title) {
    var state: String = "等待开始"
        set(value) { field = value; repaint() }
    var current: Boolean = false
        set(value) { field = value; repaint() }

    init {
        setUI(BasicButtonUI())
        isOpaque = false
        isContentAreaFilled = false
        isBorderPainted = false
        isFocusPainted = false
        font = StudioTheme.body
        preferredSize = Dimension(290, 86)
        minimumSize = Dimension(200, 86)
        cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
        addFocusListener(object : FocusAdapter() {
            override fun focusGained(e: FocusEvent) = repaint()
            override fun focusLost(e: FocusEvent) = repaint()
        })
    }

    override fun paintComponent(graphics: Graphics) {
        val g = graphics.smooth()
        g.color = if (isEnabled && (model.isRollover || model.isPressed)) StudioTheme.raised else StudioTheme.surface
        g.fillRoundRect(0, 0, width, height, StudioTheme.radius * 2, StudioTheme.radius * 2)
        g.color = if (isEnabled && (current || isFocusOwner)) StudioTheme.accent else StudioTheme.line
        g.drawRoundRect(1, 1, width - 3, height - 3, StudioTheme.radius * 2, StudioTheme.radius * 2)
        g.color = if (current && isEnabled) StudioTheme.accent else StudioTheme.raised
        g.fillRoundRect(16, 17, 30, 30, 18, 18)
        g.font = StudioTheme.body.deriveFont(Font.BOLD, 13f)
        g.color = if (current && isEnabled) StudioTheme.accentInk else StudioTheme.muted
        g.drawString(number.toString(), 31 - g.fontMetrics.stringWidth(number.toString()) / 2, 37)
        g.color = if (isEnabled) StudioTheme.ink else StudioTheme.muted
        g.font = StudioTheme.body.deriveFont(Font.BOLD, 14f)
        g.drawString(text, 58, 32)
        g.font = StudioTheme.small
        g.color = StudioTheme.muted
        g.drawString(detail, 58, 54)
        g.font = StudioTheme.body.deriveFont(10f)
        g.color = if (current && isEnabled) StudioTheme.accent else StudioTheme.muted
        g.drawString(state, 17, 72)
        g.dispose()
    }

    override fun createToolTip(): JToolTip = StudioToolTip().also { it.component = this }
}

internal class StudioBadge(text: String) : JLabel(text) {
    var tone: StudioColor = StudioColor.MUTED
        set(value) { field = value; foreground = StudioTheme.color(value); repaint() }
    init {
        font = StudioTheme.small
        StudioTheme.bind(this) { foreground = StudioTheme.color(tone) }
        border = EmptyBorder(7, 23, 7, 11)
    }
    override fun paintComponent(graphics: Graphics) {
        val g = graphics.smooth()
        g.color = StudioTheme.raised
        g.fillRoundRect(0, 0, width, height, StudioTheme.radius * 2, StudioTheme.radius * 2)
        g.color = StudioTheme.color(tone)
        g.fillOval(10, height / 2 - 3, 6, 6)
        g.dispose()
        super.paintComponent(graphics)
    }
}

internal class StudioConsole : JTextArea() {
    init {
        isEditable = false
        lineWrap = true
        wrapStyleWord = true
        StudioTheme.bind(this) {
            background = StudioTheme.input
            foreground = StudioTheme.ink
            caretColor = StudioTheme.accent
            selectionColor = StudioTheme.highlight
            selectedTextColor = StudioTheme.ink
            disabledTextColor = StudioTheme.muted
        }
        font = StudioTheme.mono
        border = EmptyBorder(14, 14, 14, 14)
        margin = Insets(0, 0, 0, 0)
    }
    override fun paintComponent(graphics: Graphics) {
        super.paintComponent(graphics)
        if (document.length == 0) {
            val g = graphics.smooth()
            g.font = StudioTheme.body.deriveFont(14f)
            g.color = StudioTheme.muted
            g.drawString("任务输出会显示在这里", 20, 34)
            g.font = StudioTheme.small
            g.drawString("连接手机并选择 App，或填写包名后读取 APK。", 20, 58)
            g.dispose()
        }
    }
}

internal class StudioForm(layout: LayoutManager) : JPanel(layout), Scrollable {
    init { isOpaque = false }
    override fun getPreferredScrollableViewportSize(): Dimension = preferredSize
    override fun getScrollableTracksViewportWidth() = true
    override fun getScrollableTracksViewportHeight() =
        (parent as? JViewport)?.let { preferredSize.height <= it.extentSize.height } ?: false
    override fun getScrollableUnitIncrement(visible: Rectangle, orientation: Int, direction: Int) = 18
    override fun getScrollableBlockIncrement(visible: Rectangle, orientation: Int, direction: Int) = (visible.height - 18).coerceAtLeast(18)
}

internal class StudioLogo(private val image: Image?) : JComponent() {
    init { preferredSize = Dimension(44, 44) }
    override fun paintComponent(graphics: Graphics) {
        val g = graphics.smooth()
        val size = minOf(width, height)
        val x = (width - size) / 2
        val y = (height - size) / 2
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
        if (image != null) g.drawImage(image, x, y, size, size, this) else {
            g.color = StudioTheme.accent
            g.fillRoundRect(x, y, size, size, StudioTheme.radius * 2, StudioTheme.radius * 2)
            g.color = StudioTheme.accentInk
            g.font = StudioTheme.heading
            g.drawString("H", x + (size - g.fontMetrics.stringWidth("H")) / 2, y + (size + g.fontMetrics.ascent - g.fontMetrics.descent) / 2)
        }
        g.dispose()
    }
}

internal fun studioScroll(component: Component, fill: StudioColor = StudioColor.INPUT): JScrollPane = object : JScrollPane(component) {
    override fun paint(graphics: Graphics) {
        val g = graphics.smooth()
        g.clip(RoundRectangle2D.Float(0f, 0f, width.toFloat(), height.toFloat(), StudioTheme.radius * 2f, StudioTheme.radius * 2f))
        super.paint(g)
        g.dispose()
    }
}.apply {
    isOpaque = false
    border = EmptyBorder(0, 0, 0, 0)
    StudioTheme.bind(this) {
        background = StudioTheme.color(fill)
        viewport.background = StudioTheme.color(fill)
        verticalScrollBar.background = StudioTheme.color(fill)
    }
    horizontalScrollBarPolicy = ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER
    verticalScrollBar.apply {
        unitIncrement = 18
        background = StudioTheme.color(fill)
        preferredSize = Dimension(9, 9)
        setUI(object : BasicScrollBarUI() {
            override fun createDecreaseButton(orientation: Int) = JButton().apply { preferredSize = Dimension(0, 0) }
            override fun createIncreaseButton(orientation: Int) = JButton().apply { preferredSize = Dimension(0, 0) }
            override fun paintTrack(g: Graphics, c: JComponent, bounds: Rectangle) {
                g.color = StudioTheme.color(fill)
                g.fillRect(bounds.x, bounds.y, bounds.width, bounds.height)
            }
            override fun paintThumb(graphics: Graphics, component: JComponent, bounds: Rectangle) {
                if (bounds.isEmpty || !component.isEnabled) return
                val g = graphics.smooth()
                g.color = if (isThumbRollover) StudioTheme.muted else StudioTheme.palette.scrollThumb
                g.fillRoundRect(bounds.x + 2, bounds.y, bounds.width - 4, bounds.height, 5, 5)
                g.dispose()
            }
        })
    }
}

internal class StudioToolTip : JToolTip() {
    init {
        setUI(BasicToolTipUI())
        isOpaque = false
        StudioTheme.bind(this) {
            foreground = StudioTheme.ink
            background = StudioTheme.raised
        }
        font = StudioTheme.small
        border = EmptyBorder(8, 11, 8, 11)
    }
    override fun paintComponent(graphics: Graphics) {
        val g = graphics.smooth()
        g.color = StudioTheme.raised
        g.fillRoundRect(0, 0, width, height, 16, 16)
        g.color = StudioTheme.line
        g.drawRoundRect(0, 0, width - 1, height - 1, 16, 16)
        g.dispose()
        super.paintComponent(graphics)
    }
}

internal class StudioPopupMenu : JPopupMenu() {
    init {
        setUI(BasicPopupMenuUI())
        isOpaque = false
        isLightWeightPopupEnabled = false
        background = Color(0, 0, 0, 0)
        border = EmptyBorder(7, 7, 7, 7)
        StudioTheme.bind(this) { repaint() }
    }
    override fun paintComponent(graphics: Graphics) {
        val g = graphics.smooth()
        g.color = StudioTheme.raised
        g.fillRoundRect(0, 0, width, height, StudioTheme.radius * 2, StudioTheme.radius * 2)
        g.color = StudioTheme.line
        g.drawRoundRect(0, 0, width - 1, height - 1, StudioTheme.radius * 2, StudioTheme.radius * 2)
        g.dispose()
    }
    override fun setVisible(visible: Boolean) {
        super.setVisible(visible)
        if (visible) {
            val window = SwingUtilities.getWindowAncestor(this)
            if (window is JWindow) {
                // A transparent popup host preserves real rounded corners outside the owner window.
                runCatching {
                    window.background = Color(0, 0, 0, 0)
                    window.rootPane.isOpaque = false
                    (window.contentPane as? JComponent)?.isOpaque = false
                }
            }
        }
    }
}

internal open class StudioMenuItem(text: String) : JMenuItem(text) {
    init {
        setUI(object : BasicMenuItemUI() {
            override fun installDefaults() {
                super.installDefaults()
                selectionForeground = StudioTheme.ink
                disabledForeground = StudioTheme.muted
            }
            override fun paintBackground(graphics: Graphics, item: JMenuItem, color: Color) {
                val g = graphics.smooth()
                g.color = StudioTheme.raised
                g.fillRect(0, 0, item.width, item.height)
                if (item.isEnabled && item.isArmed) {
                    g.color = StudioTheme.highlight
                    g.fillRoundRect(0, 0, item.width, item.height, 16, 16)
                }
                g.dispose()
            }
            override fun paintText(g: Graphics, item: JMenuItem, bounds: Rectangle, text: String) {
                g.color = if (item.isEnabled) StudioTheme.ink else StudioTheme.muted
                BasicGraphicsUtils.drawStringUnderlineCharAt(g, text, item.displayedMnemonicIndex, bounds.x, bounds.y + g.fontMetrics.ascent)
            }
        })
        StudioTheme.bind(this) {
            foreground = StudioTheme.ink
            background = StudioTheme.raised
        }
        font = StudioTheme.body
        border = EmptyBorder(10, 13, 10, 13)
    }
    override fun createToolTip(): JToolTip = StudioToolTip().also { it.component = this }
}

internal class StudioThemeButton : StudioButton("", compact = true) {
    init {
        val menu = StudioPopupMenu()
        StudioThemeMode.entries.forEach { mode ->
            menu.add(StudioMenuItem(mode.label).apply {
                icon = object : Icon {
                    override fun getIconWidth() = 16
                    override fun getIconHeight() = 16
                    override fun paintIcon(component: Component, graphics: Graphics, x: Int, y: Int) {
                        val g = graphics.smooth()
                        g.color = if (StudioTheme.mode == mode) StudioTheme.accent else StudioTheme.muted
                        g.stroke = BasicStroke(1.5f)
                        g.drawOval(x + 2, y + 2, 11, 11)
                        if (StudioTheme.mode == mode) g.fillOval(x + 5, y + 5, 6, 6)
                        g.dispose()
                    }
                }
                StudioTheme.bind(this) {
                    isSelected = StudioTheme.mode == mode
                    getAccessibleContext().accessibleDescription = mode.label + if (isSelected) "，当前选中" else ""
                }
                addActionListener { StudioTheme.selectMode(mode) }
            })
        }
        StudioTheme.bind(this) {
            text = StudioTheme.mode.label + " ▾"
            toolTipText = "外观：${StudioTheme.mode.label}" + if (StudioTheme.mode == StudioThemeMode.SYSTEM) {
                if (StudioTheme.isDark) "（当前为深色）" else "（当前为浅色）"
            } else ""
            getAccessibleContext().accessibleDescription = toolTipText
        }
        componentPopupMenu = menu
        addActionListener { menu.show(this, 0, height + 7) }
    }
}

internal fun studioSeparator(): JSeparator = object : JSeparator() {
    init { isOpaque = false; preferredSize = Dimension(0, 11) }
    override fun paintComponent(graphics: Graphics) {
        graphics.color = StudioTheme.line
        graphics.drawLine(6, height / 2, width - 7, height / 2)
    }
}

internal fun onTextChanged(field: JTextField, action: () -> Unit) {
    field.document.addDocumentListener(object : DocumentListener {
        override fun insertUpdate(e: DocumentEvent) = action()
        override fun removeUpdate(e: DocumentEvent) = action()
        override fun changedUpdate(e: DocumentEvent) = action()
    })
}

internal object StudioDialogs {
    private fun shell(owner: Window, title: String, subtitle: String): Pair<JDialog, JPanel> {
        val dialog = JDialog(owner, title, Dialog.ModalityType.APPLICATION_MODAL)
        dialog.defaultCloseOperation = WindowConstants.DISPOSE_ON_CLOSE
        val root = StudioRootPanel().apply {
            border = EmptyBorder(22, 24, 22, 24)
            val heading = studioPanel(BorderLayout(0, 8))
            heading.add(studioLabel(title, 20, bold = true), BorderLayout.NORTH)
            if (subtitle.isNotBlank()) heading.add(studioCopy(subtitle).apply { rows = 2 }, BorderLayout.CENTER)
            add(heading, BorderLayout.NORTH)
        }
        dialog.contentPane = root
        StudioTheme.bindWindow(dialog)
        dialog.rootPane.registerKeyboardAction({ dialog.dispose() }, KeyStroke.getKeyStroke("ESCAPE"), JComponent.WHEN_IN_FOCUSED_WINDOW)
        return dialog to root
    }

    private fun show(dialog: JDialog, width: Int, height: Int) {
        dialog.setSize(width, height)
        dialog.minimumSize = Dimension(width.coerceAtMost(440), height.coerceAtMost(340))
        dialog.setLocationRelativeTo(dialog.owner)
        dialog.isVisible = true
    }

    fun askText(owner: Window, title: String, description: String): String? {
        val (dialog, root) = shell(owner, title, description)
        val field = StudioTextField("App 名称或包名，例如：微信、tencent")
        root.add(field, BorderLayout.CENTER)
        val footer = studioPanel(FlowLayout(FlowLayout.RIGHT, 8, 0))
        var result: String? = null
        val confirm = StudioButton("搜索应用", primary = true).apply {
            addActionListener { result = field.text; dialog.dispose() }
        }
        footer.add(StudioButton("取消").apply { addActionListener { dialog.dispose() } })
        footer.add(confirm)
        root.add(footer, BorderLayout.SOUTH)
        dialog.rootPane.defaultButton = confirm
        SwingUtilities.invokeLater { field.requestFocusInWindow() }
        show(dialog, 550, 245)
        return result
    }

    fun chooseApp(owner: Window, choices: List<AppChoice>): AppChoice? {
        val dialog = JDialog(owner, "选择手机 App", Dialog.ModalityType.APPLICATION_MODAL)
        dialog.defaultCloseOperation = WindowConstants.DISPOSE_ON_CLOSE
        var result: AppChoice? = null
        val picker = StudioAppPicker(choices, onAccept = { result = it; dialog.dispose() }, onCancel = { dialog.dispose() })
        dialog.contentPane = picker
        dialog.rootPane.defaultButton = picker.confirmButton
        StudioTheme.bindWindow(dialog)
        dialog.rootPane.registerKeyboardAction({ dialog.dispose() }, KeyStroke.getKeyStroke("ESCAPE"), JComponent.WHEN_IN_FOCUSED_WINDOW)
        dialog.pack()
        val available = owner.graphicsConfiguration?.bounds ?: GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds
        val insets = owner.graphicsConfiguration?.let { Toolkit.getDefaultToolkit().getScreenInsets(it) } ?: Insets(0, 0, 0, 0)
        val usableWidth = (available.width - insets.left - insets.right - 32).coerceAtLeast(1)
        val usableHeight = (available.height - insets.top - insets.bottom - 32).coerceAtLeast(1)
        dialog.setSize(minOf(620, usableWidth), minOf(dialog.height, usableHeight))
        dialog.minimumSize = Dimension(minOf(540, usableWidth), minOf(400, usableHeight))
        dialog.setLocationRelativeTo(owner)
        SwingUtilities.invokeLater { picker.filterField.requestFocusInWindow() }
        dialog.isVisible = true
        return result
    }

    fun message(owner: Window, title: String, message: String) {
        val (dialog, root) = shell(owner, title, "")
        root.add(studioScroll(studioCopy(message, 13), StudioColor.BACKGROUND), BorderLayout.CENTER)
        val footer = studioPanel(FlowLayout(FlowLayout.RIGHT, 0, 0))
        val close = StudioButton("知道了", primary = true).apply { addActionListener { dialog.dispose() } }
        footer.add(close)
        root.add(footer, BorderLayout.SOUTH)
        dialog.rootPane.defaultButton = close
        show(dialog, 520, 280)
    }

    fun confirm(owner: Window, title: String, message: String): Boolean {
        val (dialog, root) = shell(owner, title, message)
        var result = false
        val footer = studioPanel(FlowLayout(FlowLayout.RIGHT, 8, 0))
        footer.add(StudioButton("稍后").apply { addActionListener { dialog.dispose() } })
        val accept = StudioButton("打开更新页面", primary = true).apply {
            addActionListener { result = true; dialog.dispose() }
        }
        footer.add(accept)
        root.add(footer, BorderLayout.SOUTH)
        dialog.rootPane.defaultButton = accept
        show(dialog, 540, 265)
        return result
    }
}
