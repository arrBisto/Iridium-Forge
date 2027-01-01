package com.arrbisto.iridiumforge.core

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import java.io.File
import java.util.Locale

data class GgufModelItem(
    val name: String,
    val uriString: String,
    val sizeBytes: Long,
) {
    val sizeLabel: String
        get() {
            if (sizeBytes <= 0L) return "GGUF"
            val mb = sizeBytes / (1024.0 * 1024.0)
            return if (mb >= 1024.0) {
                String.format(Locale.US, "%.2f GB", mb / 1024.0)
            } else {
                String.format(Locale.US, "%.0f MB", mb)
            }
        }
}

object GgufModelScanner {
    private const val PREFERRED_PRIMARY = "Qwen2.5-Coder-7B-Instruct-Q4_K_M.gguf"
    private const val PREFERRED_DRAFT = "qwen2.5-0.5b-Q8_0.gguf"

    fun scanModelsFolder(context: Context, treeUriString: String): List<GgufModelItem> {
        if (treeUriString.isBlank()) return scanAppPrivateStorage(context)

        val collected = mutableListOf<GgufModelItem>()
        runCatching {
            val treeUri = Uri.parse(treeUriString)
            val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
            scanDocumentDir(context, treeUri, rootDocId, depth = 0, out = collected)
        }
        if (collected.isEmpty()) {
            collected.addAll(scanAppPrivateStorage(context))
        }
        return collected
            .distinctBy { it.uriString }
            .sortedByDescending { it.sizeBytes }
    }

