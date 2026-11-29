package dev.hookstudio

import java.awt.Container
import java.awt.event.ActionEvent
import java.awt.event.MouseEvent
import java.util.concurrent.FutureTask
import javax.swing.JComponent
import javax.swing.KeyStroke
import javax.swing.SwingUtilities
import org.junit.Test
import kotlin.test.*

class StudioAppPickerTest {
    private val apps = listOf(AppChoice("企业微信", "com.tencent.wework"), AppChoice("微信", "com.tencent.mm"))

    private fun edt(test: () -> Unit) {
        val task = FutureTask {
            val previousMode = StudioTheme.mode
            try { test() } finally { StudioTheme.selectMode(previousMode, persist = false) }
        }
        SwingUtilities.invokeAndWait(task)
        task.get()
    }

    @Test fun `filter by name and package then clear without accepting an app`() = edt {
        var accepted: AppChoice? = null
        val picker = StudioAppPicker(apps, { accepted = it }, {})
        assertEquals(2, picker.appList.model.size)
        assertEquals(apps.first(), picker.appList.selectedValue)
        picker.appList.selectedIndex = 1
        picker.filterField.text = "  TENCENT  "
        assertEquals(apps[1], picker.appList.selectedValue)
        picker.filterField.text = "企业"
        assertEquals(1, picker.appList.model.size)
        assertEquals(apps.first(), picker.appList.selectedValue)
        assertTrue(picker.clearButton.isVisible)
        picker.clearButton.doClick()
        assertEquals("", picker.filterField.text)
        assertEquals(2, picker.appList.model.size)
        assertFalse(picker.clearButton.isVisible)
        assertNull(accepted)
        picker.filterField.text = "com.tencent.mm"
        picker.confirmButton.doClick()
        assertEquals(apps[1], accepted)
    }

    @Test fun `empty search disables confirmation and shows guidance`() = edt {
        var accepted = false
        val picker = StudioAppPicker(apps, { accepted = true }, {})
        picker.filterField.text = "不存在的应用"
        assertEquals(0, picker.appList.model.size)
        assertNull(picker.appList.selectedValue)
        assertFalse(picker.confirmButton.isEnabled)
        fun findEmpty(container: Container): JComponent? = container.components.firstNotNullOfOrNull {
            if (it.name == "appPickerEmpty") it as JComponent else (it as? Container)?.let(::findEmpty)
        }
        assertTrue(findEmpty(picker)?.isVisible == true)
        picker.confirmButton.doClick()
        picker.filterField.postActionEvent()
        assertFalse(accepted)
        picker.clearButton.doClick()
        assertTrue(picker.confirmButton.isEnabled)
        assertFalse(findEmpty(picker)!!.isVisible)
        val empty = StudioAppPicker(emptyList(), { accepted = true }, {})
        assertFalse(empty.confirmButton.isEnabled)
        assertTrue(findEmpty(empty)!!.isVisible)
    }

    @Test fun `enter confirms selection and cancel never accepts`() = edt {
        var accepted: AppChoice? = null
        var canceled = false
        val picker = StudioAppPicker(apps, { accepted = it }, { canceled = true })
        picker.appList.selectedIndex = 1
        val action = picker.appList.inputMap.get(KeyStroke.getKeyStroke("ENTER"))
        picker.appList.actionMap.get(action).actionPerformed(ActionEvent(picker.appList, 0, ""))
        assertEquals(apps[1], accepted)
        accepted = null
        picker.cancelButton.doClick()
        assertTrue(canceled)
        assertNull(accepted)
        picker.filterField.postActionEvent()
        assertEquals(apps[1], accepted)
    }

    @Test fun `double click accepts only a left click inside a row`() = edt {
        var accepted = 0
        val picker = StudioAppPicker(apps, { accepted++ }, {})
        val list = picker.appList
        list.setSize(560, 300)
        fun click(y: Int, button: Int) {
            val event = MouseEvent(list, MouseEvent.MOUSE_CLICKED, 0L, 0, 20, y, 2, false, button)
            list.mouseListeners.forEach { it.mouseClicked(event) }
        }
        click(250, MouseEvent.BUTTON1)
        click(20, MouseEvent.BUTTON3)
        assertEquals(0, accepted)
        click(20, MouseEvent.BUTTON1)
        assertEquals(1, accepted)
    }

    @Test fun `short lists are compact and long lists have bounded height`() = edt {
        val two = StudioAppPicker(apps, {}, {})
        val six = StudioAppPicker(List(6) { AppChoice("应用 $it", "com.example.app$it") }, {}, {})
        val many = StudioAppPicker(List(188) { AppChoice("应用 $it", "com.example.app$it") }, {}, {})
        assertTrue(two.preferredSize.height < 480)
        assertEquals(4 * 80, six.preferredSize.height - two.preferredSize.height)
        assertEquals(six.preferredSize.height, many.preferredSize.height)
        assertEquals(188, many.appList.model.size)
    }

    @Test fun `theme changes keep query and selection and refresh existing labels`() = edt {
        val picker = StudioAppPicker(apps, {}, {})
        picker.filterField.text = "tencent"
        picker.appList.selectedIndex = 1
        for (mode in listOf(StudioThemeMode.DARK, StudioThemeMode.LIGHT)) {
            StudioTheme.selectMode(mode, persist = false)
            assertEquals(StudioTheme.background, picker.background)
            assertEquals(StudioTheme.background, picker.appList.background)
            assertEquals(StudioTheme.ink, picker.filterField.foreground)
            assertEquals("tencent", picker.filterField.text)
            assertEquals(apps[1], picker.appList.selectedValue)
            val renderer = picker.appList.cellRenderer
            assertSame(
                renderer.getListCellRendererComponent(picker.appList, apps.first(), 0, false, false),
                renderer.getListCellRendererComponent(picker.appList, apps[1], 1, true, true)
            )
        }
    }
}
