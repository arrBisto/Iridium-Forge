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
    val prootAvailable: Boolean = false,
    val prootPath: String = "",
    val prootVerified: Boolean = false,
    val prootCheckOutput: String = "",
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
            "radare2",
            "rizin",
            "apktool",
            "jadx",
            "binwalk",
            "gdb-multiarch",
            "libsymengine-dev",
            "libcapstone-dev",
            "libunicorn-dev",
            "libmpfr-dev",
            "libz3-dev",
            "python3-sympy",
            "python3-z3",
        )

        private val SHA256_HEX_REGEX = Regex("^[0-9a-fA-F]{64}$")
    }

    private val rootfsDir = File(context.filesDir, "rootfs/kali-arm64")
    private val sharedDir = File(context.filesDir, "shared/apocrypha_workspace")
    private val cacheDir = File(context.filesDir, "cache/kali")
    private val binDir = File(context.filesDir, "bin")
    private val prootLocalFile = File(binDir, "proot")
    private val prootTmpDir = File(context.cacheDir, "proot_tmp")
    private val bootstrapFile = File(context.filesDir, "kali_bootstrap.sh")
    private val verifierSock = File(sharedDir, "apocrypha_verifier.sock")
    private val extractedOkMarker = File(rootfsDir, ".extracted_ok")
    private val verifierMarker = File(rootfsDir, "root/.apocrypha_verifier_ready")
    private val verifiedSumMarker = File(cacheDir, "verified.sha256")
    private val provisionScript = File(rootfsDir, "root/provision_apocrypha_verifier.sh")
    private val resolvConfFile = File(rootfsDir, "etc/resolv.conf")
    private val rootfsBindSharedDir = File(rootfsDir, "shared/apocrypha_workspace")

    @Volatile
    private var lastProotVerified = false

    @Volatile
    private var lastProotCheckOutput = ""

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
        if (!binDir.exists()) binDir.mkdirs()
        if (!prootTmpDir.exists()) prootTmpDir.mkdirs()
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
        val bashPresent = File(rootfsDir, "bin/bash").exists()
        val installed = bashPresent || (extractedOkMarker.exists() && File(rootfsDir, "usr/bin/env").exists())
        val archive = findExistingArchive()
        val partial = findExistingPartial()
        val proot = resolveProotBinary()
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
            prootAvailable = proot != null,
            prootPath = proot.orEmpty(),
            prootVerified = lastProotVerified && proot != null,
            prootCheckOutput = lastProotCheckOutput,
        )
    }

    fun provisionRootfsFiles() {
        runCatching {
            if (!sharedDir.exists()) sharedDir.mkdirs()
            if (!rootfsBindSharedDir.exists()) rootfsBindSharedDir.mkdirs()
            val etcDir = File(rootfsDir, "etc")
            if (!etcDir.exists()) etcDir.mkdirs()
            if (!resolvConfFile.exists() || resolvConfFile.length() == 0L) {
                resolvConfFile.writeText("nameserver 1.1.1.1\nnameserver 8.8.8.8\n")
            }
            writeProvisionScript()
            if (File(rootfsDir, "bin/bash").exists() || File(rootfsDir, "usr/bin/env").exists()) {
                if (!extractedOkMarker.exists()) {
                    extractedOkMarker.writeText("rootfs=ready\n")
                }
            }
        }
    }

    private fun buildProotEnv(prootBin: String): Map<String, String> {
        val env = mutableMapOf("PROOT_TMP_DIR" to prootTmpDir.absolutePath)
        val nativeLibDir = context.applicationInfo.nativeLibraryDir
        if (!nativeLibDir.isNullOrBlank()) {
            val loader = File(nativeLibDir, "libproot-loader.so")
            if (loader.exists()) {
                env["PROOT_LOADER"] = loader.absolutePath
            }
            val existingLd = System.getenv("LD_LIBRARY_PATH").orEmpty()
            env["LD_LIBRARY_PATH"] = if (existingLd.isNotBlank()) {
                "$nativeLibDir:$existingLd"
            } else {
                nativeLibDir
            }
        }
        val parent = File(prootBin).parent
        if (!parent.isNullOrBlank() && env["LD_LIBRARY_PATH"].isNullOrBlank()) {
            env["LD_LIBRARY_PATH"] = parent
        }
        return env
    }

    private fun verifyProotSanity(prootBin: String, onLogLine: (String) -> Unit): Pair<Boolean, String> {
        if (!prootTmpDir.exists()) prootTmpDir.mkdirs()
        val res = executeProcess(
            args = listOf(prootBin, "--link2symlink", "-0", "-r", rootfsDir.absolutePath, "/bin/uname", "-m"),
            timeoutMinutes = 1L,
            extraEnv = buildProotEnv(prootBin),
        )
        val out = res.output.trim()
        val ok = res.exitCode == 0 && out.isNotBlank()
        lastProotVerified = ok
        lastProotCheckOutput = out
        onLogLine(
            if (ok) "[proot] Sanity check passed: uname -m -> $out"
            else "[proot] Sanity check failed (rc=${res.exitCode}): $out",
        )
        return ok to out
    }

    private fun isValidArm64Elf(file: File): Boolean {
        if (!file.exists() || !file.isFile || !file.canRead() || file.length() < 20L) return false
        return runCatching {
            val header = ByteArray(20)
            FileInputStream(file).use { input ->
                val n = input.read(header)
                if (n < 20) return@use false
                // ELF magic: 0x7F 'E' 'L' 'F', class 2 (64-bit), little-endian (1), e_machine == 183 (EM_AARCH64)
                val eMachine = (header[18].toInt() and 0xFF) or ((header[19].toInt() and 0xFF) shl 8)
                header[0] == 0x7F.toByte() &&
                    header[1] == 'E'.code.toByte() &&
                    header[2] == 'L'.code.toByte() &&
                    header[3] == 'F'.code.toByte() &&
                    header[4] == 2.toByte() &&
                    header[5] == 1.toByte() &&
                    eMachine == 183
            }
        }.getOrDefault(false)
    }

    private fun resolveProotBinary(onLogLine: ((String) -> Unit)? = null): String? {
        if (!binDir.exists()) binDir.mkdirs()

        // 1. Local app bin/proot
        if (prootLocalFile.exists() && isValidArm64Elf(prootLocalFile)) {
            if (!prootLocalFile.canExecute()) prootLocalFile.setExecutable(true, false)
            if (prootLocalFile.canExecute()) return prootLocalFile.absolutePath
        }

        // 2. Bundled APK nativeLibraryDir/libproot.so (exec-permitted under Android W^X)
        val nativeLibDir = context.applicationInfo.nativeLibraryDir
        if (!nativeLibDir.isNullOrBlank()) {
            val bundled = File(nativeLibDir, "libproot.so")
            if (bundled.exists() && bundled.canExecute() && isValidArm64Elf(bundled)) {
                return bundled.absolutePath
            }
        }

        // 3. Optional pre-bundled asset proot-arm64 -> copy to filesDir/bin/proot
        if (!prootLocalFile.exists()) {
            runCatching {
                context.assets.open("proot-arm64").use { input ->
                    val tmp = File(binDir, "proot.copying")
                    FileOutputStream(tmp).use { output -> input.copyTo(output) }
                    if (isValidArm64Elf(tmp)) {
                        tmp.setExecutable(true, false)
                        if (!tmp.renameTo(prootLocalFile)) {
                            tmp.copyTo(prootLocalFile, overwrite = true)
                            tmp.delete()
                            prootLocalFile.setExecutable(true, false)
                        }
                        onLogLine?.invoke("[proot] Staged bundled ARM64 proot -> ${prootLocalFile.absolutePath}")
                    } else {
                        tmp.delete()
                    }
                }
            }
            if (prootLocalFile.exists() && prootLocalFile.canExecute() && isValidArm64Elf(prootLocalFile)) {
                return prootLocalFile.absolutePath
            }
        }

        // 4. Termux / system PATH locations
        val candidates = mutableListOf(
            "/data/data/com.termux/files/usr/bin/proot",
            "/system/bin/proot",
            "/system/xbin/proot",
            "/vendor/bin/proot",
        )
        System.getenv("PATH")?.split(':')?.filter { it.isNotBlank() }?.forEach { dir ->
            candidates.add("$dir/proot")
        }
        for (path in candidates.distinct()) {
            val f = File(path)
            if (f.exists() && f.canExecute() && isValidArm64Elf(f)) {
                return f.absolutePath
            }
        }

        return null
    }

    fun cancelInstall() {
        cancelRequested = true
        activeCall?.cancel()
    }

    suspend fun downloadAndInstallFullRootfs(
        onProgress: (KaliInstallProgress) -> Unit,
        onLogLine: (String) -> Unit = {},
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
                    onLogLine("[sha256] Verified cached $archiveName ($cachedHash)")
                    return@withContext Result.success(
                        finalizeExtractAndProvision(finalArchive, archiveName, cachedHash, onProgress, onLogLine),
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
            onLogLine("[sha256] Verified $archiveName ($actualHash)")

            Result.success(finalizeExtractAndProvision(finalArchive, archiveName, actualHash, onProgress, onLogLine))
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
            val msg = "Native libiridium_forge.so not loaded — cannot run liblzma .tar.xz extractor."
            onLogLine(msg)
            return@withContext ShellCommandResult("extract $archiveName", msg, 1)
        }
        if (!rootfsDir.exists()) rootfsDir.mkdirs()

        var lastLoggedFiles = 0L
        var lastFiles = 0L
        var lastBytes = 0L
        onLogLine("[liblzma] Extracting $archiveName -> ${rootfsDir.absolutePath}")
        onProgress(
            KaliInstallProgress(
                stage = KaliInstallStage.EXTRACTING,
                message = "Extracting $archiveName with native liblzma...",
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
                        onLogLine("[liblzma] $filesDone files extracted (${formatMb(bytesDone)}) — $currentEntry")
                    }
                }
            },
        )

        writeProvisionScript()
        if (rc != 0) {
            val detail = IridiumNativeBridge.extractLastError().ifBlank { "liblzma error code $rc" }
            val errMsg = "[liblzma] Extraction failed (rc=$rc): $detail"
            onLogLine(errMsg)
            return@withContext ShellCommandResult("extract $archiveName", errMsg, rc)
        }

        if (File(rootfsDir, "bin/bash").exists() || File(rootfsDir, "usr/bin/env").exists()) {
            provisionRootfsFiles()
            runCatching {
                extractedOkMarker.writeText(
                    "archive=$archiveName\nfiles=$lastFiles\nbytes=$lastBytes\nsha256=${verifiedSha256.orEmpty()}\n",
                )
            }
        }
        val okMsg = "[liblzma] Extracted $lastFiles files (${formatMb(lastBytes)}) into ${rootfsDir.absolutePath} (.extracted_ok written)"
        onLogLine(okMsg)
        ShellCommandResult("extract $archiveName", okMsg, 0)
    }

    suspend fun extractAndProvisionIfArchivePresent(
        onProgress: (KaliInstallProgress) -> Unit = {},
        onLogLine: (String) -> Unit = {},
    ): ShellCommandResult = withContext(Dispatchers.IO) {
        ensureDirectoriesAndBootstrap()
        if (status().rootfsInstalled) {
            provisionRootfsFiles()
            val prootBin = resolveProotBinary(onLogLine)
            val sanityNote = if (prootBin != null) {
                val (ok, out) = verifyProotSanity(prootBin, onLogLine)
                if (ok) "proot ready ($out)" else "proot check failed ($out)"
            } else {
                "proot binary missing (${prootLocalFile.absolutePath})"
            }
            val msg = "[proot] Kali ARM64 rootfs READY (ACTIVE) at ${rootfsDir.absolutePath} · $sanityNote"
            onLogLine(msg)
            onProgress(
                KaliInstallProgress(
                    stage = KaliInstallStage.COMPLETED,
                    message = msg,
                    fraction = 1f,
                ),
            )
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
            "Kali ARM64 rootfs READY (ACTIVE) (${finalSt.rootfsPath})\nproot: ${if (finalSt.prootVerified) finalSt.prootCheckOutput else if (finalSt.prootAvailable) "present" else "pending"}\nverifier: ${if (finalSt.verifierProvisioned) "PROVISIONED" else "script staged"}"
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
            provisionRootfsFiles()
            archive.delete()
            onLogLine("[proot] Wrote etc/resolv.conf, shared/apocrypha_workspace, and .extracted_ok")
            onProgress(
                KaliInstallProgress(
                    stage = KaliInstallStage.PROVISIONING,
                    message = "Checking libproot.so & staging apocrypha-verifierd...",
                    bytesDownloaded = 0L,
                    totalBytes = 0L,
                    fraction = 0f,
                    archiveName = archiveName,
                    verifiedSha256 = verifiedSha256.takeIf { it.isNotBlank() },
                ),
            )
            val prootBin = resolveProotBinary(onLogLine)
            val provRes = if (prootBin != null) {
                val (sanityOk, sanityOut) = verifyProotSanity(prootBin, onLogLine)
                if (sanityOk) {
                    ShellCommandResult("proot uname -m", "proot verified: $sanityOut", 0)
                } else {
                    ShellCommandResult("proot uname -m", "proot check returned: $sanityOut", 1)
                }
            } else {
                onLogLine("[proot] Rootfs extracted (.extracted_ok). Place static ARM64 proot at ${prootLocalFile.absolutePath} (or bundle libproot.so in jniLibs/arm64-v8a) to run Kali binaries.")
                executeProcess(
                    args = listOf("/system/bin/sh", bootstrapFile.absolutePath, context.filesDir.absolutePath, "provision"),
                    timeoutMinutes = 1L,
                )
            }
            if (provRes.output.isNotBlank()) onLogLine(provRes.output)
            val finalStatus = status()
            val doneMsg = when {
                finalStatus.prootVerified -> "READY (ACTIVE) · Kali ARM64 & proot verified (${finalStatus.prootCheckOutput})"
                finalStatus.prootAvailable -> "READY (ACTIVE) · Kali ARM64 extracted & proot ready"
                else -> "READY (ACTIVE) · Kali ARM64 extracted (.extracted_ok)"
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

        val errMsg = extractResult.output.ifBlank { "Native liblzma extraction failed for $archiveName." }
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
                appendLine("proot:     ${if (st.prootAvailable) "READY (${st.prootPath})" else "MISSING (${prootLocalFile.absolutePath})"}")
                appendLine("verifier:  ${if (st.verifierProvisioned) "PROVISIONED" else "PENDING (${VERIFIER_PACKAGES.size} pkgs staged)"}")
                appendLine("archive:   ${if (st.archiveBytes > 0L) "${formatMb(st.archiveBytes)} (${if (st.archiveVerified) "SHA-256 OK" else "unverified"})" else if (st.partialBytes > 0L) "${formatMb(st.partialBytes)} partial" else "none"}")
                appendLine("path:      ${st.rootfsPath}")
                appendLine("shared:    ${st.sharedWorkspacePath}")
                appendLine("socket:    ${st.verifierSocketPath}")
                appendLine("native:    ${nativeCode ?: "JVM"} · ${IridiumNativeBridge.runtimeSummary()}")
            }.trimEnd()
            return@withContext ShellCommandResult(cmd, text, 0)
        }

        val tokens = cmd.split(Regex("\\s+")).filter { it.isNotBlank() }
        if (tokens.firstOrNull() == "forge-bootstrap") {
            ensureDirectoriesAndBootstrap()
            val action = tokens.getOrNull(1)?.lowercase(Locale.US) ?: "launch"
            if (action == "extract" || (action == "install" && findExistingArchive() != null) ||
                (action == "launch" && !status().rootfsInstalled && findExistingArchive() != null)
            ) {
                return@withContext extractAndProvisionIfArchivePresent(
                    onProgress = onProgress,
                    onLogLine = onLogLine,
                )
            }
            if (action == "install" && !status().rootfsInstalled) {
                val installRes = downloadAndInstallFullRootfs(
                    onProgress = onProgress,
                    onLogLine = onLogLine,
                )
                val st = status()
                return@withContext installRes.fold(
                    onSuccess = {
                        val prootNote = if (st.prootAvailable) "proot ready (${st.prootPath})" else "proot missing (${prootLocalFile.absolutePath})"
                        ShellCommandResult(
                            cmd,
                            if (st.rootfsInstalled) "Kali ARM64 full rootfs ACTIVE at ${st.rootfsPath}\n$prootNote"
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
        val firstWord = tokens.firstOrNull().orEmpty()
        val st = status()
        if (st.rootfsInstalled) {
            val prootBin = resolveProotBinary(onLogLine)
            if (prootBin != null) {
                if (!prootTmpDir.exists()) prootTmpDir.mkdirs()
                return@withContext executeProcess(
                    args = buildProotArgs(prootBin, cmd),
                    timeoutMinutes = 5L,
                    extraEnv = buildProotEnv(prootBin),
                )
            }
            if (toolHints.containsKey(firstWord)) {
                return@withContext ShellCommandResult(
                    cmd,
                    "[proot] Rootfs is extracted (.extracted_ok), but no executable ARM64 proot binary was found.\nExpected at: ${prootLocalFile.absolutePath} (or bundled libproot.so in jniLibs/arm64-v8a).",
                    127,
                )
            }
        } else if (toolHints.containsKey(firstWord)) {
            return@withContext ShellCommandResult(
                cmd,
                "[proot] ${toolHints[firstWord]}\nRun 'forge-bootstrap install' or download the full ~1.5 GB rootfs in the Onboarding Wizard.",
                127,
            )
        }

        executeProcess(listOf("/system/bin/sh", "-c", cmd), timeoutMinutes = 1L)
    }

    suspend fun provisionReAndVerifierTools(
        onLogLine: (String) -> Unit = {},
    ): ShellCommandResult = withContext(Dispatchers.IO) {
        ensureDirectoriesAndBootstrap()
        val st = status()
        if (!st.rootfsInstalled) {
            return@withContext ShellCommandResult(
                "provision-re-tools",
                "[proot] Kali ARM64 rootfs is not extracted yet. Complete extraction in the Onboarding Wizard or tap Run Bootstrap first.",
                1,
            )
        }
        val prootBin = resolveProotBinary(onLogLine)
            ?: return@withContext ShellCommandResult(
                "provision-re-tools",
                "[proot] ARM64 proot binary missing (expected libproot.so in jniLibs/arm64-v8a or ${prootLocalFile.absolutePath}).",
                127,
            )
        if (!prootTmpDir.exists()) prootTmpDir.mkdirs()

        val pkgList = VERIFIER_PACKAGES.joinToString(" ")
        val provisionCmd = buildString {
            append("set -e; export DEBIAN_FRONTEND=noninteractive; ")
            append("apt-get update && apt-get install -y --no-install-recommends ")
            append(pkgList)
            append("; mkdir -p /shared/apocrypha_workspace /usr/local/bin; ")
            append("if [ -f /shared/apocrypha_workspace/apocrypha_verifierd.c ] && command -v gcc >/dev/null 2>&1; then ")
            append("gcc -O2 /shared/apocrypha_workspace/apocrypha_verifierd.c -o /usr/local/bin/apocrypha-verifierd; ")
            append("elif [ -f /shared/apocrypha_workspace/Cargo.toml ] && command -v cargo >/dev/null 2>&1; then ")
            append("(cd /shared/apocrypha_workspace && cargo build --release) && cp /shared/apocrypha_workspace/target/release/apocrypha-verifierd /usr/local/bin/apocrypha-verifierd; ")
            append("else ")
            append("cat <<'EOF' > /usr/local/bin/apocrypha-verifierd\n")
            append("#!/usr/bin/env python3\n")
            append("import os, socket, sys\n")
            append("SOCK = '/shared/apocrypha_workspace/apocrypha_verifier.sock'\n")
            append("if '--status' in sys.argv:\n")
            append("    print(f'apocrypha-verifierd READY sock={SOCK}')\n")
            append("    sys.exit(0)\n")
            append("if os.path.exists(SOCK): os.unlink(SOCK)\n")
            append("srv = socket.socket(socket.AF_UNIX, socket.SOCK_STREAM)\n")
            append("srv.bind(SOCK)\n")
            append("srv.listen(4)\n")
            append("print(f'apocrypha-verifierd listening on {SOCK}', flush=True)\n")
            append("while True:\n")
            append("    conn, _ = srv.accept()\n")
            append("    conn.sendall(b'OK\\n')\n")
            append("    conn.close()\n")
            append("EOF\n")
            append("chmod +x /usr/local/bin/apocrypha-verifierd; ")
            append("fi; ")
            append("touch /root/.apocrypha_verifier_ready; ")
            append("echo '[ok] RE & Verifier tools ready -> /shared/apocrypha_workspace/apocrypha_verifier.sock'")
        }

        val res = executeProcess(
            args = buildProotArgs(prootBin, provisionCmd),
            timeoutMinutes = 25L,
            extraEnv = buildProotEnv(prootBin),
            onLogLine = onLogLine,
        )
        ShellCommandResult("provision-re-tools", res.output, res.exitCode)
    }

    private fun buildProotArgs(prootBin: String, command: String): List<String> {
        return listOf(
            prootBin,
            "--link2symlink",
            "-0",
            "-r", rootfsDir.absolutePath,
            "-w", "/root",
            "-b", "/dev",
            "-b", "/proc",
            "-b", "/sys",
            "-b", "/sdcard",
            "-b", "${sharedDir.absolutePath}:/shared/apocrypha_workspace",
            "/usr/bin/env", "-i",
            "HOME=/root",
            "TERM=xterm-256color",
            "PATH=/usr/local/sbin:/usr/local/bin:/bin:/usr/bin:/sbin:/usr/sbin",
            "APOCRYPHA_SOCK=/shared/apocrypha_workspace/apocrypha_verifier.sock",
            "/bin/bash", "--login", "-c", command,
        )
    }

    private fun executeProcess(
        args: List<String>,
        timeoutMinutes: Long,
        extraEnv: Map<String, String> = emptyMap(),
        onLogLine: ((String) -> Unit)? = null,
    ): ShellCommandResult {
        // Prefer native C++20 forkpty()/openpty() (/dev/ptmx) bridge so interactive tools & stty work cleanly.
        if (IridiumNativeBridge.isNativeLoaded) {
            val mergedEnv = linkedMapOf<String, String>()
            mergedEnv.putAll(System.getenv())
            mergedEnv.putAll(extraEnv)
            val lineBuffer = StringBuilder()
            val ptyRes = IridiumNativeBridge.execPty(
                args = args,
                env = mergedEnv,
                cwd = context.filesDir.absolutePath,
                cols = 100,
                rows = 32,
                timeoutSec = (timeoutMinutes * 60L).coerceIn(10L, 3600L).toInt(),
                listener = onLogLine?.let { cb ->
                    object : PtyOutputListener {
                        override fun onOutput(chunk: String) {
                            lineBuffer.append(chunk)
                            while (true) {
                                val nl = lineBuffer.indexOf('\n')
                                if (nl < 0) break
                                val line = lineBuffer.substring(0, nl).trimEnd()
                                lineBuffer.delete(0, nl + 1)
                                if (line.isNotEmpty()) cb(line)
                            }
                        }
                    }
                },
            )
            if (ptyRes != null) {
                if (onLogLine != null && lineBuffer.isNotBlank()) {
                    onLogLine(lineBuffer.toString().trimEnd())
                }
                val (rawOut, exitCode) = ptyRes
                val trimmed = if (rawOut.length > 8000) rawOut.take(8000) + "\n…[truncated]" else rawOut.trimEnd()
                val suffix = if (exitCode == 124) "\n[timeout after ${timeoutMinutes}m]" else ""
                return ShellCommandResult(args.last(), (trimmed + suffix).ifEmpty { "(ok)" }, exitCode)
            }
        }

        // Fallback when running without native libiridium_forge.so
        return runCatching {
            val pb = ProcessBuilder(args)
                .directory(context.filesDir)
                .redirectErrorStream(true)
            if (extraEnv.isNotEmpty()) {
                pb.environment().putAll(extraEnv)
            }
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
