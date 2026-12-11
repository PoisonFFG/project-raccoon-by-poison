package ch.plum.re2recomp;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * User-imported DXVK backend plugins (libhp_dxvk_*.so built against gfx/hp_dxvk_api.h,
 * i.e. exporting hp_dxvk_get_backend). Stored in filesDir/dxvk_custom/<id>/.
 * Import accepts a raw .so or a .zip containing one.
 */
final class DxvkManager {
    static final String CUSTOM_PREFIX = "custom:";
    private static final String MARKER = "hp_dxvk_get_backend";

    static final class CustomDxvk {
        final String id, name, libPath;
        CustomDxvk(String id, String name, String libPath) { this.id = id; this.name = name; this.libPath = libPath; }
    }

    static File root(Context ctx) {
        File f = new File(ctx.getFilesDir(), "dxvk_custom");
        f.mkdirs();
        return f;
    }

    static List<CustomDxvk> list(Context ctx) {
        List<CustomDxvk> out = new ArrayList<>();
        File[] dirs = root(ctx).listFiles();
        if (dirs == null) return out;
        for (File d : dirs) {
            File[] files = d.listFiles((dir, n) -> n.endsWith(".so"));
            if (files == null || files.length == 0) continue;
            out.add(new CustomDxvk(d.getName(), files[0].getName().replaceFirst("\\.so$", ""), files[0].getAbsolutePath()));
        }
        return out;
    }

    static CustomDxvk find(Context ctx, String pref) {
        if (pref == null || !pref.startsWith(CUSTOM_PREFIX)) return null;
        String id = pref.substring(CUSTOM_PREFIX.length());
        for (CustomDxvk d : list(ctx)) if (d.id.equals(id)) return d;
        return null;
    }

    static CustomDxvk importUri(Context ctx, Uri uri) throws Exception {
        String raw = displayName(ctx, uri);
        String id = "dxvk_" + System.currentTimeMillis();
        File dest = new File(root(ctx), id);
        dest.mkdirs();
        try {
            String lib = null;
            if (raw.toLowerCase(Locale.ROOT).endsWith(".so")) {
                lib = safeName(raw);
                try (InputStream in = ctx.getContentResolver().openInputStream(uri);
                     FileOutputStream out = new FileOutputStream(new File(dest, lib))) {
                    if (in == null) throw new Exception("cannot open file");
                    copy(in, out);
                }
            } else {
                try (InputStream in = ctx.getContentResolver().openInputStream(uri)) {
                    if (in == null) throw new Exception("cannot open file");
                    ZipInputStream zis = new ZipInputStream(in);
                    ZipEntry e;
                    while ((e = zis.getNextEntry()) != null) {
                        if (e.isDirectory()) continue;
                        String bn = safeName(new File(e.getName().replace('\\', '/')).getName());
                        if (!bn.toLowerCase(Locale.ROOT).endsWith(".so")) continue;
                        File f = new File(dest, bn);
                        try (FileOutputStream out = new FileOutputStream(f)) { copy(zis, out); }
                        if (isPlugin(f)) { lib = bn; break; }
                        f.delete();
                    }
                }
            }
            if (lib == null || !isPlugin(new File(dest, lib)))
                throw new Exception("Not an arm64 DXVK backend plugin (hp_dxvk_get_backend not found)");
            return new CustomDxvk(id, lib.replaceFirst("\\.so$", ""), new File(dest, lib).getAbsolutePath());
        } catch (Exception e) {
            deleteRec(dest);
            throw e;
        }
    }

    static boolean remove(Context ctx, String id) {
        File d = new File(root(ctx), id);
        if (!d.isDirectory()) return false;
        deleteRec(d);
        return true;
    }

    /** arm64 ELF64 that contains the exported symbol name hp_dxvk_get_backend. */
    private static boolean isPlugin(File f) {
        if (!f.isFile() || f.length() < 64) return false;
        try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
            byte[] h = new byte[20];
            if (in.read(h) < 20) return false;
            int machine = (h[18] & 0xFF) | ((h[19] & 0xFF) << 8);
            if (!(h[0] == 0x7F && h[1] == 'E' && h[2] == 'L' && h[3] == 'F' && h[4] == 2 && h[5] == 1 && machine == 183))
                return false;
        } catch (Exception e) { return false; }
        try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
            ByteArrayOutputStream bo = new ByteArrayOutputStream((int) f.length());
            copy(in, bo);
            return new String(bo.toByteArray(), StandardCharsets.ISO_8859_1).contains(MARKER);
        } catch (Exception e) { return false; }
    }

    private static String safeName(String n) {
        String b = new File(n).getName();
        return (b.isEmpty() || b.contains("..")) ? "libhp_dxvk_custom.so" : b;
    }

    private static void copy(InputStream in, java.io.OutputStream out) throws java.io.IOException {
        byte[] buf = new byte[65536];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
    }

    private static void deleteRec(File f) {
        File[] k = f.listFiles();
        if (k != null) for (File c : k) deleteRec(c);
        f.delete();
    }

    private static String displayName(Context ctx, Uri uri) {
        try (Cursor c = ctx.getContentResolver().query(uri, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (i >= 0) { String s = c.getString(i); if (s != null && !s.isEmpty()) return s; }
            }
        } catch (Exception ignored) { }
        String last = uri.getLastPathSegment();
        return last != null ? last : "dxvk_custom.so";
    }
}
