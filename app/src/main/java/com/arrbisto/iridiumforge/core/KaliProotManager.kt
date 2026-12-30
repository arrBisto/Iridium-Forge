package com.arrbisto.iridiumforge.core

import android.content.Context
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request

enum class KaliInstallStage {
    IDLE,
    CHECKING_SUMS,
    DOWNLOADING,
    VERIFYING_SHA256,
    EXTRACTING,
    PROVISIONING,
    COMPLETED,
    ERROR,
}

data class KaliInstallProgress(
    val stage: KaliInstallStage = KaliInstallStage.IDLE,
    val message: String = "Ready to fetch full Kali ARM64 rootfs (~1.5 GB)",
    val bytesDownloaded: Long = 0L,
    val totalBytes: Long = 0L,
    val fraction: Float = 0f,
    val archiveName: String = KaliProotManager.KALI_PRIMARY_ARCHIVE,
    val verifiedSha256: String? = null,
    val error: String? = null,
)

data class KaliEnvironmentStatus(
    val rootfsInstalled: Boolean,
    val rootfsPath: String,
    val sharedWorkspacePath: String,
    val verifierSocketPath: String,
    val bootstrapReady: Boolean,
    val verifierProvisioned: Boolean = false,
    val archiveBytes: Long = 0L,
    val archiveVerified: Boolean = false,
    val partialBytes: Long = 0L,
)

data class ShellCommandResult(
    val command: String,
    val output: String,
    val exitCode: Int,
)

class KaliProotManager(private val context: Context) {
    companion object {
        const val KALI_ROOTFS_BASE_URL = "https://kali.download/nethunter-images/current/rootfs"
        const val KALI_PRIMARY_ARCHIVE = "kali-nethunter-rootfs-full-arm64.tar.xz"
        const val KALI_LEGACY_ARCHIVE = "kalifs-arm64-full.tar.xz"
        const val KALI_SHA256SUMS_FILE = "SHA256SUMS"
        private const val APPROX_FULL_ROOTFS_BYTES = 1_610_612_736L

        val VERIFIER_PACKAGES = listOf(
            "libsymengine-dev",
            "libcapstone-dev",
            "libunicorn-dev",
            "libmpfr-dev",
            "libz3-dev",
            "python3-sympy",
            "python3-z3",
            "radare2",
            "rizin",
            "apktool",
            "jadx",
        )

        private val SHA256_HEX_REGEX = Regex("^[0-9a-fA-F]{64}$")
    }

    private val rootfsDir = File(context.filesDir, "rootfs/kali-arm64")
    private val sharedDir = File(context.filesDir, "shared/apocrypha_workspace")
    private val cacheDir = File(context.filesDir, "cache/kali")
    private val bootstrapFile = File(context.filesDir, "kali_bootstrap.sh")
    private val verifierSock = File(sharedDir, "apocrypha_verifier.sock")
    private val verifierMarker = File(rootfsDir, "root/.apocrypha_verifier_ready")
    private val verifiedSumMarker = File(cacheDir, "verified.sha256")
    private val provisionScript = File(rootfsDir, "root/provision_apocrypha_verifier.sh")

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    @Volatile
    private var cancelRequested = false

    @Volatile
    private var activeCall: Call? = null

    fun ensureDirectoriesAndBootstrap(): KaliEnvironmentStatus {
        if (!sharedDir.exists()) sharedDir.mkdirs()
        if (!cacheDir.exists()) cacheDir.mkdirs()
        if (!rootfsDir.exists()) rootfsDir.mkdirs()
        runCatching {
            val assetBytes = context.assets.open("kali_bootstrap.sh").use { it.readBytes() }
            val needsSync = !bootstrapFile.exists() ||
                bootstrapFile.length() != assetBytes.size.toLong() ||
                !bootstrapFile.readBytes().contentEquals(assetBytes)
            if (needsSync) {
                bootstrapFile.writeBytes(assetBytes)
                bootstrapFile.setExecutable(true)
            }
        }
        writeProvisionScript()
        return status()
    }

