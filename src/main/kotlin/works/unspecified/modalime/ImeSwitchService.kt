package works.unspecified.modalime

import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.process.CapturingProcessHandler
import com.intellij.ide.plugins.DynamicPluginListener
import com.intellij.ide.plugins.IdeaPluginDescriptor
import com.intellij.ide.plugins.PluginManagerCore
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.extensions.PluginId
import com.intellij.util.messages.MessageBusConnection
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.EditorFactory
import com.intellij.openapi.editor.event.EditorFactoryEvent
import com.intellij.openapi.editor.event.EditorFactoryListener
import com.intellij.util.concurrency.AppExecutorUtil
import java.awt.event.FocusEvent
import java.awt.event.FocusListener
import java.lang.reflect.Proxy
import java.nio.file.Files
import java.util.concurrent.ExecutorService
import java.util.jar.JarFile

@Service(Service.Level.APP)
class ImeSwitchService {
    private val log = Logger.getInstance(ImeSwitchService::class.java)
    private val settings = ApplicationManager.getApplication().getService(ImeSwitchSettings::class.java)

    private val imeExecutor: ExecutorService =
        AppExecutorUtil.createBoundedApplicationPoolExecutor("ModalImeSwitcherImeExecutor", 1)

    private var lastMode: Mode = Mode.UNKNOWN
    @Volatile
    private var lastIme: String? = null
    private var connection: MessageBusConnection? = null
    private var listenerInstalled = false

    enum class Mode {
        NORMAL,
        INSERT,
        UNKNOWN
    }

    init {
        log.warn("Modal IME Switcher service initialized")
        installIdeaVimListener()
        subscribePluginEvents()
        installEditorFocusListener()
    }

    fun onSettingsChanged() {
        lastMode = Mode.UNKNOWN
    }

    private fun subscribePluginEvents() {
        val app = ApplicationManager.getApplication()
        connection = app.messageBus.connect().apply {
            subscribe(
                DynamicPluginListener.TOPIC,
                object : DynamicPluginListener {
                    override fun pluginLoaded(pluginDescriptor: IdeaPluginDescriptor) {
                        if (IDEAVIM_PLUGIN_IDS.contains(pluginDescriptor.pluginId.idString)) {
                            installIdeaVimListener()
                        }
                    }
                }
            )
        }
    }

    private fun installIdeaVimListener() {
        if (listenerInstalled) return
        val plugin = IDEAVIM_PLUGIN_IDS
            .mapNotNull { PluginManagerCore.getPlugin(PluginId.getId(it)) }
            .firstOrNull()
        if (plugin == null) {
            log.warn("IdeaVim plugin not found; IME switching is inactive.")
            return
        }
        val classLoader = plugin.pluginClassLoader
        if (classLoader == null) {
            log.warn("IdeaVim classloader not available; IME switching is inactive.")
            return
        }

        try {
            val injector = resolveInjector(classLoader, plugin)
            if (injector == null) {
                log.warn("IdeaVim injector not found; IME switching is inactive.")
                return
            }
            val listenersNotifier = tryGet(injector, "getListenersNotifier")
                ?: tryGet(injector, "getListenerNotifier")
            if (listenersNotifier == null) {
                log.warn("IdeaVim listeners notifier not found; IME switching is inactive.")
                return
            }
            val modeChangeListeners = getModeChangeListeners(listenersNotifier)
            if (modeChangeListeners == null) {
                log.warn("IdeaVim modeChangeListeners not found; IME switching is inactive.")
                return
            }

            val listenerInterface = resolveListenerInterface(classLoader, plugin)
            if (listenerInterface == null) {
                log.warn("IdeaVim ModeChangeListener interface not found; IME switching is inactive.")
                return
            }

            val proxy = Proxy.newProxyInstance(
                classLoader,
                arrayOf(listenerInterface)
            ) { _, method, args ->
                if (method.name == "modeChanged") {
                    val editor = args?.getOrNull(0)
                    val oldMode = args?.getOrNull(1)
                    val newMode = args?.getOrNull(2)
                    onModeChanged(editor, oldMode, newMode)
                }
                null
            }

            modeChangeListeners.javaClass.getMethod("add", Any::class.java).invoke(modeChangeListeners, proxy)
            listenerInstalled = true
            log.info("IdeaVim mode listener installed")
        } catch (e: Exception) {
            log.warn("Failed to install IdeaVim mode listener", e)
        }
    }

