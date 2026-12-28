package dev.sievepoint.server.access;

import dev.sievepoint.server.access.ApiKeys.KeyView;
import dev.sievepoint.server.web.ApiException;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class KeyService {

    static final int MAX_KEYS = 100;

    private final ApiKeys keys;

    KeyService(ApiKeys keys) {
        this.keys = keys;
    }

    List<KeyView> list() {
        return keys.list();
    }

    /** Creates a key, as long as there are not too many. */
    @Transactional
    NewKey create(String name, Role role) {
        keys.lock();
        if (keys.list().size() >= MAX_KEYS) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    "too_many_keys",
                    "There can be at most %d keys. Revoke one.".formatted(MAX_KEYS));
        }
        NewKey key = NewKey.random();
        keys.add(key, name, role);
        return key;
    }

    /** Revokes a key, but never the last one that could create another. */
    @Transactional
    void revoke(String id) {
        keys.lock();
        List<KeyView> working = keys.list();
        KeyView revoked = working.stream()
                .filter(key -> key.id().equals(id))
                .findFirst()
                .orElseThrow(() -> ApiException.notFound("working key", id));
        if (revoked.role() == Role.ADMIN
                && working.stream().filter(key -> key.role() == Role.ADMIN).count() == 1) {
            throw new ApiException(
                    HttpStatus.CONFLICT, "last_admin_key", "This is the last admin key. Create another one first.");
        }
        keys.revoke(id);
    }
}
