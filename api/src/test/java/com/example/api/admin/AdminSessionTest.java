package com.example.api.admin;

import com.example.api.TestcontainersConfiguration;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.cookie;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// The admin app's login: the token once, then a cookie (docs/decisions.md, Task 48)
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class AdminSessionTest {

    @Autowired
    MockMvc mvc;

    private ResultActions login(String body) throws Exception {
        return mvc.perform(post("/admin/session").contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private ResultActions tenantsWith(Cookie cookie) throws Exception {
        return mvc.perform(get("/admin/tenants").cookie(cookie).header("X-Admin-App", "1"));
    }

    @Test
    void theTokenGivesACookie_thatScriptsAndOtherSitesCantUse_andThatOpensTheAdminAddresses() throws Exception {
        Cookie session = login("{\"token\": \"test-token\"}").andExpect(status().isNoContent())
                .andExpect(cookie().httpOnly("rag_admin", true)).andExpect(cookie().secure("rag_admin", true))
                .andExpect(cookie().attribute("rag_admin", "SameSite", "Strict"))
                .andExpect(cookie().path("rag_admin", "/admin")).andExpect(cookie().maxAge("rag_admin", 8 * 3600))
                .andReturn().getResponse().getCookie("rag_admin");

        assertThat(session.getValue()).doesNotContain("test-token");
        tenantsWith(session).andExpect(status().isOk());
        mvc.perform(get("/admin/session").cookie(session).header("X-Admin-App", "1")).andExpect(status().isNoContent());
        mvc.perform(delete("/admin/session").cookie(session).header("X-Admin-App", "1"))
                .andExpect(cookie().maxAge("rag_admin", 0));
    }

    // a form on another website could send the cookie in some browsers, but never this header
    @Test
    void theCookieWithoutTheAppsHeader_isRefused() throws Exception {
        Cookie session = login("{\"token\": \"test-token\"}").andReturn().getResponse().getCookie("rag_admin");
        mvc.perform(post("/admin/tenants").cookie(session).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\": \"x\", \"languageProfile\": \"en\"}")).andExpect(status().isUnauthorized());
        mvc.perform(get("/admin/session")).andExpect(status().isUnauthorized());
    }

    @Test
    void aWrongTokenOrAForgedCookie_isRefused() throws Exception {
        for (String body : new String[]{"{\"token\": \"wrong\"}", "{\"token\": \"\"}", "{}"}) {
            login(body).andExpect(status().isUnauthorized()).andExpect(cookie().doesNotExist("rag_admin"));
        }
        String real = login("{\"token\": \"test-token\"}").andReturn().getResponse().getCookie("rag_admin").getValue();
        String signature = real.substring(real.indexOf('.'));
        for (String forged : new String[]{"", "9999999999", "9999999999.", "9999999999" + signature, "x" + signature, "."}) {
            tenantsWith(new Cookie("rag_admin", forged)).andExpect(status().isUnauthorized());
        }
    }

    @Test
    void aSessionEndsAfter8Hours_andWithANewToken() {
        Instant start = Instant.parse("2027-01-02T10:00:00Z");
        String session = at(start, "token").create();
        assertThat(at(start.plusSeconds(8 * 3600 - 1), "token").isValid(session)).isTrue();
        assertThat(at(start.plusSeconds(8 * 3600), "token").isValid(session)).isFalse();
        assertThat(at(start, "new token").isValid(session)).isFalse();
    }

    private static AdminSessions at(Instant now, String token) {
        return new AdminSessions(token, Clock.fixed(now, ZoneOffset.UTC));
    }

    @Test
    void theSettings_nameTheLanguagesAndTheDefaultQuota() throws Exception {
        mvc.perform(get("/admin/settings").header("Authorization", "Bearer test-token"))
                .andExpect(jsonPath("$.languageProfiles[0]").value("en"))
                .andExpect(jsonPath("$.languageProfiles[1]").value("tr"))
                .andExpect(jsonPath("$.defaultDailyTokens").value(1_000_000_000))
                .andExpect(jsonPath("$.clientKeys").value(false));
        mvc.perform(get("/admin/settings")).andExpect(status().isUnauthorized());
    }
}
