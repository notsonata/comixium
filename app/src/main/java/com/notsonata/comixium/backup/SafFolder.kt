package com.notsonata.comixium.backup

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract

/**
 * A folder the user picked (Android's folder picker), kept across restarts. Backups go there, so
 * they outlive the app: uninstalling Comixium or clearing its data leaves them.
 */
object SafFolder {

    /** Keeps access to [tree] after a restart; false if Android didn't allow it. */
    fun keep(context: Context, tree: Uri): Boolean = runCatching {
        context.contentResolver.takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        true
    }.getOrDefault(false)

    /** Lets go of [tree] (another folder was picked). */
    fun release(context: Context, tree: Uri) {
        runCatching { context.contentResolver.releasePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
    }

    /** Whether the app can still write there (the folder may have been deleted, or access taken back). */
    fun usable(context: Context, tree: Uri): Boolean =
        context.contentResolver.persistedUriPermissions.any { it.uri == tree && it.isWritePermission } &&
            runCatching { context.contentResolver.query(root(tree), arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID), null, null, null)?.use { it.count > 0 } }.getOrNull() == true

    /** "Documents/Comixium" for a folder on the phone, else the folder's name. */
    fun label(context: Context, tree: Uri): String {
        val id = runCatching { DocumentsContract.getTreeDocumentId(tree) }.getOrNull().orEmpty()
        if (id.startsWith("primary:")) return id.removePrefix("primary:").ifBlank { "Phone storage" }
        return runCatching {
            context.contentResolver.query(root(tree), arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull() ?: id.substringAfter(':').ifBlank { "the chosen folder" }
    }

    /** The files in the folder: name -> address. */
    fun files(context: Context, tree: Uri): Map<String, Uri> {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val out = LinkedHashMap<String, Uri>()
        context.contentResolver.query(
            children,
            arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME),
            null, null, null,
        )?.use { c ->
            while (c.moveToNext()) {
                val name = c.getString(1) ?: continue
                out[name] = DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0))
            }
        }
        return out
    }

    /** A new file [name] in the folder, or null. */
    fun create(context: Context, tree: Uri, mime: String, name: String): Uri? =
        runCatching { DocumentsContract.createDocument(context.contentResolver, root(tree), mime, name) }.getOrNull()

    fun delete(context: Context, file: Uri): Boolean =
        runCatching { DocumentsContract.deleteDocument(context.contentResolver, file) }.getOrDefault(false)

    private fun root(tree: Uri): Uri = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
}