    private fun writeProvisionScript() {
        runCatching {
            val rootHome = File(rootfsDir, "root")
            if (!rootHome.exists()) rootHome.mkdirs()
            val script = buildString {
                appendLine("#!/usr/bin/env sh")
                appendLine("set -eu")
                appendLine("export DEBIAN_FRONTEND=noninteractive")
                appendLine("apt-get update -y")
                appendLine("apt-get install -y --no-install-recommends \\")
                VERIFIER_PACKAGES.forEachIndexed { idx, pkg ->
                    val suffix = if (idx < VERIFIER_PACKAGES.lastIndex) " \\" else ""
                    appendLine("    $pkg$suffix")
                }
                appendLine("touch /root/.apocrypha_verifier_ready")
            }
            provisionScript.writeText(script)
            provisionScript.setExecutable(true)
        }
    }

    fun status(): KaliEnvironmentStatus {
        val installed = File(rootfsDir, "bin/bash").exists()
        val archive = findExistingArchive()
        val partial = findExistingPartial()
        return KaliEnvironmentStatus(
            rootfsInstalled = installed,
            rootfsPath = rootfsDir.absolutePath,
            sharedWorkspacePath = sharedDir.absolutePath,
            verifierSocketPath = verifierSock.absolutePath,
            bootstrapReady = bootstrapFile.exists(),
            verifierProvisioned = verifierMarker.exists(),
            archiveBytes = archive?.length() ?: 0L,
            archiveVerified = verifiedSumMarker.exists(),
            partialBytes = partial?.length() ?: 0L,
        )
    }

    fun cancelInstall() {
        cancelRequested = true
        activeCall?.cancel()
    }

