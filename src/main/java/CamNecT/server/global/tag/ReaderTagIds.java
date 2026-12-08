package CamNecT.server.global.tag;

import java.util.Map;

public final class ReaderTagIds {
    // Frozen readers may return the IDs merged in the December 2026 catalog.
    private static final Map<Long, Long> MERGED = Map.of(
            19L, 122L, 84L, 118L, 85L, 112L, 90L, 117L);

    private ReaderTagIds() {}

    public static long canonicalId(long readerTagId) {
        return MERGED.getOrDefault(readerTagId, readerTagId);
    }
}