    private fun onModeChanged(editor: Any?, oldMode: Any?, newMode: Any?) {
        if (!settings.state.enabled) return

        val mode = resolveMode(editor, oldMode, newMode)
        if (mode == Mode.UNKNOWN || mode == lastMode) return
        lastMode = mode

        enqueueImeWork {
            when (mode) {
                Mode.NORMAL -> {
                    // Capture current IME before forcing Normal mode IME.
                    lastIme = queryCurrentIme() ?: lastIme
                    runImeCommand(settings.state.normalArgs)
                }
                Mode.INSERT -> {
                    // Restore previous IME captured from Insert mode.
                    val restore = lastIme
                    if (!restore.isNullOrBlank()) {
                        runImeCommand(restore)
                    }
                }
                Mode.UNKNOWN -> Unit
            }
        }
    }

    private fun resolveMode(editor: Any?, oldMode: Any?, newMode: Any?): Mode {
        val current = newMode ?: readEditorMode(editor) ?: oldMode
        val name = modeName(current)
        if (name.isNullOrBlank()) return Mode.UNKNOWN
        return if (name.contains("INSERT") || name.contains("REPLACE")) Mode.INSERT else Mode.NORMAL
    }

    private fun readEditorMode(editor: Any?): Any? {
        if (editor == null) return null
        return tryGet(editor, "getMode")
            ?: run {
                val vimState = tryGet(editor, "getVimState")
                if (vimState != null) tryGet(vimState, "getMode") else null
            }
            ?: tryField(editor, "vimState")?.let { tryGet(it, "getMode") }
            ?: tryField(editor, "mode")
    }

    private fun modeName(mode: Any?): String? {
        if (mode == null) return null
        return when (mode) {
            is Enum<*> -> mode.name
            else -> tryGet(mode, "name") as? String ?: mode.toString()
        }?.uppercase()
    }

    private fun tryGet(target: Any, method: String): Any? {
        return try {
            target.javaClass.getMethod(method).invoke(target)
        } catch (_: Exception) {
            null
        }
    }

    private fun tryField(target: Any, field: String): Any? {
        return try {
            val f = target.javaClass.getDeclaredField(field)
            f.isAccessible = true
            f.get(target)
        } catch (_: Exception) {
            null
        }
    }

    private fun resolveInjector(classLoader: ClassLoader, plugin: IdeaPluginDescriptor): Any? {
        val classNames = IDEAVIM_INJECTOR_CLASSES + scanPluginForClasses(plugin, INJECTOR_CLASS_SUFFIXES)
        for (name in classNames.distinct()) {
            val injectorClass = tryClass(name, classLoader) ?: continue
            val instance = try {
                injectorClass.getField("INSTANCE").get(null)
            } catch (_: Exception) {
                null
            }
            if (instance != null) return instance
            val byMethod = tryStatic(injectorClass, "getInstance") ?: tryStatic(injectorClass, "getInjector")
            if (byMethod != null) return byMethod
        }
        return null
    }

    private fun resolveListenerInterface(classLoader: ClassLoader, plugin: IdeaPluginDescriptor): Class<*>? {
        val classNames = IDEAVIM_MODE_LISTENER_CLASSES + scanPluginForClasses(plugin, LISTENER_CLASS_SUFFIXES)
        for (name in classNames.distinct()) {
            val clazz = tryClass(name, classLoader)
            if (clazz != null) return clazz
        }
        return null
    }

    private fun getModeChangeListeners(notifier: Any): Any? {
        return tryGet(notifier, "getModeChangeListeners")
            ?: tryField(notifier, "modeChangeListeners")
    }

    private fun tryClass(name: String, classLoader: ClassLoader): Class<*>? {
        return try {
            Class.forName(name, true, classLoader)
        } catch (_: Exception) {
            null
        }
    }

    private fun tryStatic(clazz: Class<*>, method: String): Any? {
        return try {
            clazz.getMethod(method).invoke(null)
        } catch (_: Exception) {
            null
        }
    }

    private fun installEditorFocusListener() {
        val focusListeners = mutableMapOf<Editor, FocusListener>()

        fun attach(editor: Editor) {
            if (editor.isDisposed) return
            if (focusListeners.containsKey(editor)) return
            val listener = object : FocusListener {
                override fun focusGained(e: FocusEvent) {
                    if (!settings.state.enabled) return
                    val modeAtFocus = lastMode
                    enqueueImeWork {
                        when (modeAtFocus) {
                            Mode.NORMAL -> runImeCommand(settings.state.normalArgs)
                            Mode.INSERT -> {
                                val restore = lastIme
                                if (!restore.isNullOrBlank()) {
                                    runImeCommand(restore)
                                }
                            }
                            Mode.UNKNOWN -> Unit
                        }
                    }
                }

                override fun focusLost(e: FocusEvent) {
                    if (!settings.state.enabled) return
                    enqueueImeWork {
                        lastIme = queryCurrentIme() ?: lastIme
                    }
                }
            }
            editor.contentComponent.addFocusListener(listener)
            focusListeners[editor] = listener
        }

        fun detach(editor: Editor) {
            val listener = focusListeners.remove(editor) ?: return
            editor.contentComponent.removeFocusListener(listener)
        }

        val factory = EditorFactory.getInstance()
        factory.allEditors.forEach { attach(it) }
        factory.addEditorFactoryListener(
            object : EditorFactoryListener {
                override fun editorCreated(event: EditorFactoryEvent) {
                    attach(event.editor)
                }

                override fun editorReleased(event: EditorFactoryEvent) {
                    detach(event.editor)
                }
            },
            ApplicationManager.getApplication()
        )
    }

