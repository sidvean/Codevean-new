package com.sidvean.codevean.core.data.workspace

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.database.MatrixCursor
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.DocumentsContract.Root
import android.provider.DocumentsProvider
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import com.sidvean.codevean.BuildConfig
import com.sidvean.codevean.R
import java.io.File
import java.io.FileNotFoundException
import java.util.Locale

/**
 * Play-Store-safe Android [DocumentsProvider] exposing Codevean's local workspaces under
 * [WorkspaceFileManager.workspacesRoot] without requesting any external storage permissions.
 *
 * All document IDs are strictly canonically confined inside `workspacesRoot`. Any traversal (`..`),
 * null-byte injection, or symlink resolving outside `workspacesRoot` is rejected with
 * [SecurityException].
 */
class CodeveanDocumentsProvider : DocumentsProvider() {

    internal var overrideWorkspacesRoot: File? = null

    override fun onCreate(): Boolean = true

    override fun queryRoots(projection: Array<out String>?): Cursor {
        val result = MatrixCursor(projection?.takeIf { it.isNotEmpty() } ?: DEFAULT_ROOT_PROJECTION)
        val rootDir = runCatching { getCanonicalWorkspacesRoot() }.getOrNull()
        val appContext = context
        val title = appContext?.getString(R.string.app_name) ?: "Codevean"

        result.newRow().apply {
            add(Root.COLUMN_ROOT_ID, ROOT_ID)
            add(Root.COLUMN_DOCUMENT_ID, ROOT_DOC_ID)
            add(Root.COLUMN_TITLE, title)
            add(Root.COLUMN_ICON, R.mipmap.ic_launcher)
            add(
                Root.COLUMN_FLAGS,
                Root.FLAG_LOCAL_ONLY or
                    Root.FLAG_SUPPORTS_CREATE or
                    Root.FLAG_SUPPORTS_IS_CHILD
            )
            add(Root.COLUMN_MIME_TYPES, "*/*")
            add(Root.COLUMN_AVAILABLE_BYTES, rootDir?.usableSpace ?: 0L)
        }
        return result
    }

    override fun queryDocument(documentId: String?, projection: Array<out String>?): Cursor {
        val docId = documentId?.takeIf { it.isNotBlank() } ?: ROOT_DOC_ID
        val root = getCanonicalWorkspacesRoot()
        val file = resolveConfinedFile(root, docId)
        if (!file.exists()) {
            throw FileNotFoundException("Document not found: $docId")
        }
        val result = MatrixCursor(projection?.takeIf { it.isNotEmpty() } ?: DEFAULT_DOCUMENT_PROJECTION)
        includeFile(result, root, file)
        return result
    }

    override fun queryChildDocuments(
        parentDocumentId: String?,
        projection: Array<out String>?,
        sortOrder: String?
    ): Cursor {
        val parentId = parentDocumentId?.takeIf { it.isNotBlank() } ?: ROOT_DOC_ID
        val root = getCanonicalWorkspacesRoot()
        val parent = resolveConfinedFile(root, parentId)
        if (!parent.exists() || !parent.isDirectory) {
            throw FileNotFoundException("Directory not found: $parentId")
        }

        val result = MatrixCursor(projection?.takeIf { it.isNotEmpty() } ?: DEFAULT_DOCUMENT_PROJECTION)
        val children = parent.listFiles()
            .orEmpty()
            .sortedWith(compareBy<File>({ !it.isDirectory }, { it.name.lowercase(Locale.ROOT) }))

        for (child in children) {
            val canonicalChild = runCatching { child.canonicalFile }.getOrNull() ?: continue
            if (!isStrictlyInside(parent, canonicalChild) || !isStrictlyInside(root, canonicalChild)) {
                continue
            }
            includeFile(result, root, canonicalChild)
        }

        context?.contentResolver?.let { resolver ->
            result.setNotificationUri(
                resolver,
                DocumentsContract.buildChildDocumentsUri(DOCUMENTS_AUTHORITY, parentId)
            )
        }
        return result
    }

