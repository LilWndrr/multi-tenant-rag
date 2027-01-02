package com.example.api.chat;

import com.example.api.TestcontainersConfiguration;
import com.example.api.apiKey.ApiKeyService;
import com.example.api.tenant.TenantService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

// A visitor closes the page in the middle of an answer (Task 46). On a real server: MockMvc has no connection to close.
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
class ClientLeavesTest {

    @LocalServerPort
    int port;
    @Autowired
    TenantService tenantService;
    @Autowired
    ApiKeyService apiKeyService;

    @MockitoBean
    ChatService chatService;

    @Test
    void theAnswerIsFinished_soItsCostIsRecorded() throws Exception {
        UUID tenant = tenantService.create("t-" + UUID.randomUUID(), "en").id();
        String key = apiKeyService.create(tenant, "server").key();
        CompletableFuture<Void> left = new CompletableFuture<>();
        CompletableFuture<Integer> finished = new CompletableFuture<>();
        when(chatService.answer(any(), any(), any(), any())).thenAnswer(inv -> {
            Consumer<String> onToken = inv.getArgument(3);
            try {
                onToken.accept("first");
                left.get(10, TimeUnit.SECONDS);
                // enough to fill every buffer on the way, so the server notices that nobody is there
                for (int i = 0; i < 200; i++) {
                    onToken.accept("x".repeat(10_000));
                }
                finished.complete(200);
            } catch (Exception e) {
                finished.completeExceptionally(e);
                throw e;
            }
            return new ChatReply("first", new ChatEvents.Citations(false, List.of()), false);
        });

        String body = "{\"question\": \"q\"}";
        try (Socket socket = new Socket("localhost", port)) {
            socket.getOutputStream().write(("POST /v1/chat HTTP/1.1\r\nHost: localhost\r\nAuthorization: Bearer " + key
                    + "\r\nContent-Type: application/json\r\nContent-Length: " + body.length() + "\r\n\r\n" + body)
                    .getBytes(StandardCharsets.US_ASCII));
            StringBuilder received = new StringBuilder();
            byte[] buffer = new byte[1024];
            while (!received.toString().contains("first")) {
                int n = socket.getInputStream().read(buffer);
                assertThat(n).as("the stream ended early: " + received).isPositive();
                received.append(new String(buffer, 0, n, StandardCharsets.US_ASCII));
            }
            socket.setSoLinger(true, 0);   // closed at once, as when a tab is closed
        }
        left.complete(null);

        assertThat(finished.get(10, TimeUnit.SECONDS)).isEqualTo(200);
    }
}
