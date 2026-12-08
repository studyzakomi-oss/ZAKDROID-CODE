package tech.zakomi.zakdroid.runtime

import android.content.Context
import android.os.SystemClock
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.workDataOf
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import tech.zakomi.zakdroid.core.di.ApplicationScope
import tech.zakomi.zakdroid.core.process.ProcessTree
import tech.zakomi.zakdroid.core.workspace.StoragePaths
import tech.zakomi.zakdroid.runtime.install.AlpineRelease
import tech.zakomi.zakdroid.runtime.install.AndroidInstallPlatform
import tech.zakomi.zakdroid.runtime.install.InstallGuard
import tech.zakomi.zakdroid.runtime.install.InstallLog
import tech.zakomi.zakdroid.runtime.install.InstallJournal
import tech.zakomi.zakdroid.runtime.install.InstallMode
import tech.zakomi.zakdroid.runtime.install.ProotCommand
import tech.zakomi.zakdroid.runtime.install.RuntimeInstallWorker
import tech.zakomi.zakdroid.runtime.install.RuntimePaths
import tech.zakomi.zakdroid.terminal.ShellSpec
import tech.zakomi.zakdroid.terminal.TerminalSessionManager
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/** Local runtime: Alpine Linux under PRoot, installed by [RuntimeInstallWorker]. */
@Singleton
class ProotRuntimeManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val paths: RuntimePaths,
    private val terminals: TerminalSessionManager,
    private val guard: InstallGuard,
    private val platform: AndroidInstallPlatform,
    private val log: InstallLog,
    @ApplicationScope private val scope: CoroutineScope,
) : RuntimeManager {

    private val workManager = WorkManager.getInstance(context)
    private val proot = ProotCommand(paths)

    /**
     * WorkManager reports CANCELLED as soon as cancel is requested, while the cancelled run may
     * still be killing its processes; [InstallGuard.active] covers that window as [RuntimeState.Stopping].
     */
    override val state: StateFlow<RuntimeState> =
        combine(workManager.getWorkInfosForUniqueWorkFlow(RuntimeInstallWorker.UNIQUE_NAME), guard.active) { infos, active ->
            val fromWork = stateFrom(infos.lastOrNull())
            if (active && fromWork !is RuntimeState.Installing) RuntimeState.Stopping else fromWork
        }.stateIn(scope, SharingStarted.Eagerly, diskState())

    override val description: String
        get() {
            val arch = AlpineRelease.deviceArch()?.alpineArch ?: "unsupported CPU"
            return "Alpine Linux ${AlpineRelease.VERSION} ($arch) · PRoot $PROOT_VERSION"
        }

    override val packages: List<String> = AlpineRelease.PACKAGES

    override fun install() = enqueue(InstallMode.Install)

    override fun repair() = enqueue(InstallMode.Repair)

    override fun reinstall() = enqueue(InstallMode.Reinstall)

    override fun cancel() {
        log.line("cancel requested by user")
        workManager.cancelUniqueWork(RuntimeInstallWorker.UNIQUE_NAME)
        // Kill right away too: the blocked apk read ends and the worker can finish its cleanup.
        scope.launch(Dispatchers.IO) { platform.killJobProcesses() }
    }

    override fun installLog(): String? = log.tail()

    private fun enqueue(mode: InstallMode) {
        // Double taps and taps during Stopping are ignored; KEEP also coalesces at the WorkManager level.
        if (!state.value.acceptsInstallRequest() || guard.active.value) {
            log.line("ignored $mode request: a run is active or stopping")
            return
        }
        if (mode != InstallMode.Install) {
            // Repair and Reinstall change (or delete) the rootfs that terminal programs run in.
            // Finished tabs keep their output; only running sessions are closed.
            val running = terminals.tabs.value.filter { it.running }
            if (running.isNotEmpty()) log.line("$mode: closing ${running.size} running terminal session(s)")
            running.forEach { terminals.close(it.id) }
        }
        val request = OneTimeWorkRequestBuilder<RuntimeInstallWorker>()
            .setInputData(workDataOf(RuntimeInstallWorker.KEY_MODE to mode.name))
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .build()
        workManager.enqueueUniqueWork(RuntimeInstallWorker.UNIQUE_NAME, ExistingWorkPolicy.KEEP, request)
    }

    private fun stateFrom(info: WorkInfo?): RuntimeState {
        if (info == null) return diskState()
        return when (info.state) {
            WorkInfo.State.ENQUEUED, WorkInfo.State.BLOCKED -> RuntimeState.Installing(InstallStep.CheckSpace, 0)
            WorkInfo.State.RUNNING -> {
                val step = info.progress.getString(RuntimeInstallWorker.KEY_STEP)?.let(InstallStep::valueOf) ?: InstallStep.CheckSpace
                RuntimeState.Installing(step, info.progress.getInt(RuntimeInstallWorker.KEY_PERCENT, 0), info.progress.getString(RuntimeInstallWorker.KEY_DETAIL))
            }
            WorkInfo.State.FAILED -> {
                val data = info.outputData
                RuntimeState.Error(
                    kind = data.getString(RuntimeInstallWorker.KEY_ERROR_KIND)?.let(RuntimeErrorKind::valueOf) ?: RuntimeErrorKind.Unknown,
                    message = data.getString(RuntimeInstallWorker.KEY_ERROR_MESSAGE) ?: "Install failed",
                    step = data.getString(RuntimeInstallWorker.KEY_STEP)?.let(InstallStep::valueOf),
                )
            }
            WorkInfo.State.SUCCEEDED, WorkInfo.State.CANCELLED -> diskState()
        }
    }

    private fun diskState(): RuntimeState = when {
        paths.readyMarker.isFile && paths.readyMarker.readText().trim() == AlpineRelease.VERSION && paths.proot.exists() -> RuntimeState.Ready
        else -> RuntimeState.NotInstalled(canResume = InstallJournal(paths.journal).hasProgress())
    }

    override fun shell(title: String, guestWorkDir: String): ShellSpec = spec(
        title = title,
        guestWorkDir = guestWorkDir,
        command = listOf("/bin/sh", "-l"),
        kind = ShellSpec.Kind.Shell,
    )

    override suspend fun isBuilt(target: RunTarget): Boolean = withContext(Dispatchers.IO) {
        val files = buildFiles(target)
        BuildCache.isCurrent(files.stamp, files.binary, files.key())
    }

    override suspend fun build(target: RunTarget): BuildResult = withContext(Dispatchers.IO) {
        check(state.value == RuntimeState.Ready) { "Runtime is not ready" }
        val begin = SystemClock.elapsedRealtime()
        val files = buildFiles(target)
        val key = files.key()
        val base = RunTiming(target.fileName, RunTiming.Action.Build)
        if (BuildCache.isCurrent(files.stamp, files.binary, key)) {
            val timing = base.copy(cached = true, totalMs = SystemClock.elapsedRealtime() - begin)
            return@withContext BuildResult(success = true, cached = true, problems = emptyList(), output = "", timing = timing)
        }
        BuildCache.invalidate(files.stamp)
        paths.prootTmp.mkdirs()
        if (target.unbufferedStdout && target.language != RunLanguage.Python) writeUnbufferedSource()
        val argv = proot.argv(target.guestWorkDir.ifEmpty { StoragePaths.GUEST_HOME }, listOf("/bin/sh", "-c", RunScript.buildScript(target)), extraEnv = listOf(BUILD_TAG))
        val spawnedAt = SystemClock.elapsedRealtime()
        val process = ProcessBuilder(argv).apply {
            environment().clear()
            proot.hostEnv(listOf(BUILD_TAG)).forEach { kv -> kv.split("=", limit = 2).let { environment()[it[0]] = it[1] } }
            redirectErrorStream(true)
            directory(paths.runtimeDir)
        }.start()
        val markers = HashMap<String, Long>()
        val output = StringBuilder()
        val exit = try {
            coroutineScope {
                val reader = launch(Dispatchers.IO) {
                    process.inputStream.bufferedReader().useLines { lines ->
                        for (line in lines) {
                            if (line.startsWith(RunScript.MARKER)) {
                                // Timed on the host clock when the marker arrives.
                                markers[line.removePrefix(RunScript.MARKER).trim()] = SystemClock.elapsedRealtime()
                            } else if (output.length < MAX_OUTPUT) {
                                output.append(line).append('\n')
                            }
                        }
                    }
                }
                runInterruptible { process.waitFor() }.also { reader.join() }
            }
        } finally {
            if (process.isAlive) {
                process.destroyForcibly()
                ProcessTree.current.killTagged(BUILD_TAG)
            }
        }
        val start = markers["start"]
        val compiled = markers["compiled"]
        val linked = markers["linked"]
        val success = exit == 0
        if (success) BuildCache.record(files.stamp, key)
        val text = output.toString()
        val timing = base.copy(
            prootStartMs = start?.let { (it - spawnedAt).coerceAtLeast(0) },
            compileMs = if (start != null && compiled != null) compiled - start else null,
            linkMs = if (compiled != null && linked != null) linked - compiled else null,
            totalMs = SystemClock.elapsedRealtime() - begin,
            failed = !success,
        )
        BuildResult(success, cached = false, problems = DiagnosticParser.parse(text), output = text, timing = timing)
    }

    override fun run(target: RunTarget): RunLaunch {
        val timingDir = File(paths.home, TIMING_DIR).apply { mkdirs() }
        // Files of programs that never started (e.g. closed during the build) are removed later.
        val now = System.currentTimeMillis()
        timingDir.listFiles()?.filter { now - it.lastModified() > 10 * 60_000L }?.forEach { it.delete() }
        val name = "run-" + java.lang.Long.toString(System.nanoTime(), 36)
        val hostFile = File(timingDir, name)
        val spec = spec(
            title = target.fileName,
            guestWorkDir = target.guestWorkDir,
            command = listOf("/bin/sh", "-c", RunScript.runScript(target, "${StoragePaths.GUEST_HOME}/$TIMING_DIR/$name")),
            kind = ShellSpec.Kind.Run,
        )
        return RunLaunch(spec) {
            withContext(Dispatchers.IO) {
                withTimeoutOrNull(60_000) {
                    // The script creates the file just before it starts the program.
                    while (!hostFile.isFile) delay(10)
                    val startedAt = SystemClock.elapsedRealtime()
                    hostFile.delete()
                    startedAt
                }
            }
        }
    }

    private class BuildFiles(val source: File, val binary: File?, val stamp: File, val key: () -> String)

    private fun buildFiles(target: RunTarget): BuildFiles {
        val source = hostOf(target.guestFile)
        val binary = RunScript.binary(target)?.let(::hostOf)
        val stamp = File(hostOf(RunScript.outputDir(target)), target.fileName + ".key")
        val compiler = RunScript.compiler(target.language) ?: "python3"
        return BuildFiles(source, binary, stamp) {
            // The unbuffered-stdout object is part of the binary: a change rebuilds once.
            BuildCache.key(AlpineRelease.VERSION, compiler, RunScript.flags(target.language) + UnbufferedStdout.cacheTag(target), source)
        }
    }

    /** Writes the app's unbuffered-stdout C file into the guest (once per version). */
    private fun writeUnbufferedSource() {
        val file = hostOf(UnbufferedStdout.guestSource)
        if (file.isFile && file.readText() == UnbufferedStdout.SOURCE) return
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(UnbufferedStdout.SOURCE)
        if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
        // A stale object of the same name would not match this source: build it again.
        hostOf(UnbufferedStdout.guestObject).delete()
    }

    /** Host path of a guest path under /home/user. */
    private fun hostOf(guestPath: String): File {
        require(guestPath.startsWith(StoragePaths.GUEST_HOME)) { "$guestPath is outside the runtime home" }
        return File(paths.home, guestPath.removePrefix(StoragePaths.GUEST_HOME).trimStart('/'))
    }

    private fun spec(title: String, guestWorkDir: String, command: List<String>, kind: ShellSpec.Kind): ShellSpec {
        check(state.value == RuntimeState.Ready) { "Runtime is not ready" }
        paths.prootTmp.mkdirs()
        val argv = proot.argv(guestWorkDir.ifEmpty { StoragePaths.GUEST_HOME }, command)
        return ShellSpec(
            title = title,
            executable = argv.first(),
            argv = listOf("proot") + argv.drop(1),
            cwd = paths.runtimeDir.absolutePath,
            env = proot.hostEnv(),
            kind = kind,
        )
    }

    private companion object {
        const val PROOT_VERSION = "5.1.107.101"
        const val BUILD_TAG = "ZAKDROID_JOB=build"
        const val TIMING_DIR = ".zakdroid/timing"
        const val MAX_OUTPUT = 256 * 1024
    }
}
