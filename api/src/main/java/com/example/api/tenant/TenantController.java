package com.example.api.tenant;

import com.example.api.apiKey.AllowedOrigins;
import com.example.api.apiKey.AllowedOriginsRequest;
import com.example.api.apiKey.ApiKey;
import com.example.api.apiKey.ApiKeyService;
import com.example.api.apiKey.ApiKeyType;
import com.example.api.apiKey.CreateApiKeyRequest;
import com.example.api.apiKey.CreatedApiKey;
import com.example.common.profile.LanguageProfiles;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/admin/tenants")
public class TenantController {

    private final TenantService tenantService;
    private final ApiKeyService apiKeyService;
    private final LanguageProfiles languageProfiles;

    public TenantController(TenantService tenantService, ApiKeyService apiKeyService, LanguageProfiles languageProfiles) {
        this.tenantService = tenantService;
        this.apiKeyService = apiKeyService;
        this.languageProfiles = languageProfiles;
    }

    @PostMapping
    public ResponseEntity<Tenant> create(@RequestBody TenantCreateRequest request){
        if (request.name() == null || request.name().isBlank()
                || !languageProfiles.exists(request.languageProfile())) {
            return ResponseEntity.badRequest().build();
        }
        return ResponseEntity.status(HttpStatus.CREATED).body(tenantService.create(request.name(),request.languageProfile()));
    }
    @GetMapping
    public ResponseEntity<List<Tenant>> findAll(){
        return ResponseEntity.ok(tenantService.findAll());
    }

    // answer tokens a day; 0 stops the client's chat (docs/decisions.md, Task 46)
    @PutMapping("/{tenantId}/quota")
    public ResponseEntity<Tenant> updateQuota(@PathVariable UUID tenantId, @RequestBody QuotaRequest request) {
        if (request.dailyTokens() == null || request.dailyTokens() < 0) {
            return ResponseEntity.badRequest().build();
        }
        return ResponseEntity.of(tenantService.updateQuota(tenantId, request.dailyTokens()));
    }

    // back to the platform's default
    @DeleteMapping("/{tenantId}/quota")
    public ResponseEntity<Tenant> resetQuota(@PathVariable UUID tenantId) {
        return ResponseEntity.of(tenantService.updateQuota(tenantId, null));
    }


    @PostMapping("/{tenantId}/api-keys")
    public ResponseEntity<CreatedApiKey> createApiKey(@PathVariable UUID tenantId,
                                                      @RequestBody CreateApiKeyRequest request) {
        ApiKeyType type = request.type() == null ? ApiKeyType.SECRET : ApiKeyType.of(request.type()).orElse(null);
        // websites on a secret key would look like a limit that isn't there
        boolean ignoredOrigins = type == ApiKeyType.SECRET && request.allowedOrigins() != null
                && !request.allowedOrigins().isEmpty();
        if (request.name() == null || request.name().isBlank() || type == null || ignoredOrigins) {
            return ResponseEntity.badRequest().build();
        }
        return ResponseEntity.status(HttpStatus.CREATED)
                .cacheControl(CacheControl.noStore())
                .body(type == ApiKeyType.PUBLIC
                        ? apiKeyService.createPublic(tenantId, request.name(), request.allowedOrigins())
                        : apiKeyService.create(tenantId, request.name()));
    }

    @PutMapping("/{tenantId}/api-keys/{keyId}/allowed-origins")
    public ResponseEntity<ApiKey> updateAllowedOrigins(@PathVariable UUID tenantId, @PathVariable UUID keyId,
                                                       @RequestBody AllowedOriginsRequest request) {
        return ResponseEntity.of(apiKeyService.updateAllowedOrigins(keyId, tenantId, request.allowedOrigins()));
    }

    @PostMapping("{tenantId}/api-keys/{keyId}/revoke")
    public ResponseEntity<Void> revokeApiKey (@PathVariable UUID tenantId, @PathVariable UUID keyId){
        return apiKeyService.revoke(keyId,tenantId)? ResponseEntity.noContent().build() : ResponseEntity.notFound().build();
    }
    @GetMapping("{tenantId}/api-keys")
    public ResponseEntity<List<ApiKey>> getApiKeyByTenant(@PathVariable UUID tenantId){
        return ResponseEntity.ok(apiKeyService.getByTenant(tenantId));
    }


    @ExceptionHandler(AllowedOrigins.InvalidOriginException.class)
    ResponseEntity<ProblemDetail> invalidOrigin(AllowedOrigins.InvalidOriginException e) {
        return ResponseEntity.badRequest().body(ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, e.getMessage()));
    }

    @ExceptionHandler(DuplicateKeyException.class)
    ResponseEntity<ProblemDetail> duplicateName() {
        var problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, "Tenant name already exists");
        return ResponseEntity.status(HttpStatus.CONFLICT).body(problem);
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    ResponseEntity<ProblemDetail> unknownTenant() {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, "Tenant not found"));
    }
}
