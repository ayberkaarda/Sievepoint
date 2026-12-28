package dev.sievepoint.server.web;

import java.nio.charset.StandardCharsets;
import java.time.DateTimeException;
import java.time.Instant;
import java.util.Base64;
import org.springframework.http.HttpStatus;

/** Where a page of payments ends, as a text that means nothing to clients. */
public record Cursor(Instant at, String id) {

    public static Cursor parse(String text) {
        try {
            String[] parts = new String(Base64.getUrlDecoder().decode(text), StandardCharsets.UTF_8).split(" ", 2);
            Cursor cursor = new Cursor(Instant.parse(parts[0]), parts[1]);
            if (Times.isPossible(cursor.at())) {
                return cursor;
            }
        } catch (IllegalArgumentException | DateTimeException | ArrayIndexOutOfBoundsException e) {
            // Said below.
        }
        throw new ApiException(HttpStatus.BAD_REQUEST, "invalid_cursor", "This is not a cursor of this list.");
    }

    public String text() {
        return Base64.getUrlEncoder().withoutPadding().encodeToString((at + " " + id).getBytes(StandardCharsets.UTF_8));
    }
}
