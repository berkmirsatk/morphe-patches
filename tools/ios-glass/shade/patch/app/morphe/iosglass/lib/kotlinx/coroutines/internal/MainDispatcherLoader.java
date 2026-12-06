package app.morphe.iosglass.lib.kotlinx.coroutines.internal;

import java.util.Collections;

import app.morphe.iosglass.lib.kotlinx.coroutines.MainCoroutineDispatcher;
import app.morphe.iosglass.lib.kotlinx.coroutines.android.AndroidDispatcherFactory;

/**
 * Replaces the loader of the main dispatcher of kotlinx.coroutines, which finds its factory with a service loader.
 * The service files are not in the dex of an extension, so the Android main dispatcher is made directly.
 */
public final class MainDispatcherLoader {
    public static final MainDispatcherLoader INSTANCE = new MainDispatcherLoader();
    public static final MainCoroutineDispatcher dispatcher;

    static {
        MainDispatcherFactory factory = new AndroidDispatcherFactory();
        dispatcher = MainDispatchersKt.tryCreateDispatcher(factory, Collections.singletonList(factory));
    }

    private MainDispatcherLoader() {
    }
}
