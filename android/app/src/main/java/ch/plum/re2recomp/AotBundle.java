package ch.plum.re2recomp;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.regex.Pattern;

/** Import machine code only from a bundle the user generated with the matching PC tool.
 * Keep it outside external storage and cloud backup. Native loading additionally
 * checks the executable code hash, PE size, CPU caps, ordering mode and cache ABI. */
final class AotBundle {
    private static final Pattern NAME = Pattern.compile(
            "re2jit-v4-aarch64-aot-c[0-7]-t3-[0-9a-f]{16}\\.bin");
    private static final long MAX_BYTES = 4L * 1024 * 1024 * 1024;

    private AotBundle() {}
    static File directory(Context context) {
        return new File(context.getNoBackupFilesDir(), "aot");
    }
    static boolean ready(Context context) {
        File[] files = directory(context).listFiles();
        if (files == null) return false;
        for (File f : files)
            if (f.isFile() && NAME.matcher(f.getName()).matches() && f.length() > 48) return true;
        return false;
    }

    static String importUri(Context context, Uri uri) throws IOException {
        String name = null;
        try (Cursor c = context.getContentResolver().query(uri,
                new String[] {OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) name = c.getString(0);
        }
        if (name == null || !NAME.matcher(name).matches())
            throw new IOException(context.getString(R.string.aot_invalid_name));
        File dir = directory(context);
        if (!dir.isDirectory() && !dir.mkdirs())
            throw new IOException(context.getString(R.string.aot_storage_error));
        File temp = File.createTempFile("import-", ".tmp", dir);
        File dest = new File(dir, name);
        try {
            long count;
            try (InputStream in = context.getContentResolver().openInputStream(uri);
                 FileOutputStream out = new FileOutputStream(temp)) {
                if (in == null) throw new IOException(context.getString(R.string.aot_invalid_bundle));
                byte[] header = new byte[24];
                int offset = 0;
                while (offset < header.length) {
                    int n = in.read(header, offset, header.length - offset);
                    if (n <= 0) throw new IOException(context.getString(R.string.aot_invalid_bundle));
                    offset += n;
                }
                byte[] magic = { 'R','E','2','J','I','T','0','4', 4,0,0,0 };
                for (int i = 0; i < magic.length; i++)
                    if (header[i] != magic[i])
                        throw new IOException(context.getString(R.string.aot_invalid_bundle));
                out.write(header);
                count = header.length;
                byte[] buffer = new byte[256 * 1024];
                int n;
                while ((n = in.read(buffer)) != -1) {
                    count += n;
                    if (count > MAX_BYTES)
                        throw new IOException(context.getString(R.string.aot_too_large));
                    out.write(buffer, 0, n);
                }
                out.getFD().sync();
            }
            if (count <= 48) throw new IOException(context.getString(R.string.aot_invalid_bundle));
            Files.move(temp.toPath(), dest.toPath(), StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
            File[] old = dir.listFiles();
            if (old != null) for (File f : old)
                if (!f.equals(dest) && NAME.matcher(f.getName()).matches()) f.delete();
            return name;
        } finally {
            if (temp.exists()) temp.delete();
        }
    }
}
