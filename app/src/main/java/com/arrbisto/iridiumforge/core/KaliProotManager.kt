package com.arrbisto.iridiumforge.core

import android.content.Context
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class KaliEnvironmentStatus(
    val rootfsInstalled: Boolean,
    val rootfsPath: String,
    val sharedWorkspacePath: String,
    val verifierSocketPath: String,
    val bootstrapReady: Boolean,
)

data class ShellCommandResult(
    val command: String,
    val output: String,
    val exitCode: Int,
)

class KaliProotManager(private val context: Context) {
    private val rootfsDir = File(context.filesDir, "rootfs/kali-arm64")
    private val sharedDir = File(context.filesDir, "shared/apocrypha_workspace")
    private val bootstrapFile = File(context.filesDir, "kali_bootstrap.sh")
    private val verifierSock = File(sharedDir, "apocrypha_verifier.sock")

    fun ensureDirectoriesAndBootstrap(): KaliEnvironmentStatus {
        if (!sharedDir.exists()) sharedDir.mkdirs()
        if (!bootstrapFile.exists()) {
            runCatching {
                context.assets.open("kali_bootstrap.sh").use { input ->
                    bootstrapFile.outputStream().use { output ->
                        input.copyTo(output)
                    }
                }
                bootstrapFile.setExecutable(true)
            }
        }
        return status()
    }

    fun status(): KaliEnvironmentStatus {
        val installed = File(rootfsDir, "bin/bash").exists()
        return KaliEnvironmentStatus(
            rootfsInstalled = installed,
            rootfsPath = rootfsDir.absolutePath,
            sharedWorkspacePath = sharedDir.absolutePath,
            verifierSocketPath = verifierSock.absolutePath,
            bootstrapReady = bootstrapFile.exists(),
        )
    }

    suspend fun runCommand(rawCommand: String): ShellCommandResult = withContext(Dispatchers.IO) {
        val cmd = rawCommand.trim()
        if (cmd.isEmpty()) {
            return@withContext ShellCommandResult("", "", 0)
        }

        if (cmd == "clear") {
            return@withContext ShellCommandResult("clear", "__CLEAR__", 0)
        }

        if (cmd == "forge-status" || cmd == "apocrypha-verifierd --status") {
            val st = status()
            val text = buildString {
                appendLine("rootfs: ${if (st.rootfsInstalled) "INSTALLED" else "STAGED (not downloaded yet)"}")
                appendLine("path:   ${st.rootfsPath}")
                appendLine("shared: ${st.sharedWorkspacePath}")
                appendLine("socket: ${st.verifierSocketPath}")
                appendLine("core:   ${IridiumNativeBridge.runtimeSummary()}")
            }.trimEnd()
            return@withContext ShellCommandResult(cmd, text, 0)
        }

        if (cmd == "forge-bootstrap") {
            ensureDirectoriesAndBootstrap()
            return@withContext executeProcess(listOf("/system/bin/sh", bootstrapFile.absolutePath, context.filesDir.absolutePath))
        }

        val toolHints = mapOf(
            "r2" to "radare2 requires Kali ARM64 rootfs installation.",
            "rizin" to "rizin requires Kali ARM64 rootfs installation.",
            "apktool" to "apktool requires Kali ARM64 rootfs installation.",
            "jadx" to "jadx requires Kali ARM64 rootfs installation.",
            "z3" to "Z3 theorem prover runs inside Kali ARM64 proot once installed.",
            "sympy" to "SymPy symbolic engine runs inside Kali ARM64 proot once installed.",
            "unicorn" to "Unicorn ARM64 emulator runs inside Kali ARM64 proot once installed.",
        )
        val firstWord = cmd.substringBefore(" ")
        if (!status().rootfsInstalled && toolHints.containsKey(firstWord)) {
            return@withContext ShellCommandResult(
                cmd,
                "[proot] ${toolHints[firstWord]}\nRun 'forge-bootstrap' or tap 'Stage Rootfs' above to inspect bootstrap state.",
                127,
            )
        }

        executeProcess(listOf("/system/bin/sh", "-c", cmd))
    }

    private fun executeProcess(args: List<String>): ShellCommandResult {
        return runCatching {
            val pb = ProcessBuilder(args)
                .directory(context.filesDir)
                .redirectErrorStream(true)
            val proc = pb.start()
            val finished = proc.waitFor(8, TimeUnit.SECONDS)
            val out = proc.inputStream.bufferedReader().use { it.readText() }
            if (!finished) {
                proc.destroyForcibly()
                ShellCommandResult(args.last(), (out + "\n[timeout after 8s]").trim(), 124)
            } else {
                val trimmed = if (out.length > 8000) out.take(8000) + "\n…[truncated]" else out.trimEnd()
                ShellCommandResult(args.last(), trimmed.ifEmpty { "(ok)" }, proc.exitValue())
            }
        }.getOrElse { e ->
            ShellCommandResult(args.last(), "Execution error: ${e.message ?: "unknown"}", 1)
        }
    }
}