    override fun openDocument(
        documentId: String?,
        mode: String?,
        signal: CancellationSignal?
    ): ParcelFileDescriptor {
        val docId = documentId?.takeIf { it.isNotBlank() }
            ?: throw FileNotFoundException("Missing documentId")
        val root = getCanonicalWorkspacesRoot()
        val file = resolveConfinedFile(root, docId)
        if (file == root || file.isDirectory) {
            throw FileNotFoundException("Cannot open directory as stream: $docId")
        }

        val accessMode = ParcelFileDescriptor.parseMode(mode ?: "r")
        val isWriteMode = (
            accessMode and (
                ParcelFileDescriptor.MODE_WRITE_ONLY or
                    ParcelFileDescriptor.MODE_READ_WRITE or
                    ParcelFileDescriptor.MODE_CREATE or
                    ParcelFileDescriptor.MODE_TRUNCATE or
                    ParcelFileDescriptor.MODE_APPEND
                )
            ) != 0

        if (!file.exists() && !isWriteMode) {
            throw FileNotFoundException("Document not found: $docId")
        }
        if (isWriteMode) {
            file.parentFile?.mkdirs()
        }
        return ParcelFileDescriptor.open(file, accessMode)
    }

    override fun createDocument(
        parentDocumentId: String?,
        mimeType: String?,
        displayName: String?
    ): String {
        val parentId = parentDocumentId?.takeIf { it.isNotBlank() } ?: ROOT_DOC_ID
        val root = getCanonicalWorkspacesRoot()
        val parent = resolveConfinedFile(root, parentId)
        if (!parent.exists() || !parent.isDirectory) {
            throw FileNotFoundException("Parent directory not found: $parentId")
        }

        val validName = validateSingleSegmentName(displayName)
        val target = allocateUniqueChild(root, parent, validName)
        val isDirectory = mimeType == Document.MIME_TYPE_DIR

        val created = if (isDirectory) {
            target.mkdir()
        } else {
            target.createNewFile()
        }
        if (!created) {
            throw FileNotFoundException("Unable to create document: $validName")
        }

        notifyChildChange(parentId)
        return toDocumentId(root, target.canonicalFile)
    }

    override fun deleteDocument(documentId: String?) {
        val docId = documentId?.takeIf { it.isNotBlank() }
            ?: throw FileNotFoundException("Missing documentId")
        if (docId == ROOT_DOC_ID) {
            throw SecurityException("Cannot delete root directory")
        }

        val root = getCanonicalWorkspacesRoot()
        val target = resolveConfinedFile(root, docId)
        if (target == root || !isStrictlyInside(root, target)) {
            throw SecurityException("Access denied outside workspaces root: $docId")
        }
        if (!target.exists()) {
            throw FileNotFoundException("Document not found: $docId")
        }

        val parentId = target.parentFile?.canonicalFile?.let { parent ->
            if (parent == root || isStrictlyInside(root, parent)) {
                toDocumentId(root, parent)
            } else {
                ROOT_DOC_ID
            }
        } ?: ROOT_DOC_ID

        val deleted = if (target.isDirectory) {
            target.deleteRecursively()
        } else {
            target.delete()
        }
        if (!deleted) {
            throw FileNotFoundException("Unable to delete document: $docId")
        }
        notifyChildChange(parentId)
    }

    override fun renameDocument(documentId: String?, displayName: String?): String {
        val docId = documentId?.takeIf { it.isNotBlank() }
            ?: throw FileNotFoundException("Missing documentId")
        if (docId == ROOT_DOC_ID) {
            throw SecurityException("Cannot rename root directory")
        }

        val root = getCanonicalWorkspacesRoot()
        val source = resolveConfinedFile(root, docId)
        if (source == root || !isStrictlyInside(root, source)) {
            throw SecurityException("Access denied outside workspaces root: $docId")
        }
        if (!source.exists()) {
            throw FileNotFoundException("Document not found: $docId")
        }

        val newName = validateSingleSegmentName(displayName)
        val parent = source.parentFile?.canonicalFile
            ?: throw FileNotFoundException("Missing parent directory for: $docId")
        if (parent != root && !isStrictlyInside(root, parent)) {
            throw SecurityException("Parent escapes workspaces root")
        }

        val dest = File(parent, newName).canonicalFile
        if (!isStrictlyInside(root, dest) || !isStrictlyInside(parent, dest)) {
            throw SecurityException("Target name escapes confinement: $newName")
        }
        if (dest.exists()) {
            throw FileNotFoundException("A document named '$newName' already exists")
        }
        if (!source.renameTo(dest)) {
            throw FileNotFoundException("Unable to rename $docId to $newName")
        }

        notifyChildChange(toDocumentId(root, parent))
        return toDocumentId(root, dest)
    }