    suspend fun downloadAndInstallFullRootfs(
        onProgress: (KaliInstallProgress) -> Unit,
    ): Result<KaliEnvironmentStatus> = withContext(Dispatchers.IO) {
        cancelRequested = false
        ensureDirectoriesAndBootstrap()

        try {
            onProgress(
                KaliInstallProgress(
                    stage = KaliInstallStage.CHECKING_SUMS,
                    message = "Fetching official Kali SHA256SUMS manifest...",
                ),
            )

            val (archiveName, expectedSha256) = fetchTargetAndChecksum()
            val archiveUrl = "$KALI_ROOTFS_BASE_URL/$archiveName"
            val finalArchive = File(cacheDir, archiveName)
            val partFile = File(cacheDir, "$archiveName.part")

            coroutineContext.ensureActive()

            if (finalArchive.exists() && finalArchive.length() > 0L) {
                onProgress(
                    KaliInstallProgress(
                        stage = KaliInstallStage.VERIFYING_SHA256,
                        message = "Verifying cached $archiveName...",
                        bytesDownloaded = finalArchive.length(),
                        totalBytes = finalArchive.length(),
                        fraction = 1f,
                        archiveName = archiveName,
                    ),
                )
                val cachedHash = computeSha256(finalArchive, archiveName, onProgress)
                if (!cachedHash.equals(expectedSha256, ignoreCase = true)) {
                    finalArchive.delete()
                } else {
                    verifiedSumMarker.writeText("$cachedHash  $archiveName\n")
                    return@withContext Result.success(
                        finalizeExtractAndProvision(finalArchive, archiveName, cachedHash, onProgress),
                    )
                }
            }

            // Resumable HTTPS download
            val existingBytes = if (partFile.exists()) partFile.length() else 0L
            val reqBuilder = Request.Builder().url(archiveUrl)
            if (existingBytes > 0L) {
                reqBuilder.addHeader("Range", "bytes=$existingBytes-")
            }
            val call = httpClient.newCall(reqBuilder.build())
            activeCall = call
            try {
                call.execute().use { response ->
                    when {
                        response.code == 416 && existingBytes > 0L -> {
                            onProgress(
                                KaliInstallProgress(
                                    stage = KaliInstallStage.DOWNLOADING,
                                    message = "Resumed file already complete; verifying SHA-256...",
                                    bytesDownloaded = existingBytes,
                                    totalBytes = existingBytes,
                                    fraction = 1f,
                                    archiveName = archiveName,
                                ),
                            )
                        }
                        response.isSuccessful -> {
                            val isPartial = response.code == 206
                            val body = response.body ?: error("Empty response body from $archiveUrl")
                            val contentLen = body.contentLength()
                            val totalBytes = if (isPartial) {
                                parseContentRangeTotal(response.header("Content-Range"))
                                    ?: if (contentLen > 0L) existingBytes + contentLen else APPROX_FULL_ROOTFS_BYTES
                            } else {
                                if (contentLen > 0L) contentLen else APPROX_FULL_ROOTFS_BYTES
                            }
                            var downloaded = if (isPartial) existingBytes else 0L

                            val startLabel = if (isPartial) {
                                "Resuming $archiveName from ${formatMb(downloaded)}..."
                            } else {
                                "Downloading $archiveName (~${formatMb(totalBytes)})..."
                            }
                            onProgress(
                                KaliInstallProgress(
                                    stage = KaliInstallStage.DOWNLOADING,
                                    message = startLabel,
                                    bytesDownloaded = downloaded,
                                    totalBytes = totalBytes,
                                    fraction = safeFraction(downloaded, totalBytes),
                                    archiveName = archiveName,
                                ),
                            )

                            body.byteStream().use { input ->
                                FileOutputStream(partFile, isPartial).use { output ->
                                    val buffer = ByteArray(256 * 1024)
                                    var lastEmitMs = 0L
                                    while (true) {
                                        if (cancelRequested) {
                                            throw CancellationException("Download cancelled by user")
                                        }
                                        coroutineContext.ensureActive()
                                        val read = input.read(buffer)
                                        if (read == -1) break
                                        output.write(buffer, 0, read)
                                        downloaded += read
                                        val now = System.currentTimeMillis()
                                        if (now - lastEmitMs >= 150L) {
                                            lastEmitMs = now
                                            onProgress(
                                                KaliInstallProgress(
                                                    stage = KaliInstallStage.DOWNLOADING,
                                                    message = "Downloading $archiveName (${formatMb(downloaded)} / ${formatMb(totalBytes)})",
                                                    bytesDownloaded = downloaded,
                                                    totalBytes = totalBytes,
                                                    fraction = safeFraction(downloaded, totalBytes),
                                                    archiveName = archiveName,
                                                ),
                                            )
                                        }
                                    }
                                    output.flush()
                                }
                            }
                        }
                        else -> error("HTTP ${response.code} downloading $archiveName")
                    }
                }
            } finally {
                activeCall = null
            }

            // Verify SHA-256 checksum
            onProgress(
                KaliInstallProgress(
                    stage = KaliInstallStage.VERIFYING_SHA256,
                    message = "Verifying SHA-256 checksum for $archiveName...",
                    bytesDownloaded = partFile.length(),
                    totalBytes = partFile.length(),
                    fraction = 0f,
                    archiveName = archiveName,
                ),
            )

            val actualHash = computeSha256(partFile, archiveName, onProgress)
            if (!actualHash.equals(expectedSha256, ignoreCase = true)) {
                partFile.delete()
                error("SHA-256 mismatch! Expected ${expectedSha256.take(12)}…, got ${actualHash.take(12)}…. Corrupted download removed.")
            }

            if (finalArchive.exists()) finalArchive.delete()
            if (!partFile.renameTo(finalArchive)) {
                partFile.copyTo(finalArchive, overwrite = true)
                partFile.delete()
            }
            verifiedSumMarker.writeText("$actualHash  $archiveName\n")

            Result.success(finalizeExtractAndProvision(finalArchive, archiveName, actualHash, onProgress))
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            val msg = t.message ?: "Kali ARM64 rootfs installation failed"
            onProgress(
                KaliInstallProgress(
                    stage = KaliInstallStage.ERROR,
                    message = msg,
                    error = msg,
                ),
            )
            Result.failure(t)
        }
    }

