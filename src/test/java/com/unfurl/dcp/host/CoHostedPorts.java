package com.unfurl.dcp.host;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Test control panel and port types for the co-hosted provider tests (LLD, <em>Co-hosted providers</em>). It lives in a
 * shared API package, so the store and runtime components compiled at test time, each in its own pinned loader, name
 * the same port {@code Class} and see the same static switches.
 */
public final class CoHostedPorts {
    /** The port a store component provides and the runtime component consumes. */
    public interface RecordStore {
        /**
         * Reads one record.
         *
         * @param key the record key; {@code fail} makes the store throw, to prove exceptions reach the caller unwrapped
         * @return {@code <store name>:<key>:<whether the call ran under the store's own loader>}
         */
        String read(String key);
    }

    /** A second shared port type, for a consumer that expects a different type than the provider provides. */
    public interface OtherStore {
        /** Reads one record. */
        String read(String key);
    }

    /** How many store or runtime activations were constructed. */
    public static final AtomicInteger constructed = new AtomicInteger();
    /** The names of the store instances closed, in closing order. */
    public static final List<String> closed = new CopyOnWriteArrayList<>();
    /** The ports every store activation declares it provides. */
    public static volatile Map<String, Class<?>> storeOffers;
    /** The ports the runtime activation declares it accepts. */
    public static volatile Map<String, Class<?>> runtimeAccepts;
    /** Whether a store's {@code provide} returns an object that is not a {@link RecordStore}. */
    public static volatile boolean provideWrongType;

    private CoHostedPorts() { }

    /** Restores well-behaved components. */
    public static void reset() {
        constructed.set(0);
        closed.clear();
        storeOffers = Map.of("record.store", RecordStore.class);
        runtimeAccepts = Map.of("record.store", RecordStore.class);
        provideWrongType = false;
    }
}