    override fun isChildDocument(parentDocumentId: String?, documentId: String?): Boolean {
        val parentId = parentDocumentId?.takeIf { it.isNotBlank() } ?: return false
        val childId = documentId?.takeIf { it.isNotBlank() } ?: return false
        return try {
            val root = getCanonicalWorkspacesRoot()
            val parent = resolveConfinedFile(root, parentId)
            val child = resolveConfinedFile(root, childId)
            parent.isDirectory && isStrictlyInside(parent, child)
        } catch (_: Throwable) {
            false
        }
    }

    private fun getCanonicalWorkspacesRoot(): File {
        val raw = overrideWorkspacesRoot ?: run {
            val ctx = context ?: throw FileNotFoundException("DocumentsProvider context unavailable")
            WorkspaceFileManager(ctx).workspacesRoot
        }
        if (!raw.exists()) {
            raw.mkdirs()
        }
        return raw.canonicalFile
    }

    private fun includeFile(cursor: MatrixCursor, canonicalRoot: File, canonicalFile: File) {
        val docId = toDocumentId(canonicalRoot, canonicalFile)
        val isRoot = docId == ROOT_DOC_ID
        val isDirectory = canonicalFile.isDirectory

        val flags = when {
            isRoot -> Document.FLAG_DIR_SUPPORTS_CREATE
            isDirectory -> {
                Document.FLAG_DIR_SUPPORTS_CREATE or
                    Document.FLAG_SUPPORTS_DELETE or
                    Document.FLAG_SUPPORTS_RENAME
            }
            else -> {
                Document.FLAG_SUPPORTS_WRITE or
                    Document.FLAG_SUPPORTS_DELETE or
                    Document.FLAG_SUPPORTS_RENAME
            }
        }

        val displayName = if (isRoot) {
            context?.getString(R.string.app_name) ?: "Codevean"
        } else {
            canonicalFile.name
        }

        cursor.newRow().apply {
            add(Document.COLUMN_DOCUMENT_ID, docId)
            add(Document.COLUMN_DISPLAY_NAME, displayName)
            add(Document.COLUMN_MIME_TYPE, detectMimeType(canonicalFile))
            add(Document.COLUMN_FLAGS, flags)
            add(Document.COLUMN_SIZE, if (isDirectory) 0L else canonicalFile.length())
            add(Document.COLUMN_LAST_MODIFIED, canonicalFile.lastModified())
        }
    }

    private fun notifyChildChange(parentDocId: String) {
        val resolver = context?.contentResolver ?: return
        resolver.notifyChange(
            DocumentsContract.buildChildDocumentsUri(DOCUMENTS_AUTHORITY, parentDocId),
            null,
            false
        )
    }

    private fun allocateUniqueChild(
        canonicalRoot: File,
        canonicalParent: File,
        validName: String
    ): File {
        val firstCandidate = File(canonicalParent, validName)
        val canonicalFirst = firstCandidate.canonicalFile
        if (!isStrictlyInside(canonicalRoot, canonicalFirst) ||
            !isStrictlyInside(canonicalParent, canonicalFirst)
        ) {
            throw SecurityException("Target escapes workspaces root: $validName")
        }
        if (!canonicalFirst.exists()) {
            return canonicalFirst
        }

        val dotIdx = validName.lastIndexOf('.')
        val stem = if (dotIdx > 0) validName.substring(0, dotIdx) else validName
        val ext = if (dotIdx > 0) validName.substring(dotIdx) else ""
        for (i in 1..1000) {
            val numberedName = "$stem ($i)$ext"
            val candidate = File(canonicalParent, numberedName).canonicalFile
            if (!isStrictlyInside(canonicalRoot, candidate) ||
                !isStrictlyInside(canonicalParent, candidate)
            ) {
                throw SecurityException("Target escapes workspaces root: $numberedName")
            }
            if (!candidate.exists()) {
                return candidate
            }
        }
        throw FileNotFoundException("Unable to allocate unique document name for: $validName")
    }

