package ua.abovsh.svitlo;

import java.net.URL;
import java.net.URLConnection;
import java.net.URLStreamHandler;
import java.util.function.Function;

/**
 * The https of the test process. Java allows one factory for its whole life and Robolectric loads a test
 * class anew for every configuration, so who answers now is kept where all of them see it.
 */
final class FakeNet {
    private static final String ANSWERS = "svitlyachok.test.net";

    private FakeNet() {}

    static void install(Function<URL, URLConnection> answers) {
        if (System.getProperties().put(ANSWERS, answers) != null) return;
        URL.setURLStreamHandlerFactory(protocol -> "https".equals(protocol) ? new URLStreamHandler() {
            @Override
            protected URLConnection openConnection(URL url) {
                return answering().apply(url);
            }
        } : null);
    }

    @SuppressWarnings("unchecked")
    private static Function<URL, URLConnection> answering() {
        return (Function<URL, URLConnection>) System.getProperties().get(ANSWERS);
    }
}
