package com.example.api.tenant;

import java.time.OffsetDateTime;
import java.util.UUID;

// dailyTokenQuota: null means the platform's default
public record Tenant(UUID id, String name, String languageProfile, Long dailyTokenQuota, OffsetDateTime createdAt) {}
