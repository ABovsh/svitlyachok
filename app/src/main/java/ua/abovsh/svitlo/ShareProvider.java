package ua.abovsh.svitlo;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import java.io.File;
import java.io.FileNotFoundException;

/**
 * Lends a shared picture, read-only, by a one-time grant to the app the person picked. Each share has
 * an address of its own. Not exported: no other app can ask for anything here, and no other file is ever served.
 */
public class ShareProvider extends ContentProvider {
    static final String AUTHORITY = BuildConfig.APPLICATION_ID + ".share";

    private static final String NAME = "/[0-9a-f]{32}\\.png";

    static String newName() {
        return java.util.UUID.randomUUID().toString().replace("-", "") + ".png";
    }

    static Uri uri(String name) {
        return new Uri.Builder().scheme("content").authority(AUTHORITY).appendPath(name).build();
    }

    /** The file behind the address, or null when it is not a picture still kept. */
    private File file(Uri u) {
        String path = u.getPath();
        if (!AUTHORITY.equals(u.getAuthority()) || path == null || !path.matches(NAME)) return null;
        try {
            File f = new File(Share.folder(getContext()), path.substring(1));
            return f.isFile() ? f : null;
        } catch (java.io.IOException e) {
            return null;
        }
    }

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri u, String mode) throws FileNotFoundException {
        File f = file(u);
        if (f == null || !"r".equals(mode)) throw new FileNotFoundException(u.toString());
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override
    public String getType(Uri u) {
        File f = file(u);
        if (f == null) return null;
        return "image/png";
    }

    /** Name and size: some messengers ask before they read. */
    @Override
    public Cursor query(Uri u, String[] projection, String selection, String[] args, String order) {
        File f = file(u);
        if (f == null) return null;
        MatrixCursor c = new MatrixCursor(new String[] {OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE});
        c.addRow(new Object[] {"svitlyachok-grafik.png", f.length()});
        return c;
    }

    @Override
    public Uri insert(Uri u, ContentValues v) {
        throw new UnsupportedOperationException("read-only");
    }

    @Override
    public int delete(Uri u, String s, String[] a) {
        throw new UnsupportedOperationException("read-only");
    }

    @Override
    public int update(Uri u, ContentValues v, String s, String[] a) {
        throw new UnsupportedOperationException("read-only");
    }
}
