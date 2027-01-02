package com.example.api.providerKey;

import com.example.common.model.openrouter.OpenRouterKeyCheck;
import com.example.common.providerkey.ClientKeys;
import com.example.common.providerkey.KeyCipher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.OffsetDateTime;
import java.util.UUID;

// A client's own OpenRouter key (docs/decisions.md, Task 47). It can be saved, replaced and removed, never read back:
// replies only say when it was saved.
@RestController
@RequestMapping("/admin/tenants/{tenantId}/provider-key")
public class ProviderKeyController {

    public record SavedKey(OffsetDateTime savedAt) {}

    private final ClientKeys clientKeys;
    private final KeyCipher cipher;
    private final OpenRouterKeyCheck keyCheck;

    public ProviderKeyController(ClientKeys clientKeys, KeyCipher cipher, OpenRouterKeyCheck keyCheck) {
        this.clientKeys = clientKeys;
        this.cipher = cipher;
        this.keyCheck = keyCheck;
    }

    @PutMapping
    public ResponseEntity<?> save(@PathVariable UUID tenantId, @RequestBody ProviderKeyRequest request) {
        if (!cipher.configured()) {
            return problem(HttpStatus.SERVICE_UNAVAILABLE, "Client keys need CLIENT_KEYS_MASTER_KEY to be set on the server.");
        }
        String key = request.key() == null ? "" : request.key().strip();
        // visible characters only: anything else can't be sent in a header
        if (!key.matches("[!-~]{10,500}")) {
            return problem(HttpStatus.BAD_REQUEST, "This is not an OpenRouter key.");
        }
        return switch (keyCheck.check(key)) {
            case REFUSED -> problem(HttpStatus.BAD_REQUEST, "OpenRouter does not accept this key for model calls.");
            case UNKNOWN -> problem(HttpStatus.BAD_GATEWAY, "OpenRouter could not be asked about this key. Please try again.");
            case USABLE -> ResponseEntity.ok(new SavedKey(clientKeys.save(tenantId, key)));
        };
    }

    @GetMapping
    public ResponseEntity<SavedKey> savedAt(@PathVariable UUID tenantId) {
        return ResponseEntity.of(clientKeys.savedAt(tenantId).map(SavedKey::new));
    }

    // the platform pays again from the next call
    @DeleteMapping
    public ResponseEntity<Void> delete(@PathVariable UUID tenantId) {
        return clientKeys.delete(tenantId) ? ResponseEntity.noContent().build() : ResponseEntity.notFound().build();
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    ResponseEntity<ProblemDetail> unknownTenant() {
        return problem(HttpStatus.NOT_FOUND, "Tenant not found");
    }

    private static ResponseEntity<ProblemDetail> problem(HttpStatus status, String detail) {
        return ResponseEntity.status(status).body(ProblemDetail.forStatusAndDetail(status, detail));
    }
}