    companion object {
        const val DOCUMENTS_AUTHORITY = "${BuildConfig.APPLICATION_ID}.documents"
        const val ROOT_ID = "codevean_workspaces"
        const val ROOT_DOC_ID = "root"

        private val DEFAULT_ROOT_PROJECTION = arrayOf(
            Root.COLUMN_ROOT_ID,
            Root.COLUMN_MIME_TYPES,
            Root.COLUMN_FLAGS,
            Root.COLUMN_ICON,
            Root.COLUMN_TITLE,
            Root.COLUMN_DOCUMENT_ID,
            Root.COLUMN_AVAILABLE_BYTES
        )

        private val DEFAULT_DOCUMENT_PROJECTION = arrayOf(
            Document.COLUMN_DOCUMENT_ID,
            Document.COLUMN_MIME_TYPE,
            Document.COLUMN_DISPLAY_NAME,
            Document.COLUMN_LAST_MODIFIED,
            Document.COLUMN_FLAGS,
            Document.COLUMN_SIZE
        )

        internal val SOURCE_CODE_TEXT_EXTENSIONS = setOf(
            "c", "h", "cpp", "py", "kt", "kts", "java",
            "js", "ts", "json", "xml", "md", "yml", "yaml"
        )

        internal fun resolveConfinedFile(canonicalRoot: File, documentId: String): File {
            if (documentId == ROOT_DOC_ID) {
                return canonicalRoot
            }
            if (documentId.contains('\u0000') || documentId.isBlank()) {
                throw SecurityException("Invalid documentId")
            }
            val normalized = documentId.trim().replace('\\', '/').trimStart('/')
            if (normalized.isEmpty()) {
                return canonicalRoot
            }
            val segments = normalized.split('/')
            if (segments.any { it.isEmpty() || it == "." || it == ".." }) {
                throw SecurityException("Path traversal rejected in documentId: $documentId")
            }
            val candidate = File(canonicalRoot, normalized).canonicalFile
            if (!isStrictlyInside(canonicalRoot, candidate)) {
                throw SecurityException("Path escapes workspaces root: $documentId")
            }
            return candidate
        }

        internal fun toDocumentId(canonicalRoot: File, canonicalFile: File): String {
            if (canonicalFile == canonicalRoot) {
                return ROOT_DOC_ID
            }
            if (!isStrictlyInside(canonicalRoot, canonicalFile)) {
                throw SecurityException("File is outside workspaces root: ${canonicalFile.path}")
            }
            return canonicalFile.relativeTo(canonicalRoot).path.replace(File.separatorChar, '/')
        }

        internal fun isStrictlyInside(canonicalParent: File, canonicalChild: File): Boolean {
            val parentPrefix = canonicalParent.path.trimEnd(File.separatorChar) + File.separator
            return canonicalChild.path.startsWith(parentPrefix)
        }

        internal fun validateSingleSegmentName(rawDisplayName: String?): String {
            val cleaned = rawDisplayName?.trim().orEmpty()
            if (cleaned.isEmpty() ||
                cleaned == "." ||
                cleaned == ".." ||
                cleaned.contains('/') ||
                cleaned.contains('\\') ||
                cleaned.contains('\u0000')
            ) {
                throw SecurityException("Invalid document name: $rawDisplayName")
            }
            return cleaned
        }

        internal fun detectMimeType(file: File): String {
            if (file.isDirectory) {
                return Document.MIME_TYPE_DIR
            }
            val ext = file.name.substringAfterLast('.', "").lowercase(Locale.ROOT)
            if (ext.isEmpty()) {
                return "text/plain"
            }
            val mapped = runCatching {
                MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
            }.getOrNull()

            if (ext in SOURCE_CODE_TEXT_EXTENSIONS) {
                // Guard against Android mapping ".ts" to MPEG transport stream ("video/mp2ts")
                if (mapped.isNullOrBlank() || (ext == "ts" && mapped.startsWith("video/"))) {
                    return "text/plain"
                }
                return mapped
            }
            return mapped?.takeIf { it.isNotBlank() } ?: "application/octet-stream"
        }
    }
}

/**
 * Opens [targetFile] (project folder, subfolder, or individual file) in Android's system Files app
 * via [CodeveanDocumentsProvider] with zero extra storage permissions.
 *
 * Falls back to the Codevean documents root URI or [FileProvider] file viewer on OEM ROMs where
 * direct folder viewing is restricted, and invokes [onShowMessage] if no file manager can handle it.
 */