    private fun scanDocumentDir(
        context: Context,
        treeUri: Uri,
        parentDocId: String,
        depth: Int,
        out: MutableList<GgufModelItem>,
    ) {
        if (depth > 2) return
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
        )
        context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
            val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val sizeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
            val mimeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)

            while (cursor.moveToNext()) {
                val docId = if (idIdx >= 0 && !cursor.isNull(idIdx)) cursor.getString(idIdx) else continue
                val name = if (nameIdx >= 0 && !cursor.isNull(nameIdx)) cursor.getString(nameIdx) else continue
                val size = if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) cursor.getLong(sizeIdx) else 0L
                val mime = if (mimeIdx >= 0 && !cursor.isNull(mimeIdx)) cursor.getString(mimeIdx) else ""

                if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                    scanDocumentDir(context, treeUri, docId, depth + 1, out)
                } else if (name.endsWith(".gguf", ignoreCase = true)) {
                    val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                    out.add(GgufModelItem(name = name, uriString = docUri.toString(), sizeBytes = size))
                }
            }
        }
    }

    fun scanAppPrivateStorage(context: Context): List<GgufModelItem> {
        val found = mutableListOf<GgufModelItem>()
        val roots = listOfNotNull(context.filesDir, context.getExternalFilesDir(null))
        roots.forEach { dir ->
            dir.walkTopDown()
                .maxDepth(3)
                .filter { it.isFile && it.name.endsWith(".gguf", ignoreCase = true) }
                .forEach { file ->
                    found.add(
                        GgufModelItem(
                            name = file.name,
                            uriString = Uri.fromFile(File(file.absolutePath)).toString(),
                            sizeBytes = file.length(),
                        ),
                    )
                }
        }
        return found.distinctBy { it.uriString }.sortedByDescending { it.sizeBytes }
    }

    fun pickDefaultPrimary(models: List<GgufModelItem>, persistedUri: String = ""): GgufModelItem? {
        if (models.isEmpty()) return null
        if (persistedUri.isNotBlank()) {
            models.firstOrNull { it.uriString == persistedUri }?.let { return it }
        }
        models.firstOrNull { it.name.equals(PREFERRED_PRIMARY, ignoreCase = true) }?.let { return it }
        models.filter { it.name.contains("coder", ignoreCase = true) }
            .maxByOrNull { it.sizeBytes }
            ?.let { return it }
        models.filterNot {
            val n = it.name.lowercase(Locale.US)
            n.contains("0.5b") || n.contains("draft") || n.contains("mmproj")
        }.maxByOrNull { it.sizeBytes }?.let { return it }
        return models.first()
    }

    private val PARAM_BILLIONS_REGEX = Regex("(?<![a-z0-9])(\\d+(?:\\.\\d+)?)\\s*b(?![a-z0-9])", RegexOption.IGNORE_CASE)

    fun detectModelFamily(name: String): String? {
        val norm = name.lowercase(Locale.US)
            .replace('_', '-')
            .replace(Regex("\\s+"), "-")
        return when {
            norm.contains("qwen3.5") || norm.contains("qwen3-5") || norm.contains("qwen35") -> "qwen3.5"
            norm.contains("qwen2.5") || norm.contains("qwen2-5") || norm.contains("qwen25") -> "qwen2.5"
            norm.contains("gemma-4") || norm.contains("gemma4") -> "gemma-4"
            norm.contains("llama-3") || norm.contains("llama3") -> "llama-3"
            norm.contains("deepseek") -> "deepseek"
            norm.contains("mistral") -> "mistral"
            norm.contains(Regex("(?<![a-z0-9])phi(?:-?\\d+)?(?![a-z0-9])")) -> "phi"
            else -> null
        }
    }

    fun detectParamBillions(name: String): Float? {
        val match = PARAM_BILLIONS_REGEX.find(name) ?: return null
        return match.groupValues.getOrNull(1)?.toFloatOrNull()
    }

    private fun isValidDraftForPrimary(primary: GgufModelItem, candidate: GgufModelItem): Boolean {
        if (candidate.uriString == primary.uriString) return false
        val candLower = candidate.name.lowercase(Locale.US)
        if (candLower.contains("mmproj")) return false

        val primaryFamily = detectModelFamily(primary.name) ?: return false
        val candFamily = detectModelFamily(candidate.name) ?: return false
        if (candFamily != primaryFamily) return false

        val candParams = detectParamBillions(candidate.name)
        if (candParams != null) {
            return candParams <= 2.0f
        }
        return candLower.contains("draft") &&
            candidate.sizeBytes > 0L &&
            primary.sizeBytes > 0L &&
            candidate.sizeBytes < primary.sizeBytes / 2L
    }

    fun pickDefaultDraft(
        models: List<GgufModelItem>,
        primaryUri: String,
        persistedUri: String = "",
    ): GgufModelItem? {
        val primary = models.firstOrNull { it.uriString == primaryUri } ?: return null
        val compatible = models.filter { isValidDraftForPrimary(primary, it) }
        if (compatible.isEmpty()) return null
        if (persistedUri.isNotBlank()) {
            compatible.firstOrNull { it.uriString == persistedUri }?.let { return it }
        }
        compatible.firstOrNull { it.name.equals(PREFERRED_DRAFT, ignoreCase = true) }?.let { return it }
        return compatible.minByOrNull { detectParamBillions(it.name) ?: Float.MAX_VALUE }
    }

    fun formatFolderLabel(treeUriString: String): String {
        if (treeUriString.isBlank()) return "No folder selected"
        val uri = runCatching { Uri.parse(treeUriString) }.getOrNull() ?: return treeUriString
        val docId = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull()
        return if (!docId.isNullOrBlank()) {
            docId.substringAfter(':', docId)
        } else {
            uri.lastPathSegment ?: treeUriString
        }
    }

    fun resolveRealPath(context: Context, uri: Uri): String? {
        if (uri.scheme.equals("file", ignoreCase = true)) {
            val path = uri.path ?: return null
            val f = File(path)
            return if (f.exists() && f.isFile && f.canRead()) f.absolutePath else null
        }
        if (!uri.scheme.equals("content", ignoreCase = true)) return null

        val authority = uri.authority.orEmpty()
        if (authority == "com.android.externalstorage.documents") {
            val docId = runCatching { DocumentsContract.getDocumentId(uri) }.getOrNull()
                ?: runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull()
            if (!docId.isNullOrBlank()) {
                val sep = docId.indexOf(':')
                val type = if (sep >= 0) docId.substring(0, sep) else docId
                val rel = if (sep >= 0) docId.substring(sep + 1).trimStart('/') else ""
                if (type.equals("primary", ignoreCase = true)) {
                    val primaryRoot = android.os.Environment.getExternalStorageDirectory()
                    val candidate = if (rel.isNotEmpty()) File(primaryRoot, rel) else primaryRoot
                    if (candidate.exists() && candidate.isFile && candidate.canRead()) {
                        return candidate.absolutePath
                    }
                    // Direct fallback check under canonical /storage/emulated/0
                    val emulated = if (rel.isNotEmpty()) File("/storage/emulated/0", rel) else File("/storage/emulated/0")
                    if (emulated.exists() && emulated.isFile && emulated.canRead()) {
                        return emulated.absolutePath
                    }
                } else {
                    // Secondary SD / USB volume UUID mapping
                    val storageCandidate = if (rel.isNotEmpty()) File("/storage/$type", rel) else File("/storage/$type")
                    if (storageCandidate.exists() && storageCandidate.isFile && storageCandidate.canRead()) {
                        return storageCandidate.absolutePath
                    }
                    context.getExternalFilesDirs(null).filterNotNull().forEach { appDir ->
                        val abs = appDir.absolutePath
                        val marker = "/Android/"
                        val idx = abs.indexOf(marker)
                        if (idx > 0) {
                            val volRoot = abs.substring(0, idx)
                            if (volRoot.endsWith("/$type", ignoreCase = true)) {
                                val f = File(volRoot, rel)
                                if (f.exists() && f.isFile && f.canRead()) return f.absolutePath
                            }
                        }
                    }
                }
            }
        } else if (authority == "com.android.providers.downloads.documents") {
            val docId = runCatching { DocumentsContract.getDocumentId(uri) }.getOrNull()
            if (!docId.isNullOrBlank() && docId.startsWith("raw:")) {
                val rawFile = File(docId.removePrefix("raw:"))
                if (rawFile.exists() && rawFile.isFile && rawFile.canRead()) {
                    return rawFile.absolutePath
                }
            }
        }

        // Last-resort _data column lookup
        return runCatching {
            context.contentResolver.query(uri, arrayOf("_data"), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex("_data")
                    if (idx >= 0 && !c.isNull(idx)) {
                        val path = c.getString(idx)
                        if (!path.isNullOrBlank()) {
                            val f = File(path)
                            if (f.exists() && f.isFile && f.canRead()) return@use f.absolutePath
                        }
                    }
                }
                null
            }
        }.getOrNull()
    }
}
