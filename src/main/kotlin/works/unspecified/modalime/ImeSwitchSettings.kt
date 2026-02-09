package works.unspecified.modalime

import com.intellij.openapi.components.PersistentStateComponent
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage

@Service(Service.Level.APP)
@State(
    name = "ModalImeSwitcherSettings",
    storages = [Storage("modal-ime-switcher.xml")]
)
class ImeSwitchSettings : PersistentStateComponent<ImeSwitchSettings.State> {
    data class State(
        var enabled: Boolean = true,
        var command: String = "im-select",
        var normalArgs: String = "com.apple.keylayout.UnicodeHexInput"
    )

    private var state = State()

    override fun getState(): State = state

    override fun loadState(state: State) {
        this.state = state
    }
}
