package dev.sievepoint.server.access;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** The keys that work. */
@RestController
@RequestMapping("/v1/keys")
class KeyController {

    record CreateKey(
            @NotBlank @Size(max = 100) @Pattern(regexp = "\\P{Cntrl}*")
            String name,

            @NotNull Role role) {}

    /** The only answer that contains the secret. */
    record CreatedKey(String id, String name, Role role, String secret) {

        /** Without the secret, in case somebody logs it. Spring does at level DEBUG. */
        @Override
        public String toString() {
            return id;
        }
    }

    record Keys(List<ApiKeys.KeyView> items) {}

    private final KeyService service;

    KeyController(KeyService service) {
        this.service = service;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    CreatedKey create(@Valid @RequestBody CreateKey request) {
        NewKey key = service.create(request.name().strip(), request.role());
        return new CreatedKey(key.id(), request.name().strip(), request.role(), key.secret());
    }

    @GetMapping
    Keys list() {
        return new Keys(service.list());
    }

    /** Takes effect with the next request. */
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void revoke(@PathVariable String id) {
        service.revoke(id);
    }
}
