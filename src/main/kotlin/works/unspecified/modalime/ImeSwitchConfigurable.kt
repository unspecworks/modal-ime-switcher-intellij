package works.unspecified.modalime

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.options.Configurable
import com.intellij.ui.components.JBCheckBox
import com.intellij.openapi.ui.ComboBox
import com.intellij.ui.components.JBTextField
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.RowLayout
import com.intellij.ui.dsl.builder.panel
import javax.swing.JComponent

class ImeSwitchConfigurable : Configurable {
    private val settings = ApplicationManager.getApplication().getService(ImeSwitchSettings::class.java)

    private val enabled = JBCheckBox("Enable IME switching")
    private val command = JBTextField()
    private val normalArgs = JBTextField()
    private val presetCombo = ComboBox<String>()

    private data class Preset(val label: String, val command: String, val normalArgs: String)
    private val presets = listOf(
        Preset("Custom (no change)", "", ""),
        Preset("macOS: ABC", "im-select", "com.apple.keylayout.ABC"),
        Preset("macOS: Unicode Hex Input", "im-select", "com.apple.keylayout.UnicodeHexInput"),
        Preset("Linux (fcitx5): keyboard-us", "fcitx5-remote", "-s keyboard-us"),
        Preset("Linux (ibus): xkb:us::eng", "ibus", "engine xkb:us::eng")
    )

    override fun getDisplayName(): String = "Modal IME Switcher"

    override fun createComponent(): JComponent {
        presetCombo.model = javax.swing.DefaultComboBoxModel(presets.map { it.label }.toTypedArray())
        presetCombo.addActionListener {
            val index = presetCombo.selectedIndex
            if (index <= 0) return@addActionListener
            val preset = presets[index]
            command.text = preset.command
            normalArgs.text = preset.normalArgs
        }

        return panel {
            row {
                cell(enabled)
            }
            row("Preset") {
                cell(presetCombo).align(AlignX.FILL)
            }
            row("Command") {
                cell(command).align(AlignX.FILL)
            }
            row("Normal mode args") {
                cell(normalArgs).align(AlignX.FILL)
            }
            row {
                label("Selecting a preset overwrites Command and Normal mode args.")
                    .resizableColumn()
            }
            row {
                label("Requires IdeaVim. Example: command=im-select, Normal args=com.apple.keylayout.ABC")
                    .resizableColumn()
            }.layout(RowLayout.PARENT_GRID)
        }
    }

    override fun isModified(): Boolean {
        val state = settings.state
        return enabled.isSelected != state.enabled ||
            command.text != state.command ||
            normalArgs.text != state.normalArgs
    }

    override fun apply() {
        val state = settings.state
        state.enabled = enabled.isSelected
        state.command = command.text.trim()
        state.normalArgs = normalArgs.text.trim()

        ApplicationManager.getApplication().getService(ImeSwitchService::class.java).onSettingsChanged()
    }

    override fun reset() {
        val state = settings.state
        enabled.isSelected = state.enabled
        command.text = state.command
        normalArgs.text = state.normalArgs
        presetCombo.selectedIndex = 0
    }
}
