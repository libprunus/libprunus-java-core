package org.libprunus.ai.catalog;

import java.util.Arrays;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.libprunus.core.annotation.NotApi;

public enum MediaKind {
    PNG("png", "image/png"),
    JPEG("jpeg", "image/jpeg"),
    PDF("pdf", "application/pdf");

    private static final Map<String, MediaKind> BY_MIME =
            Arrays.stream(values()).collect(Collectors.toUnmodifiableMap(MediaKind::mime, Function.identity()));

    private final String spelling;
    private final String mime;

    MediaKind(String spelling, String mime) {
        this.spelling = spelling;
        this.mime = mime;
    }

    @NotApi
    public String spelling() {
        return spelling;
    }

    @NotApi
    public String mime() {
        return mime;
    }

    @NotApi
    public static @Nullable MediaKind forMime(String mime) {
        return BY_MIME.get(mime);
    }
}