    suspend fun extractCachedArchiveNative(
        archive: File,
        onProgress: (KaliInstallProgress) -> Unit = {},
        onLogLine: (String) -> Unit = {},
        verifiedSha256: String? = null,
    ): ShellCommandResult = withContext(Dispatchers.IO) {
        val archiveName = archive.name
        if (!IridiumNativeBridge.isNativeLoaded) {
            val msg = "Native libiridium_forge.so not loaded — cannot run libarchive .tar.xz extractor."
            onLogLine(msg)
            return@withContext ShellCommandResult("extract $archiveName", msg, 1)
        }
        if (!rootfsDir.exists()) rootfsDir.mkdirs()

        var lastLoggedFiles = 0L
        var lastFiles = 0L
        var lastBytes = 0L
        onLogLine("[libarchive] Extracting $archiveName -> ${rootfsDir.absolutePath}")
        onProgress(
            KaliInstallProgress(
                stage = KaliInstallStage.EXTRACTING,
                message = "Extracting $archiveName with native libarchive...",
                bytesDownloaded = 0L,
                totalBytes = archive.length(),
                fraction = 0f,
                archiveName = archiveName,
                verifiedSha256 = verifiedSha256,
            ),
        )

        val rc = IridiumNativeBridge.extractTarXz(
            archivePath = archive.absolutePath,
            destDir = rootfsDir.absolutePath,
            listener = object : ExtractProgressListener {
                override fun onProgress(filesDone: Long, bytesDone: Long, currentEntry: String) {
                    lastFiles = filesDone
                    lastBytes = bytesDone
                    val label = "Extracting $archiveName — $filesDone files (${formatMb(bytesDone)}) · ${currentEntry.takeLast(48)}"
                    onProgress(
                        KaliInstallProgress(
                            stage = KaliInstallStage.EXTRACTING,
                            message = label,
                            bytesDownloaded = bytesDone,
                            totalBytes = archive.length() * 3L,
                            fraction = safeFraction(bytesDone, (archive.length() * 3L).coerceAtLeast(1L)),
                            archiveName = archiveName,
                            verifiedSha256 = verifiedSha256,
                        ),
                    )
                    if (filesDone - lastLoggedFiles >= 2000L || currentEntry == "done") {
                        lastLoggedFiles = filesDone
                        onLogLine("[libarchive] $filesDone files extracted (${formatMb(bytesDone)}) — $currentEntry")
                    }
                }
            },
        )

        writeProvisionScript()
        if (rc != 0) {
            val detail = IridiumNativeBridge.extractLastError().ifBlank { "libarchive error code $rc" }
            val errMsg = "[libarchive] Extraction failed (rc=$rc): $detail"
            onLogLine(errMsg)
            return@withContext ShellCommandResult("extract $archiveName", errMsg, rc)
        }

        val okMsg = "[libarchive] Extracted $lastFiles files (${formatMb(lastBytes)}) into ${rootfsDir.absolutePath}"
        onLogLine(okMsg)
        ShellCommandResult("extract $archiveName", okMsg, 0)
    }

    suspend fun extractAndProvisionIfArchivePresent(
        onProgress: (KaliInstallProgress) -> Unit = {},
        onLogLine: (String) -> Unit = {},
    ): ShellCommandResult = withContext(Dispatchers.IO) {
        ensureDirectoriesAndBootstrap()
        if (status().rootfsInstalled) {
            val msg = "[proot] Kali ARM64 rootfs already ACTIVE at ${rootfsDir.absolutePath}"
            onLogLine(msg)
            return@withContext ShellCommandResult("forge-bootstrap install", msg, 0)
        }
        val archive = findExistingArchive()
        if (archive == null) {
            val msg = "[proot] No cached .tar.xz archive found in ${cacheDir.absolutePath}"
            onLogLine(msg)
            return@withContext ShellCommandResult("forge-bootstrap install", msg, 2)
        }
        val verifiedHash = runCatching {
            if (verifiedSumMarker.exists()) verifiedSumMarker.readText().substringBefore(' ').trim().takeIf { it.length == 64 }
            else null
        }.getOrNull()
        val finalSt = finalizeExtractAndProvision(archive, archive.name, verifiedHash.orEmpty(), onProgress, onLogLine)
        val summary = if (finalSt.rootfsInstalled) {
            "Kali ARM64 rootfs ACTIVE (${finalSt.rootfsPath})\nverifier: ${if (finalSt.verifierProvisioned) "PROVISIONED" else "script staged"}"
        } else {
            "Extraction completed but /bin/bash was not found in ${finalSt.rootfsPath}"
        }
        ShellCommandResult("forge-bootstrap install", summary, if (finalSt.rootfsInstalled) 0 else 1)
    }

