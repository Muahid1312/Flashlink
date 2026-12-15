package com.flashlink.app

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract

/** Browse only a tree explicitly granted by the user, without filesystem paths. */
internal object GrantedFolderLibrary {
    const val PREFS = "flashlink-library"
    const val TREE = "tree"
    fun root(context: Context): Uri? {
        val value = context.getSharedPreferences(PREFS,0).getString(TREE,null) ?: return null
        val uri = Uri.parse(value)
        return uri.takeIf { context.contentResolver.persistedUriPermissions.any { grant -> grant.uri == uri && grant.isReadPermission } }
    }
    fun documentRoot(tree: Uri): Uri = DocumentsContract.buildDocumentUriUsingTree(tree,DocumentsContract.getTreeDocumentId(tree))
    fun list(context: Context, value: String?, offset: Int): Map<String,Any?> {
        require(offset in 0..100000)
        val tree = root(context) ?: return mapOf("granted" to false,"items" to emptyList<Any>(),"more" to false)
        val parent = value?.let(Uri::parse) ?: documentRoot(tree)
        require(parent.authority == tree.authority && DocumentsContract.isTreeUri(parent) &&
            DocumentsContract.getTreeDocumentId(parent) == DocumentsContract.getTreeDocumentId(tree)) { "Folder is outside the granted tree" }
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree,DocumentsContract.getDocumentId(parent))
        val columns = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID,DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,DocumentsContract.Document.COLUMN_SIZE)
        val rows = mutableListOf<Map<String,Any?>>()
        var seen = 0
        context.contentResolver.query(children,columns,null,null,null)?.use { c ->
            while(c.moveToNext()) {
                val id = c.getString(0) ?: continue
                val name = c.getString(1) ?: continue
                val mime = c.getString(2) ?: "application/octet-stream"
                if(seen++ < offset) continue
                rows.add(mapOf("uri" to DocumentsContract.buildDocumentUriUsingTree(tree,id).toString(),
                    "name" to name,"mimeType" to mime,"bytes" to if(c.isNull(3)) null else c.getLong(3).takeIf { it >= 0 },
                    "folder" to (mime == DocumentsContract.Document.MIME_TYPE_DIR)))
                if(rows.size > DeviceLibrary.PAGE) break
            }
        }
        return mapOf("granted" to true,"root" to documentRoot(tree).toString(),"items" to rows.take(DeviceLibrary.PAGE),"more" to (rows.size > DeviceLibrary.PAGE))
    }
}