    private fun scanPluginForClasses(plugin: IdeaPluginDescriptor, suffixes: Set<String>): List<String> {
        val base = plugin.pluginPath ?: return emptyList()
        val result = mutableListOf<String>()
        try {
            Files.walk(base).use { stream ->
                stream.filter { it.toString().endsWith(".jar") }.forEach { jarPath ->
                    try {
                        JarFile(jarPath.toFile()).use { jar ->
                            val entries = jar.entries()
                            while (entries.hasMoreElements()) {
                                val entry = entries.nextElement()
                                val name = entry.name
                                if (!name.endsWith(".class")) continue
                                if (suffixes.none { name.endsWith(it) }) continue
                                val className = name.removeSuffix(".class").replace('/', '.')
                                result.add(className)
                            }
                        }
                    } catch (_: Exception) {
                        // Ignore jar read errors
                    }
                }
            }
        } catch (_: Exception) {
            // Ignore scan errors
        }
        return result
    }

    private fun queryCurrentIme(): String? {
        val command = settings.state.command.trim()
        if (command.isBlank()) return null
        val result = runCommand(command, "")
        return result?.trim().takeUnless { it.isNullOrBlank() }
    }

    private fun runImeCommand(args: String) {
        val command = settings.state.command.trim()
        if (command.isBlank()) return
        runCommand(command, args)
    }

    private fun runCommand(command: String, args: String): String? {
        return try {
            val parsedArgs = Parameters.parse(args)
            val cmd = GeneralCommandLine(command).withParameters(parsedArgs)
            val handler = CapturingProcessHandler(cmd)
            val result = handler.runProcess(2000)
            if (result.exitCode != 0) {
                log.debug("IME command failed: exit=${result.exitCode}, stderr=${result.stderr}")
            }
            result.stdout
        } catch (e: Exception) {
            log.debug("IME command error", e)
            null
        }
    }

    private fun enqueueImeWork(task: () -> Unit) {
        imeExecutor.execute {
            try {
                task()
            } catch (t: Throwable) {
                log.debug("IME async task failed", t)
            }
        }
    }

    private object Parameters {
        fun parse(raw: String): List<String> {
            if (raw.isBlank()) return emptyList()
            val result = mutableListOf<String>()
            val current = StringBuilder()
            var inQuotes = false
            var quoteChar = '\u0000'
            var escape = false

            for (c in raw) {
                when {
                    escape -> {
                        current.append(c)
                        escape = false
                    }
                    c == '\\' -> {
                        escape = true
                    }
                    inQuotes -> {
                        if (c == quoteChar) {
                            inQuotes = false
                        } else {
                            current.append(c)
                        }
                    }
                    c == '\"' || c == '\'' -> {
                        inQuotes = true
                        quoteChar = c
                    }
                    c.isWhitespace() -> {
                        if (current.isNotEmpty()) {
                            result.add(current.toString())
                            current.clear()
                        }
                    }
                    else -> current.append(c)
                }
            }

            if (current.isNotEmpty()) {
                result.add(current.toString())
            }

            return result
        }
    }

    private companion object {
        private val IDEAVIM_PLUGIN_IDS = listOf("IdeaVIM", "IdeaVim")
        private val IDEAVIM_INJECTOR_CLASSES = listOf(
            "com.maddyhome.idea.vim.api.VimInjector",
            "com.maddyhome.idea.vim.api.VimInjectorKt",
            "com.maddyhome.idea.vim.api.InjectorKt",
            "com.maddyhome.idea.vim.api.injector"
        )
        private val IDEAVIM_MODE_LISTENER_CLASSES = listOf(
            "com.maddyhome.idea.vim.common.ModeChangeListener",
            "com.maddyhome.idea.vim.listener.ModeChangeListener"
        )
        private val INJECTOR_CLASS_SUFFIXES = setOf(
            "VimInjector.class",
            "VimInjectorKt.class",
            "InjectorKt.class",
            "Injector.class"
        )
        private val LISTENER_CLASS_SUFFIXES = setOf("ModeChangeListener.class")
    }
}
