package works.unspecified.modalime

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.startup.ProjectActivity

class ImeSwitchProjectActivity : ProjectActivity {
    private val log = Logger.getInstance(ImeSwitchProjectActivity::class.java)

    override suspend fun execute(project: Project) {
        log.warn("Modal IME Switcher project activity executed")
        ApplicationManager.getApplication().getService(ImeSwitchService::class.java)
    }
}
