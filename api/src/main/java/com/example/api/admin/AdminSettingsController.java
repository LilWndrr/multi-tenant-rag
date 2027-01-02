package com.example.api.admin;

import com.example.common.profile.LanguageProfiles;
import com.example.common.providerkey.KeyCipher;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

// What the admin app needs to know about this server to draw its forms.
@RestController
public class AdminSettingsController {

    // clientKeys: whether clients' own provider keys can be saved (the master key is set)
    public record Settings(List<String> languageProfiles, long defaultDailyTokens, boolean clientKeys) {}

    private final Settings settings;

    public AdminSettingsController(LanguageProfiles profiles, KeyCipher cipher,
                                   @Value("${rag.limits.tenant-tokens-per-day}") long defaultDailyTokens) {
        this.settings = new Settings(profiles.ids().stream().sorted().toList(), defaultDailyTokens, cipher.configured());
    }

    @GetMapping("/admin/settings")
    public Settings settings() {
        return settings;
    }
}
