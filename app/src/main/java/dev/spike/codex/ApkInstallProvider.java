package dev.spike.codex;

import android.content.*;
import android.database.*;
import android.net.Uri;
import android.os.*;
import android.provider.OpenableColumns;
import android.system.*;

import java.io.*;
import java.util.*;

/** One short-lived read capability. Android also enforces the non-exported provider's URI grant. */
public final class ApkInstallProvider extends ContentProvider {
    static final String MIME = "application/vnd.android.package-archive";
    private static volatile Grant active;

    private static final class Grant {
        final File root;
        final String path;
        final Uri uri;
        final long expires = SystemClock.elapsedRealtime() + 600000;
        final long size, modified;

        Grant(Context c, File root, String path) throws IOException {
            File f = ApkFile.checked(root, path, "r");
            this.root = root;
            this.path = path;
            size = f.length();
            modified = f.lastModified();
            uri =
                    new Uri.Builder()
                            .scheme("content")
                            .authority(c.getPackageName() + ".install")
                            .appendPath(UUID.randomUUID().toString())
                            .appendPath("out")
                            .appendPath(f.getName())
                            .build();
        }

        File check(Uri u, String mode) throws IOException {
            if (active != this || !uri.equals(u) || SystemClock.elapsedRealtime() >= expires)
                throw new FileNotFoundException();
            File f = ApkFile.checked(root, path, mode);
            if (f.length() != size || f.lastModified() != modified)
                throw new FileNotFoundException();
            return f;
        }
    }

    static void clear() {
        active = null;
    }

    static Intent view(Context c, File root, String path) throws IOException {
        Grant g = new Grant(c, root, path);
        active = g;
        Intent i =
                new Intent(Intent.ACTION_VIEW)
                        .setDataAndType(g.uri, MIME)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        i.setClipData(ClipData.newRawUri("apk", g.uri));
        return i;
    }

    public boolean onCreate() {
        return true;
    }

    public String getType(Uri u) {
        return MIME;
    }

    public ParcelFileDescriptor openFile(Uri u, String mode) throws FileNotFoundException {
        Grant g = active;
        if (g == null) throw new FileNotFoundException();
        try {
            File f = g.check(u, mode);
            FileDescriptor fd =
                    Os.open(
                            f.getPath(),
                            OsConstants.O_RDONLY
                                    | OsConstants.O_NOFOLLOW
                                    | OsConstants.O_NONBLOCK
                                    | OsConstants.O_CLOEXEC,
                            0);
            try {
                StructStat got = Os.fstat(fd);
                StructStat want = Os.lstat(g.check(u, mode).getPath());
                if (!OsConstants.S_ISREG(got.st_mode)
                        || want.st_dev != got.st_dev
                        || want.st_ino != got.st_ino
                        || got.st_nlink != 1
                        || got.st_size != g.size) throw new FileNotFoundException();
                ParcelFileDescriptor out = ParcelFileDescriptor.dup(fd);
                try {
                    if (!f.getPath().equals(Os.readlink("/proc/self/fd/" + out.getFd())))
                        throw new FileNotFoundException();
                    return out;
                } catch (Exception ex) {
                    out.close();
                    throw ex;
                }
            } finally {
                Os.close(fd);
            }
        } catch (Exception e) {
            throw new FileNotFoundException("安装文件已变更或不可用");
        }
    }

    public Cursor query(
            Uri u, String[] projection, String selection, String[] values, String order) {
        try {
            Grant g = active;
            if (g == null) return null;
            File f = g.check(u, "r");
            String[] cols =
                    projection != null
                            ? projection
                            : new String[] {OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};
            MatrixCursor result = new MatrixCursor(cols);
            MatrixCursor.RowBuilder row = result.newRow();
            for (String col : cols)
                row.add(
                        OpenableColumns.DISPLAY_NAME.equals(col)
                                ? f.getName()
                                : OpenableColumns.SIZE.equals(col)
                                        ? Long.valueOf(f.length())
                                        : null);
            return result;
        } catch (IOException ex) {
            return null;
        }
    }

    public Uri insert(Uri u, ContentValues v) {
        throw new UnsupportedOperationException();
    }

    public int update(Uri u, ContentValues v, String s, String[] a) {
        throw new UnsupportedOperationException();
    }

    public int delete(Uri u, String s, String[] a) {
        throw new UnsupportedOperationException();
    }
}
