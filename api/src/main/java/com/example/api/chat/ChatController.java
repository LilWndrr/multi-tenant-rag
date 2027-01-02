package com.example.api.chat;

import com.example.api.limit.DailyLimitException;
import com.example.api.limit.DailyLimits;
import com.example.api.tenant.TenantContext;
import com.example.common.profile.LanguageProfile;
import com.example.common.profile.LanguageProfiles;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

// POST /v1/chat {"question": "..."} answers as server-sent events: "token" events while the model writes, then one
// "citations" event, or an "error" event if the answer can't be finished (docs/decisions.md, Task 25).
// The question is never logged: only the tenant id, counts and outcomes.
@RestController
@RequestMapping("/v1")
public class ChatController implements DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(ChatController.class);

    static final int MAX_QUESTION_LENGTH = 2000;
    static final long TIMEOUT_MS = 120_000;

    private final ChatService chatService;
    private final TenantContext tenantContext;
    private final LanguageProfiles profiles;
    private final DailyLimits dailyLimits;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    public ChatController(ChatService chatService, TenantContext tenantContext, LanguageProfiles profiles,
                          DailyLimits dailyLimits) {
        this.chatService = chatService;
        this.tenantContext = tenantContext;
        this.profiles = profiles;
        this.dailyLimits = dailyLimits;
    }

    // Spring's DEBUG logging prints the request body object; the question must never reach a log (Task 26)
    public record ChatRequest(String question) {
        @Override
        public String toString() {
            return "ChatRequest[question=" + (question == null ? "null" : question.length() + " chars") + "]";
        }
    }

    @PostMapping(path = "/chat", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public ResponseEntity<SseEmitter> chat(@RequestBody ChatRequest request) {
        String question = request.question() == null ? "" : request.question().strip();
        if (question.isEmpty() || question.length() > MAX_QUESTION_LENGTH) {
            return ResponseEntity.badRequest().build();
        }
        UUID tenantId = tenantContext.getTenantId();
        dailyLimits.check(tenantId);
        LanguageProfile profile = profiles.get(tenantContext.getLanguageProfile());

        SseEmitter emitter = new SseEmitter(TIMEOUT_MS);
        executor.execute(() -> answer(emitter, tenantId, profile, question));
        return ResponseEntity.ok().contentType(MediaType.TEXT_EVENT_STREAM).body(emitter);
    }

    // A client that leaves doesn't stop the answer: the provider charges for a request it has started, and only a
    // finished one reports its cost, which the daily limits are counted from (Task 46). The answer is then cached.
    private void answer(SseEmitter emitter, UUID tenantId, LanguageProfile profile, String question) {
        long start = System.nanoTime();
        AtomicBoolean clientLeft = new AtomicBoolean();
        try {
            ChatReply reply = chatService.answer(tenantId, profile, question,
                    token -> sendUnlessLeft(clientLeft, emitter, "token", new ChatEvents.Token(token)));
            sendUnlessLeft(clientLeft, emitter, "citations", reply.citations());
            // logged before complete(), so the line is written by the time the client sees the stream end
            log.info("Chat for tenant {}: answered={}, {} citations, cached={}, client left={}, {} ms", tenantId,
                    reply.citations().answered(), reply.citations().citations().size(), reply.cached(),
                    clientLeft.get(), (System.nanoTime() - start) / 1_000_000);
        } catch (RuntimeException e) {
            log.warn("Chat for tenant {} failed: {}", tenantId, e.getClass().getSimpleName());
            sendUnlessLeft(clientLeft, emitter, "error",
                    new ChatEvents.Error("The answer could not be finished. Please try again."));
        }
        emitter.complete();
    }

    private static void sendUnlessLeft(AtomicBoolean clientLeft, SseEmitter emitter, String name, Object data) {
        if (clientLeft.get()) {
            return;
        }
        try {
            emitter.send(SseEmitter.event().name(name).data(data, MediaType.APPLICATION_JSON));
        } catch (IOException | IllegalStateException e) {
            clientLeft.set(true);
        }
    }

    // Before anything is streamed, so the client gets a real status and a reason it can show
    @ExceptionHandler(DailyLimitException.class)
    ResponseEntity<ProblemDetail> dailyLimit(DailyLimitException e) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.TOO_MANY_REQUESTS, e.getMessage());
        problem.setProperty("code", e.code());
        Instant now = Instant.now();
        Instant midnight = now.truncatedTo(ChronoUnit.DAYS).plus(1, ChronoUnit.DAYS);
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                .header(HttpHeaders.RETRY_AFTER, String.valueOf(now.until(midnight, ChronoUnit.SECONDS) + 1))
                .header(HttpHeaders.ACCESS_CONTROL_EXPOSE_HEADERS, HttpHeaders.RETRY_AFTER)
                .body(problem);
    }

    @Override
    public void destroy() {
        executor.shutdownNow();
    }
}
