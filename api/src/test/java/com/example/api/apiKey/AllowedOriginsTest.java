package com.example.api.apiKey;

import com.example.api.apiKey.AllowedOrigins.InvalidOriginException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Collections;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AllowedOriginsTest {

    @ParameterizedTest
    @ValueSource(strings = {"https://client.com", "https://www.my-client.co.uk", "https://client.com:8443",
            "http://localhost", "http://localhost:3000", "http://127.0.0.1:5500", "http://[::1]:3000",
            "https://xn--mller-kva.example"})
    void addressesAsABrowserSendsThem_areKept(String origin) {
        assertThat(AllowedOrigins.check(List.of(origin))).containsExactly(origin);
    }

    @Test
    void capitals_spacesAndDuplicates_areTidiedUp() {
        assertThat(AllowedOrigins.check(List.of(" https://Client.com ", "https://client.com", "https://b.com")))
                .containsExactly("https://client.com", "https://b.com");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "*", "null", "client.com", "https://", "https://*.client.com", "https://client.com/",
            "https://client.com/page", "https://client.com?x", "https://user@client.com", "https://client.com:",
            "https://client.com:443", "https://client.com:99999", "https://-client.com", "https://client..com",
            "https://müller.example", "ftp://client.com", "http://client.com", "http://localhost.client.com",
            "https://client.com\nhttps://other.com", "https://a.com,https://b.com"})
    void anythingElse_isRefused(String origin) {
        assertThatThrownBy(() -> AllowedOrigins.check(List.of(origin))).isInstanceOf(InvalidOriginException.class);
    }

    @Test
    void anEmptyTooLongOrMissingList_isRefused() {
        assertThatThrownBy(() -> AllowedOrigins.check((List<String>) null)).isInstanceOf(InvalidOriginException.class);
        assertThatThrownBy(() -> AllowedOrigins.check(List.of())).isInstanceOf(InvalidOriginException.class);
        assertThatThrownBy(() -> AllowedOrigins.check(Collections.singletonList(null))).isInstanceOf(InvalidOriginException.class);
        assertThatThrownBy(() -> AllowedOrigins.check(Collections.nCopies(AllowedOrigins.MAX + 1, "https://client.com")))
                .isInstanceOf(InvalidOriginException.class);
    }
}
