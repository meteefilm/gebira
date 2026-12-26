package io.github.meteefilm.gebira.util;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.UUID;

/** Database-independent identifiers. Random strings and timestamps do not guarantee uniqueness. */
public final class KeyUtils {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String SYMBOLS = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789";
    private static final DateTimeFormatter TIMESTAMP =
            DateTimeFormatter.ofPattern("uuuuMMddHHmmssSSS", Locale.ROOT);

    private KeyUtils() {}

    public static String uuid() {
        return UUID.randomUUID().toString();
    }

    public static String random(int length) {
        if (length <= 0) throw new IllegalArgumentException("Expected a positive length");
        var result = new StringBuilder(length);
        for (int i = 0; i < length; i++) {
            result.append(SYMBOLS.charAt(RANDOM.nextInt(SYMBOLS.length())));
        }
        return result.toString();
    }

    public static String timestamp() {
        return timestamp(Clock.systemDefaultZone());
    }

    public static String timestamp(Clock clock) {
        return LocalDateTime.now(clock).format(TIMESTAMP);
    }
}
