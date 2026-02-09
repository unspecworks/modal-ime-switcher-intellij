package works.unspecified.modalime

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.startup.StartupActivity
import com.intellij.openapi.diagnostic.Logger

class ImeSwitchStartupActivity : StartupActivity.DumbAware {
    private val log = Logger.getInstance(ImeSwitchStartupActivity::class.java)

    override fun runActivity(project: Project) {
        log.warn("Modal IME Switcher startup activity executed")
        ApplicationManager.getApplication().getService(ImeSwitchService::class.java)
    }
}