fun openInSystemFiles(
    context: Context,
    targetFile: File,
    workspacesRoot: File,
    onShowMessage: ((String) -> Unit)? = null
): Boolean {
    val candidates = buildOpenInSystemFilesIntents(
        context = context,
        targetFile = targetFile,
        workspacesRoot = workspacesRoot
    )
    for (intent in candidates) {
        try {
            context.startActivity(intent)
            return true
        } catch (_: ActivityNotFoundException) {
            // Try next fallback intent
        } catch (_: SecurityException) {
            // Try next fallback intent
        } catch (_: Throwable) {
            // Try next fallback intent
        }
    }
    onShowMessage?.invoke(context.getString(R.string.files_no_manager_installed))
    return false
}

internal fun buildOpenInSystemFilesIntents(
    context: Context,
    targetFile: File,
    workspacesRoot: File
): List<Intent> {
    val canonicalRoot = runCatching {
        if (!workspacesRoot.exists()) workspacesRoot.mkdirs()
        workspacesRoot.canonicalFile
    }.getOrElse { workspacesRoot.absoluteFile }

    val canonicalTarget = runCatching { targetFile.canonicalFile }.getOrElse { canonicalRoot }
    val resolvedTarget = when {
        canonicalTarget == canonicalRoot -> canonicalRoot
        CodeveanDocumentsProvider.isStrictlyInside(canonicalRoot, canonicalTarget) && canonicalTarget.exists() ->
            canonicalTarget
        canonicalTarget.parentFile?.let {
            val p = it.canonicalFile
            (p == canonicalRoot || CodeveanDocumentsProvider.isStrictlyInside(canonicalRoot, p)) && p.exists()
        } == true -> canonicalTarget.parentFile!!.canonicalFile
        else -> canonicalRoot
    }

    val authority = CodeveanDocumentsProvider.DOCUMENTS_AUTHORITY
    val grantFlags = Intent.FLAG_GRANT_READ_URI_PERMISSION or
        Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
        Intent.FLAG_ACTIVITY_NEW_TASK

    val docId = runCatching {
        CodeveanDocumentsProvider.toDocumentId(canonicalRoot, resolvedTarget)
    }.getOrDefault(CodeveanDocumentsProvider.ROOT_DOC_ID)

    val intents = mutableListOf<Intent>()

    if (resolvedTarget.isDirectory) {
        intents += Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(
                DocumentsContract.buildDocumentUri(authority, docId),
                Document.MIME_TYPE_DIR
            )
            addFlags(grantFlags)
        }
        intents += Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(
                DocumentsContract.buildRootUri(authority, CodeveanDocumentsProvider.ROOT_ID),
                Document.MIME_TYPE_DIR
            )
            addFlags(grantFlags)
        }
        intents += Intent(Intent.ACTION_VIEW, DocumentsContract.buildRootUri(authority, CodeveanDocumentsProvider.ROOT_ID)).apply {
            addFlags(grantFlags)
        }
    } else {
        val fileMime = CodeveanDocumentsProvider.detectMimeType(resolvedTarget)
        val fileProviderUri = runCatching {
            FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                resolvedTarget
            )
        }.getOrNull()
        if (fileProviderUri != null) {
            intents += Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(fileProviderUri, fileMime)
                addFlags(grantFlags)
            }
        }
        intents += Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(
                DocumentsContract.buildDocumentUri(authority, docId),
                fileMime
            )
            addFlags(grantFlags)
        }
        val parentDocId = runCatching {
            resolvedTarget.parentFile?.canonicalFile?.let {
                CodeveanDocumentsProvider.toDocumentId(canonicalRoot, it)
            }
        }.getOrNull() ?: CodeveanDocumentsProvider.ROOT_DOC_ID
        intents += Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(
                DocumentsContract.buildDocumentUri(authority, parentDocId),
                Document.MIME_TYPE_DIR
            )
            addFlags(grantFlags)
        }
        intents += Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(
                DocumentsContract.buildRootUri(authority, CodeveanDocumentsProvider.ROOT_ID),
                Document.MIME_TYPE_DIR
            )
            addFlags(grantFlags)
        }
    }

    return intents
}