    private suspend fun finalizeExtractAndProvision(
        archive: File,
        archiveName: String,
        verifiedSha256: String,
        onProgress: (KaliInstallProgress) -> Unit,
        onLogLine: (String) -> Unit = {},
    ): KaliEnvironmentStatus {
        val extractResult = extractCachedArchiveNative(
            archive = archive,
            onProgress = onProgress,
            onLogLine = onLogLine,
            verifiedSha256 = verifiedSha256.takeIf { it.isNotBlank() },
        )

        writeProvisionScript()
        val updatedAfterExtract = status()

        if (extractResult.exitCode == 0 && updatedAfterExtract.rootfsInstalled) {
            archive.delete()
            onLogLine("[proot] Running provision_apocrypha_verifier.sh...")
            onProgress(
                KaliInstallProgress(
                    stage = KaliInstallStage.PROVISIONING,
                    message = "Provisioning apocrypha-verifierd packages inside proot...",
                    bytesDownloaded = 0L,
                    totalBytes = 0L,
                    fraction = 0f,
                    archiveName = archiveName,
                    verifiedSha256 = verifiedSha256.takeIf { it.isNotBlank() },
                ),
            )
            val provRes = executeProcess(
                args = listOf("/system/bin/sh", bootstrapFile.absolutePath, context.filesDir.absolutePath, "provision"),
                timeoutMinutes = 20L,
            )
            if (provRes.output.isNotBlank()) onLogLine(provRes.output)
            val finalStatus = status()
            val doneMsg = if (finalStatus.verifierProvisioned) {
                "Kali ARM64 full rootfs ACTIVE & apocrypha-verifierd ready."
            } else {
                "Kali ARM64 full rootfs ACTIVE; apocrypha-verifierd script staged (${provRes.output.take(90)})."
            }
            onProgress(
                KaliInstallProgress(
                    stage = KaliInstallStage.COMPLETED,
                    message = doneMsg,
                    fraction = 1f,
                    archiveName = archiveName,
                    verifiedSha256 = verifiedSha256.takeIf { it.isNotBlank() },
                ),
            )
            return finalStatus
        }

        val errMsg = extractResult.output.ifBlank { "Native libarchive extraction failed for $archiveName." }
        onProgress(
            KaliInstallProgress(
                stage = KaliInstallStage.ERROR,
                message = errMsg,
                bytesDownloaded = archive.length(),
                totalBytes = archive.length(),
                fraction = 0f,
                archiveName = archiveName,
                verifiedSha256 = verifiedSha256.takeIf { it.isNotBlank() },
                error = errMsg,
            ),
        )
        return updatedAfterExtract
    }

    private fun fetchTargetAndChecksum(): Pair<String, String> {
        val url = "$KALI_ROOTFS_BASE_URL/$KALI_SHA256SUMS_FILE"
        val req = Request.Builder().url(url).build()
        val call = httpClient.newCall(req)
        activeCall = call
        val bodyText = try {
            call.execute().use { resp ->
                if (!resp.isSuccessful) {
                    error("HTTP ${resp.code} fetching Kali $KALI_SHA256SUMS_FILE")
                }
                resp.body?.string().orEmpty()
            }
        } finally {
            activeCall = null
        }

        val sumsMap = mutableMapOf<String, String>()
        bodyText.lineSequence().forEach { line ->
            val parts = line.trim().split(Regex("\\s+"))
            if (parts.size >= 2 && SHA256_HEX_REGEX.matches(parts[0])) {
                val fileName = parts[1].removePrefix("*").removePrefix("./")
                sumsMap[fileName] = parts[0].lowercase(Locale.US)
            }
        }

        sumsMap[KALI_PRIMARY_ARCHIVE]?.let { return KALI_PRIMARY_ARCHIVE to it }
        sumsMap[KALI_LEGACY_ARCHIVE]?.let { return KALI_LEGACY_ARCHIVE to it }
        error("Neither $KALI_PRIMARY_ARCHIVE nor $KALI_LEGACY_ARCHIVE found in Kali SHA256SUMS")
    }

