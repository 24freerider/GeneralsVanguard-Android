package org.generalsvanguard.android;

import android.content.ContentResolver;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;

/** A user-owned folder for the publisher ZIPs, separate from the installed game data. */
final class VanguardPackStorage {
    private final ContentResolver resolver;
    private final Uri directory;
    private final Uri children;

    VanguardPackStorage(ContentResolver resolver, Uri tree) {
        this.resolver = resolver;
        String root = DocumentsContract.getTreeDocumentId(tree);
        directory = DocumentsContract.buildDocumentUriUsingTree(tree, root);
        children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, root);
    }

    Path restore(VanguardDownloader.Artifact artifact, Path staging,
            VanguardDownloader.Progress progress) throws IOException {
        Uri file = find(cacheName(artifact));
        if (file == null) {
            file = find(artifact.name);
        }
        if (file == null) {
            return null;
        }
        try (InputStream input = resolver.openInputStream(file)) {
            if (input == null) {
                throw new IOException("Cannot open " + artifact.name);
            }
            return VanguardDownloader.copyVerified(input, artifact, staging, progress);
        }
    }

    void save(VanguardDownloader.Artifact artifact, Path source) throws IOException {
        String name = cacheName(artifact);
        Uri file = find(name);
        if (file == null) {
            file = DocumentsContract.createDocument(resolver, directory, "application/zip", name);
        }
        if (file == null) {
            throw new IOException("Cannot create " + name);
        }
        try (OutputStream output = resolver.openOutputStream(file, "wt")) {
            if (output == null) {
                throw new IOException("Cannot write " + name);
            }
            Files.copy(source, output);
        }
    }

    private static String cacheName(VanguardDownloader.Artifact artifact) {
        // Keep downloaded copies separate from any ZIPs the player placed here.
        return "Vanguard-cache-" + artifact.hash + "-" + artifact.name;
    }

    private Uri find(String name) throws IOException {
        String[] columns = {Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE};
        try (Cursor rows = resolver.query(children, columns, null, null, null)) {
            if (rows == null) {
                throw new IOException("Cannot list the Vanguard ZIP folder.");
            }
            while (rows.moveToNext()) {
                if (name.equals(rows.getString(1)) && !Document.MIME_TYPE_DIR.equals(rows.getString(2))) {
                    return DocumentsContract.buildDocumentUriUsingTree(directory, rows.getString(0));
                }
            }
        }
        return null;
    }
}
