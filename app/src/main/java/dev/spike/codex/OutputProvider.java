package dev.spike.codex;

import android.content.*;
import android.database.*;
import android.net.Uri;
import android.os.*;
import android.provider.OpenableColumns;

import java.io.*;
import java.nio.file.Files;
import java.util.*;

/** Shares a frozen private copy, never a caller-supplied project path. */
public final class OutputProvider extends ContentProvider {
    private static final Map<Uri, File> grants = new HashMap<>();

    static Uri grant(Context c, File snapshot) {
        Uri uri =
                new Uri.Builder()
                        .scheme("content")
                        .authority(c.getPackageName() + ".output")
                        .appendPath(UUID.randomUUID().toString())
                        .appendPath(snapshot.getName())
                        .build();
        synchronized (grants) {
            grants.put(uri, snapshot);
        }
        new Handler(Looper.getMainLooper())
                .postDelayed(
                        () -> {
                            synchronized (grants) {
                                grants.remove(uri);
                            }
                            c.revokeUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
                            snapshot.delete();
                            snapshot.getParentFile().delete();
                        },
                        600000);
        return uri;
    }

    static Intent share(Context c, File snapshot) {
        Uri uri = grant(c, snapshot);
        Intent send =
                new Intent(Intent.ACTION_SEND)
                        .setType(SingleFile.mime(snapshot.getName()))
                        .putExtra(Intent.EXTRA_STREAM, uri)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        send.setClipData(ClipData.newRawUri("output", uri));
        return Intent.createChooser(send, "分享产物");
    }

    private static File lookup(Uri uri) {
        synchronized (grants) {
            return grants.get(uri);
        }
    }

    public boolean onCreate() {
        return true;
    }

    public String getType(Uri u) {
        File f = lookup(u);
        return f == null ? null : SingleFile.mime(f.getName());
    }

    public ParcelFileDescriptor openFile(Uri u, String mode) throws FileNotFoundException {
        File f = lookup(u);
        try {
            if (!"r".equals(mode)
                    || f == null
                    || !f.equals(f.getCanonicalFile())
                    || !f.isFile()
                    || Files.isSymbolicLink(f.toPath())) throw new FileNotFoundException();
            return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY);
        } catch (IOException e) {
            throw new FileNotFoundException();
        }
    }

    public Cursor query(Uri u, String[] projection, String where, String[] args, String order) {
        File f = lookup(u);
        if (f == null) return null;
        String[] columns =
                projection != null
                        ? projection
                        : new String[] {OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};
        MatrixCursor cursor = new MatrixCursor(columns);
        MatrixCursor.RowBuilder row = cursor.newRow();
        for (String col : columns)
            row.add(
                    OpenableColumns.DISPLAY_NAME.equals(col)
                            ? f.getName()
                            : OpenableColumns.SIZE.equals(col) ? Long.valueOf(f.length()) : null);
        return cursor;
    }

    public Uri insert(Uri u, ContentValues v) {
        throw new UnsupportedOperationException();
    }

    public int update(Uri u, ContentValues v, String w, String[] a) {
        throw new UnsupportedOperationException();
    }

    public int delete(Uri u, String w, String[] a) {
        throw new UnsupportedOperationException();
    }
}
