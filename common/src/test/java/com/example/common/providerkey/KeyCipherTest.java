package com.example.common.providerkey;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class KeyCipherTest {

    private static final UUID TENANT = UUID.randomUUID();
    private static final String KEY = "sk-or-v1-test";

    private final KeyCipher cipher = new KeyCipher("0123456789abcdef".repeat(4));

    @Test
    void decryptsWhatItEncrypted_andTheStoredFormShowsNothing() {
        byte[] stored = cipher.encrypt(TENANT, KEY);
        assertThat(new String(stored, StandardCharsets.ISO_8859_1)).doesNotContain("sk-or");
        assertThat(cipher.decrypt(TENANT, stored)).isEqualTo(KEY);
        // the same key twice looks different, so equal keys can't be spotted
        assertThat(cipher.encrypt(TENANT, KEY)).isNotEqualTo(stored);
    }

    @Test
    void anotherTenant_aChangedByte_orAnotherMasterKey_doesNotDecrypt() {
        byte[] stored = cipher.encrypt(TENANT, KEY);
        assertThatThrownBy(() -> cipher.decrypt(UUID.randomUUID(), stored)).isInstanceOf(ClientKeyException.class);
        assertThatThrownBy(() -> new KeyCipher("f".repeat(64)).decrypt(TENANT, stored)).isInstanceOf(ClientKeyException.class);
        assertThatThrownBy(() -> new KeyCipher("").decrypt(TENANT, stored)).isInstanceOf(ClientKeyException.class);
        assertThatThrownBy(() -> cipher.decrypt(TENANT, new byte[3])).isInstanceOf(ClientKeyException.class);
        stored[20] ^= 1;
        assertThatThrownBy(() -> cipher.decrypt(TENANT, stored)).isInstanceOf(ClientKeyException.class)
                .hasMessageNotContaining("sk-or");
    }

    @Test
    void aMalformedMasterKey_stopsTheStart_withoutRepeatingIt() {
        assertThatThrownBy(() -> new KeyCipher("too-short")).hasMessageContaining("CLIENT_KEYS_MASTER_KEY")
                .hasMessageNotContaining("too-short");
        assertThat(new KeyCipher("").configured()).isFalse();
    }
}
