package dev.sievepoint.server.access;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** What a key is good for. The console asks this before it shows anything. */
@RestController
class MeController {

    /** The key that sent the request. */
    record Me(String keyId, String keyName, Role role) {}

    @GetMapping("/v1/me")
    Me me(@AuthenticationPrincipal Caller caller) {
        return new Me(caller.keyId(), caller.name(), caller.role());
    }
}
