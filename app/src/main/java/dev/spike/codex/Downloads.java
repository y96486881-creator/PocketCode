package dev.spike.codex;

import android.content.*;
import android.database.Cursor;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore;

import java.io.*;
import java.nio.file.*;
import java.util.*;

/**
 * Publish only a validated, finished snapshot. Scoped storage does not require all-files access.
 */
final class Downloads {
    static final String RELATIVE = "Download/PocketCode/";

    static String name(String value) throws IOException {
        if (value == null
                || value.trim().isEmpty()
                || value.startsWith(".")
                || value.length() > 230
                || !value.equals(value.trim())
                || value.matches("(?s).*[\\p{Cntrl}\\\\/:*?\"<>|].*")
                || !J.clean(value).equals(value)
                || Workspaces.omit(value)) throw new IOException("文件名不适合导出");
        return value;
    }

    static File legacy(File downloads, File snapshot) throws IOException {
        File folder = WorkspaceBinding.parent(downloads);
        String n = name(snapshot.getName());
        int dot = n.lastIndexOf('.');
        String stem = dot < 0 ? n : n.substring(0, dot), ext = dot < 0 ? "" : n.substring(dot);
        for (int i = 1; i < 1000; i++) {
            File f = new File(folder, i == 1 ? n : stem + " (" + i + ")" + ext);
            if (!f.equals(f.getCanonicalFile()) || Files.isSymbolicLink(f.toPath()))
                throw new IOException("导出路径发生变化");
            boolean created = false;
            try (OutputStream out =
                    Files.newOutputStream(
                            f.toPath(),
                            StandardOpenOption.CREATE_NEW,
                            StandardOpenOption.WRITE,
                            LinkOption.NOFOLLOW_LINKS)) {
                created = true;
                if (Files.copy(snapshot.toPath(), out) != snapshot.length())
                    throw new IOException("复制不完整");
            } catch (FileAlreadyExistsException conflict) {
                continue;
            } catch (IOException failure) {
                if (created) Files.deleteIfExists(f.toPath());
                throw failure;
            }
            return f;
        }
        throw new IOException("同名成品过多，请更改文件名");
    }

    static final class Saved {
        final String path;
        final Uri uri;
        String cleanup = "";

        Saved(String file, Uri uri) {
            path = new File("/sdcard", RELATIVE + file).getPath();
            this.uri = uri;
        }

        Intent action(boolean install) {
            Intent i =
                    new Intent(install ? Intent.ACTION_VIEW : Intent.ACTION_SEND)
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            if (install) i.setDataAndType(uri, ApkInstallProvider.MIME);
            else i.setType(SingleFile.mime(path)).putExtra(Intent.EXTRA_STREAM, uri);
            i.setClipData(ClipData.newRawUri("output", uri));
            return install ? i : Intent.createChooser(i, "分享已导出文件");
        }
    }

    interface Publisher { Saved write(File snapshot) throws IOException; }

    static Saved publish(Context c, File root, File scratch, String rel, Set<String> keys,
                         ProjectRules autoDelete) throws IOException {
        boolean scoped=Build.VERSION.SDK_INT>=29;
        return export(root,scratch,rel,keys,autoDelete,!scoped,snap->{
            if (scoped) return Scoped.write(c.getContentResolver(), snap);
            if (!StorageAccess.granted(c)) throw new IOException("导出需要下载目录写入权限");
            File file = legacy(StorageAccess.downloads(), snap);
            return new Saved(file.getName(), OutputProvider.grant(c,snap));
        });
    }

    static Saved export(File root,File scratch,String rel,Set<String> keys,ProjectRules autoDelete,
                        boolean grantSnapshot,Publisher publisher) throws IOException {
        File source=WorkspaceFiles.resolve(root,rel);
        java.nio.file.attribute.BasicFileAttributes before=WorkspaceMove.attrs(source);
        File snap=SingleFile.freeze(root,scratch,rel,keys);
        boolean keep=false;
        try {
            name(snap.getName());
            Saved saved=publisher.write(snap);
            keep=grantSnapshot;
            if (autoDelete!=null && rel.startsWith("out/") && root.equals(autoDelete.root)) {
                saved.cleanup="原件受保护或已变化，已保留";
                try {
                    if (autoDelete.writable(rel) && WorkspaceMove.same(before,WorkspaceMove.attrs(source))
                            && identical(source,snap) && autoDelete.writable(rel)
                            && WorkspaceMove.same(before,WorkspaceMove.attrs(source))) {
                        Files.delete(source.toPath());
                        saved.cleanup="已删除原件 · "+before.size()+" B";
                    }
                } catch (IOException | SecurityException refused) {
                    saved.cleanup="未能删除原件，请检查文件";
                }
            }
            return saved;
        } finally {
            if (!keep) Workspaces.purgeStage(snap.getParentFile());
        }
    }

    private static boolean identical(File source,File snap) throws IOException {
        try (DataInputStream a=new DataInputStream(Files.newInputStream(source.toPath(),LinkOption.NOFOLLOW_LINKS));
             InputStream b=Files.newInputStream(snap.toPath(),LinkOption.NOFOLLOW_LINKS)) {
            byte[] x=new byte[65536], y=new byte[x.length];
            for (int n;(n=b.read(y))!=-1;) {
                a.readFully(x,0,n);
                for(int i=0;i<n;i++) if(x[i]!=y[i]) return false;
            }
            return a.read()==-1;
        }
    }

    private static final class Scoped {
        static Saved write(ContentResolver r, File f) throws IOException {
            ContentValues v = new ContentValues();
            v.put(MediaStore.MediaColumns.DISPLAY_NAME, f.getName());
            v.put(MediaStore.MediaColumns.RELATIVE_PATH, RELATIVE);
            v.put(MediaStore.MediaColumns.MIME_TYPE, SingleFile.mime(f.getName()));
            v.put(MediaStore.MediaColumns.IS_PENDING, 1);
            Uri uri = r.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
            if (uri == null) throw new IOException("无法创建下载文件");
            boolean published = false;
            try {
                try (OutputStream out = r.openOutputStream(uri, "w")) {
                    if (out == null || Files.copy(f.toPath(), out) != f.length())
                        throw new IOException("导出未完成");
                }
                String actual;
                try (Cursor cur =
                        r.query(
                                uri,
                                new String[] {
                                    MediaStore.MediaColumns.DISPLAY_NAME,
                                    MediaStore.MediaColumns.RELATIVE_PATH
                                },
                                null,
                                null,
                                null)) {
                    if (cur == null || !cur.moveToFirst() || !RELATIVE.equals(cur.getString(1)))
                        throw new IOException("无法确认导出目录");
                    actual = name(cur.getString(0));
                }
                v.clear();
                v.put(MediaStore.MediaColumns.IS_PENDING, 0);
                if (r.update(uri, v, null, null) != 1) throw new IOException("系统未能发布文件");
                published = true;
                return new Saved(actual, uri);
            } finally {
                if (!published) r.delete(uri, null, null);
            }
        }
    }
}
