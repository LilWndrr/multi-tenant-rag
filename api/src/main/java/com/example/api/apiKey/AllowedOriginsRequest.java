package com.example.api.apiKey;

import java.util.List;

public record AllowedOriginsRequest(List<String> allowedOrigins) {
}
