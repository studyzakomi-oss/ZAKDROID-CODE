package tech.zakomi.zakdroid.ui.explorer

import android.net.Uri
import android.provider.DocumentsContract
import androidx.core.net.toUri

object SafTree {
    /** The tree URI of a SAF folder's root document key, to open the folder picker right at that folder. */
    fun treeUriOf(documentKey: String): Uri? = runCatching {
        val uri = documentKey.toUri()
        DocumentsContract.buildTreeDocumentUri(uri.authority, DocumentsContract.getTreeDocumentId(uri))
    }.getOrNull()
}
