package dev.sanad.web;

import dev.sanad.answer.Answer;
import dev.sanad.answer.Answer.Source;
import dev.sanad.answer.AnswerService;
import dev.sanad.config.SanadProperties;
import dev.sanad.library.DocumentInfo;
import dev.sanad.library.DocumentLibrary;
import dev.sanad.library.InvalidDocumentException;
import dev.sanad.search.Retriever;
import dev.sanad.search.SearchMode;
import jakarta.annotation.PreDestroy;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
@RequestMapping("/api")
class ApiController {

    private static final Logger log = LoggerFactory.getLogger(ApiController.class);

    /** @param mode optional, to compare keyword and semantic search */
    record Question(@NotBlank @Size(max = 1000) String question, SearchMode mode) {
    }

    record Library(boolean uploadsEnabled, List<DocumentInfo> documents) {
    }

    private final AnswerService answers;
    private final Retriever retriever;
    private final DocumentLibrary library;
    private final PageImages pageImages;
    private final boolean uploadsEnabled;
    private final ExecutorService streams = Executors.newVirtualThreadPerTaskExecutor();

    ApiController(AnswerService answers, Retriever retriever, DocumentLibrary library, PageImages pageImages,
                  SanadProperties properties) {
        this.answers = answers;
        this.retriever = retriever;
        this.library = library;
        this.pageImages = pageImages;
        this.uploadsEnabled = properties.uploadsEnabled();
    }

    @PostMapping("/ask")
    Answer ask(@Valid @RequestBody Question request) {
        return answers.answer(request.question(), request.mode());
    }

    /** Same as /ask as server-sent events: {@code sources}, then {@code text} pieces, then {@code answer}. */
    @PostMapping(path = "/ask/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    SseEmitter askAndStream(@Valid @RequestBody Question request) {
        SseEmitter events = new SseEmitter(Duration.ofMinutes(5).toMillis());
        streams.submit(() -> {
            try {
                Answer answer = answers.answer(request.question(), request.mode(), new AnswerService.Listener() {
                    @Override
                    public void onSources(List<Source> sources) {
                        send(events, "sources", sources);
                    }

                    @Override
                    public void onText(String text) {
                        send(events, "text", Map.of("text", text));
                    }
                });
                send(events, "answer", answer);
                events.complete();
            } catch (UncheckedIOException e) {
                log.debug("The reader left before the end of the answer");
            } catch (RuntimeException e) {
                log.warn("Could not answer: {}", e.toString());
                sendQuietly(events, "error", Map.of("message", ApiErrors.MODEL_UNAVAILABLE));
                events.complete();
            }
        });
        return events;
    }

    /** Retrieval alone, for the evaluation and for debugging. */
    @GetMapping("/search")
    Retriever.Result search(@RequestParam @NotBlank @Size(max = 1000) String q,
                            @RequestParam(defaultValue = "SEMANTIC") SearchMode mode,
                            @RequestParam(defaultValue = "10") @Min(1) @Max(50) int limit) {
        return retriever.retrieve(q, mode, limit);
    }

    @GetMapping("/documents")
    Library documents() {
        return new Library(uploadsEnabled, library.list());
    }

    @PostMapping("/documents")
    @ResponseStatus(HttpStatus.ACCEPTED)
    DocumentInfo upload(@RequestParam MultipartFile file) throws IOException {
        requireUploads();
        return library.upload(file.getOriginalFilename(), file.getBytes());
    }

    @DeleteMapping("/documents/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@PathVariable String id) throws IOException {
        requireUploads();
        library.delete(id);
    }

    @GetMapping("/documents/{id}/file")
    ResponseEntity<Resource> file(@PathVariable String id) {
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF)
                .body(new FileSystemResource(library.get(id).file()));
    }

    @GetMapping("/documents/{id}/pages/{page}.png")
    ResponseEntity<byte[]> page(@PathVariable String id, @PathVariable int page) throws IOException {
        return ResponseEntity.ok().contentType(MediaType.IMAGE_PNG)
                .cacheControl(CacheControl.maxAge(Duration.ofHours(1)))
                .body(pageImages.png(library.get(id).file(), page));
    }

    private void requireUploads() {
        if (!uploadsEnabled) {
            throw new InvalidDocumentException("Uploads are turned off on this server.");
        }
    }

    private static void send(SseEmitter events, String name, Object data) {
        try {
            events.send(SseEmitter.event().name(name).data(data, MediaType.APPLICATION_JSON));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void sendQuietly(SseEmitter events, String name, Object data) {
        try {
            send(events, name, data);
        } catch (RuntimeException e) {
            log.debug("The reader left before the error message");
        }
    }

    @PreDestroy
    void stop() {
        streams.shutdownNow();
    }
}