    private suspend fun computeSha256(
        file: File,
        archiveName: String,
        onProgress: (KaliInstallProgress) -> Unit,
    ): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val total = file.length().coerceAtLeast(1L)
        var readTotal = 0L
        var lastEmitMs = 0L
        FileInputStream(file).use { input ->
            val buffer = ByteArray(1024 * 1024)
            while (true) {
                if (cancelRequested) {
                    throw CancellationException("Verification cancelled by user")
                }
                coroutineContext.ensureActive()
                val n = input.read(buffer)
                if (n <= 0) break
                digest.update(buffer, 0, n)
                readTotal += n
                val now = System.currentTimeMillis()
                if (now - lastEmitMs >= 150L) {
                    lastEmitMs = now
                    onProgress(
                        KaliInstallProgress(
                            stage = KaliInstallStage.VERIFYING_SHA256,
                            message = "Verifying SHA-256 (${formatMb(readTotal)} / ${formatMb(total)})",
                            bytesDownloaded = readTotal,
                            totalBytes = total,
                            fraction = safeFraction(readTotal, total),
                            archiveName = archiveName,
                        ),
                    )
                }
            }
        }
        return digest.digest().joinToString("") { "%02x".format(Locale.US, it) }
    }

    suspend fun runCommand(
        rawCommand: String,
        onProgress: (KaliInstallProgress) -> Unit = {},
        onLogLine: (String) -> Unit = {},
    ): ShellCommandResult = withContext(Dispatchers.IO) {
        val cmd = rawCommand.trim()
        if (cmd.isEmpty()) {
            return@withContext ShellCommandResult("", "", 0)
        }

        if (cmd == "clear") {
            return@withContext ShellCommandResult("clear", "__CLEAR__", 0)
        }

        if (cmd == "forge-status" || cmd == "apocrypha-verifierd --status") {
            val st = status()
            val nativeCode = IridiumNativeBridge.prootStatus(st.rootfsPath)
            val text = buildString {
                appendLine("rootfs:    ${if (st.rootfsInstalled) "ACTIVE" else "STAGED (full ~1.5 GB rootfs pending)"}")
                appendLine("verifier:  ${if (st.verifierProvisioned) "PROVISIONED" else "PENDING (${VERIFIER_PACKAGES.size} pkgs staged)"}")
                appendLine("archive:   ${if (st.archiveBytes > 0L) "${formatMb(st.archiveBytes)} (${if (st.archiveVerified) "SHA-256 OK" else "unverified"})" else if (st.partialBytes > 0L) "${formatMb(st.partialBytes)} partial" else "none"}")
                appendLine("path:      ${st.rootfsPath}")
                appendLine("shared:    ${st.sharedWorkspacePath}")
                appendLine("socket:    ${st.verifierSocketPath}")
                appendLine("native:    ${nativeCode ?: "JVM"} · ${IridiumNativeBridge.runtimeSummary()}")
            }.trimEnd()
            return@withContext ShellCommandResult(cmd, text, 0)
        }

        if (cmd == "forge-bootstrap" || cmd.startsWith("forge-bootstrap ")) {
            ensureDirectoriesAndBootstrap()
            val action = cmd.removePrefix("forge-bootstrap").trim().ifEmpty { "launch" }
            if (action == "extract" || (action == "install" && findExistingArchive() != null) ||
                (action == "launch" && !status().rootfsInstalled && findExistingArchive() != null)
            ) {
                return@withContext extractAndProvisionIfArchivePresent(
                    onProgress = onProgress,
                    onLogLine = onLogLine,
                )
            }
            if (action == "install" && !status().rootfsInstalled) {
                val installRes = downloadAndInstallFullRootfs(onProgress = onProgress)
                val st = status()
                return@withContext installRes.fold(
                    onSuccess = {
                        ShellCommandResult(
                            cmd,
                            if (st.rootfsInstalled) "Kali ARM64 full rootfs ACTIVE at ${st.rootfsPath}"
                            else "Kali bootstrap finished (rootfs pending).",
                            if (st.rootfsInstalled) 0 else 1,
                        )
                    },
                    onFailure = { err ->
                        ShellCommandResult(cmd, err.message ?: "Kali install failed", 1)
                    },
                )
            }
            val timeoutMin = if (action == "provision") 20L else 1L
            return@withContext executeProcess(
                args = listOf("/system/bin/sh", bootstrapFile.absolutePath, context.filesDir.absolutePath, action),
                timeoutMinutes = timeoutMin,
            )
        }

        val toolHints = mapOf(
            "r2" to "radare2 requires Kali ARM64 full rootfs installation.",
            "rizin" to "rizin requires Kali ARM64 full rootfs installation.",
            "apktool" to "apktool requires Kali ARM64 full rootfs installation.",
            "jadx" to "jadx requires Kali ARM64 full rootfs installation.",
            "z3" to "Z3 theorem prover runs inside Kali ARM64 proot once installed.",
            "sympy" to "SymPy symbolic engine runs inside Kali ARM64 proot once installed.",
            "unicorn" to "Unicorn ARM64 emulator runs inside Kali ARM64 proot once installed.",
        )
        val firstWord = cmd.substringBefore(" ")
        if (!status().rootfsInstalled && toolHints.containsKey(firstWord)) {
            return@withContext ShellCommandResult(
                cmd,
                "[proot] ${toolHints[firstWord]}\nRun 'forge-bootstrap install' or download the full ~1.5 GB rootfs in the Onboarding Wizard.",
                127,
            )
        }

        executeProcess(listOf("/system/bin/sh", "-c", cmd), timeoutMinutes = 1L)
    }

    private fun executeProcess(args: List<String>, timeoutMinutes: Long): ShellCommandResult {
        return runCatching {
            val pb = ProcessBuilder(args)
                .directory(context.filesDir)
                .redirectErrorStream(true)
            val proc = pb.start()
            val finished = proc.waitFor(timeoutMinutes, TimeUnit.MINUTES)
            val out = proc.inputStream.bufferedReader().use { it.readText() }
            if (!finished) {
                proc.destroyForcibly()
                ShellCommandResult(args.last(), (out + "\n[timeout after ${timeoutMinutes}m]").trim(), 124)
            } else {
                val trimmed = if (out.length > 8000) out.take(8000) + "\n…[truncated]" else out.trimEnd()
                ShellCommandResult(args.last(), trimmed.ifEmpty { "(ok)" }, proc.exitValue())
            }
        }.getOrElse { e ->
            ShellCommandResult(args.last(), "Execution error: ${e.message ?: "unknown"}", 1)
        }
    }

    private fun findExistingArchive(): File? {
        return listOf(KALI_PRIMARY_ARCHIVE, KALI_LEGACY_ARCHIVE)
            .map { File(cacheDir, it) }
            .firstOrNull { it.exists() && it.length() > 0L }
    }

    private fun findExistingPartial(): File? {
        return listOf(KALI_PRIMARY_ARCHIVE, KALI_LEGACY_ARCHIVE)
            .map { File(cacheDir, "$it.part") }
            .firstOrNull { it.exists() && it.length() > 0L }
    }

    private fun parseContentRangeTotal(header: String?): Long? {
        if (header.isNullOrBlank()) return null
        val totalPart = header.substringAfter("/", "").trim()
        return totalPart.toLongOrNull()?.takeIf { it > 0L }
    }

    private fun safeFraction(done: Long, total: Long): Float {
        if (total <= 0L) return 0f
        return (done.toDouble() / total.toDouble()).toFloat().coerceIn(0f, 1f)
    }

    private fun formatMb(bytes: Long): String {
        val mb = bytes / (1024.0 * 1024.0)
        return if (mb >= 1024.0) {
            String.format(Locale.US, "%.2f GB", mb / 1024.0)
        } else {
            String.format(Locale.US, "%.1f MB", mb)
        }
    }
}
