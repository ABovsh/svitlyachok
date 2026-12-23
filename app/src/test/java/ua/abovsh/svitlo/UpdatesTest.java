package ua.abovsh.svitlo;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeFalse;

import android.content.Context;
import java.io.File;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.List;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

/** The question about a newer version: asked seldom, answered by an address alone. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class UpdatesTest {
    private static final String TAG = Logic.REPO + "releases/tag/v";
    private Context context;

    @Before
    public void setUp() { context = RuntimeEnvironment.getApplication(); }

    /** GitHub points to `where`; null: there is no connection. */
    private static void latest(String where) {
        FakeNet.install(url -> new HttpURLConnection(url) {
            @Override public void connect() { connected = true; }
            @Override public void disconnect() { connected = false; }
            @Override public boolean usingProxy() { return false; }

            @Override public int getResponseCode() throws IOException {
                if (where == null) throw new IOException("no network");
                return 302;
            }

            @Override public String getHeaderField(String name) { return "Location".equals(name) ? where : null; }
        });
    }

    private long asked() { return context.getSharedPreferences("updates", Context.MODE_PRIVATE).getLong("upd_checked", 0); }

    /** Without a network the app asked again at every opening. */
    @Test
    public void aFailedQuestionIsNotAskedAgainAtTheNextOpening() {
        latest(null);
        long before = Sync.now();
        assertEquals(Updates.FAILED, Updates.check(context));
        assertTrue("the attempt counts", asked() >= before);
        assertFalse(Logic.dueForUpdateCheck(asked(), Sync.now() + 3600));
        assertTrue(Logic.dueForUpdateCheck(asked(), Sync.now() + 86_400));
    }

    @Test
    public void onlyThisAppsReleaseIsAnAnswer() throws Exception {
        latest(TAG + BuildConfig.VERSION_NAME.replaceAll("-.*", ""));
        assertEquals(Updates.CURRENT, Updates.check(context));
        latest(new URL("https://example.org/releases/tag/v99.0.0").toString());
        assertEquals(Updates.FAILED, Updates.check(context));
        latest(TAG + "99.0.0");
        assertEquals(Updates.AVAILABLE, Updates.check(context));
    }

    @Test
    public void aSkippedVersionStaysSkippedAndANewerOneIsOffered() {
        assumeFalse("a test build is never updated from here", BuildConfig.IS_RC);
        latest(TAG + "99.0.0");
        Updates.check(context);
        assertEquals("99.0.0", offered());
        Updates.dismiss(context, "99.0.0");
        Updates.check(context);
        assertNull(Updates.offered(context));
        assertNotNull("the settings still tell of it", Updates.latest(context));
        latest(TAG + "99.1.0");
        Updates.check(context);
        assertEquals("99.1.0", offered());
    }

    /** Versions up to 1.9.0 downloaded the new one themselves; a half of it stayed in the cache for ever. */
    @Test
    public void theDownloadOfOldVersionsIsForgotten() throws Exception {
        File folder = new File(context.getCacheDir(), "update");
        File picture = new File(context.getCacheDir(), "share.png");
        assertTrue(folder.mkdirs());
        List<File> old = List.of(new File(folder, "update.apk"), new File(folder, "update.part"), new File(context.getCacheDir(), "update.apk"));
        for (File file : old) assertTrue(file.createNewFile());
        assertTrue(picture.createNewFile());
        Updates.forgetDownload(context);
        for (File file : old) assertFalse(file.getName(), file.exists());
        assertFalse("the empty folder", folder.exists());
        assertTrue("nothing else is touched", picture.exists());
        Updates.forgetDownload(context);  // and there is nothing left to forget
    }

    private String offered() {
        Logic.Release release = Updates.offered(context);
        return release == null ? "" : release.version;
    }
}
