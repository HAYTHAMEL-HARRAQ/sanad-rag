package dev.sanad.library;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.sanad.config.SanadProperties;
import dev.sanad.embed.Embedder;
import dev.sanad.ingest.Chunk;
import dev.sanad.ingest.Chunker;
import dev.sanad.ingest.Language;
import dev.sanad.ingest.PageText;
import dev.sanad.ingest.PdfReader;
import dev.sanad.library.DocumentInfo.Status;
import dev.sanad.search.PassageIndex;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.Normalizer;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

/** The documents the assistant can answer from: the sample corpus and the uploads. */
@Service
public class DocumentLibrary {

    private static final Logger log = LoggerFactory.getLogger(DocumentLibrary.class);
    private static final byte[] PDF_MAGIC = "%PDF-".getBytes(StandardCharsets.US_ASCII);

    /** One line of corpus/sources.json. */
    record Source(String file, String title, String licence, String source) {
    }

    private final Map<String, DocumentInfo> documents = new ConcurrentHashMap<>();
    /** One at a time: the embedding model already uses every core. */
    private final ExecutorService indexing = Executors.newSingleThreadExecutor();
    private final SanadProperties properties;
    private final PdfReader reader;
    private final Chunker chunker;
    private final Embedder embedder;
    private final PassageIndex index;
    private final ObjectMapper json;
    private final Path uploads;

    public DocumentLibrary(SanadProperties properties, PdfReader reader, Chunker chunker, Embedder embedder,
                           PassageIndex index, ObjectMapper json) throws IOException {
        this.properties = properties;
        this.reader = reader;
        this.chunker = chunker;
        this.embedder = embedder;
        this.index = index;
        this.json = json;
        this.uploads = Files.createDirectories(properties.dataDir().resolve("uploads"));
    }

    @EventListener(ApplicationReadyEvent.class)
    void indexExistingDocuments() throws IOException {
        Map<String, Source> sources = readSources();
        for (Path file : pdfsIn(properties.corpusDir())) {
            Source source = sources.get(file.getFileName().toString());
            register(file, slug(file), source == null ? titleOf(file) : source.title(),
                    source == null ? null : source.licence(), source == null ? null : source.source(), false);
        }
        for (Path file : pdfsIn(uploads)) {
            // Uploads are stored as <id>__<title>.pdf
            String[] parts = titleOf(file).split("__", 2);
            register(file, parts[0], parts.length > 1 ? parts[1] : parts[0], null, null, true);
        }
    }

    public List<DocumentInfo> list() {
        return documents.values().stream()
                .sorted(Comparator.comparing(DocumentInfo::uploaded).thenComparing(DocumentInfo::title))
                .toList();
    }

    public DocumentInfo get(String id) {
        return Optional.ofNullable(documents.get(id)).orElseThrow(() -> new NoSuchElementException("Unknown document"));
    }

    public boolean isIndexing() {
        return documents.values().stream().anyMatch(d -> d.status() == Status.INDEXING);
    }

    public DocumentInfo upload(String fileName, byte[] content) throws IOException {
        if (!startsWithPdfMagic(content)) {
            throw new InvalidDocumentException("This file is not a PDF.");
        }
        String title = titleOf(Path.of(fileName == null ? "document.pdf" : fileName).getFileName())
                .replaceAll("[^\\p{L}\\p{M}\\p{N} ._()-]", " ").replaceAll("[\\s_]+", " ").strip();
        if (title.length() > 80) {
            title = title.substring(0, 80).strip();
        }
        String id = "upload-" + UUID.randomUUID().toString().substring(0, 8);
        Path file = uploads.resolve(id + "__" + (title.isEmpty() ? "document" : title) + ".pdf");
        Files.write(file, content);
        return register(file, id, title.isEmpty() ? "document" : title, null, null, true);
    }

    public void delete(String id) throws IOException {
        DocumentInfo document = get(id);
        if (!document.uploaded()) {
            throw new InvalidDocumentException("Documents of the sample corpus can't be deleted here.");
        }
        documents.remove(id);
        index.remove(id);
        Files.deleteIfExists(document.file());
    }

    private DocumentInfo register(Path file, String id, String title, String licence, String source, boolean uploaded) {
        DocumentInfo document =
                new DocumentInfo(id, title, null, 0, 0, Status.INDEXING, licence, source, uploaded, file);
        documents.put(id, document);
        indexing.submit(() -> index(document));
        return document;
    }

    private void index(DocumentInfo document) {
        try {
            List<PageText> pages = reader.read(document.file());
            List<Chunk> chunks = chunker.split(pages);
            if (chunks.isEmpty()) {
                throw new InvalidDocumentException("No text found. Scanned pages need OCR first.");
            }
            List<float[]> vectors = embedder.embedPassages(document.title(), chunks.stream().map(Chunk::text).toList());
            Language language = Language.detect(chunks.stream().map(Chunk::text).collect(Collectors.joining("\n")));
            index.put(document.id(), chunks, vectors);
            if (documents.computeIfPresent(document.id(),
                    (id, d) -> d.ready(language, pages.size(), chunks.size())) == null) {
                // Deleted while it was being read
                index.remove(document.id());
            }
            log.info("Indexed {}: {} pages, {} passages", document.id(), pages.size(), chunks.size());
        } catch (IOException | RuntimeException e) {
            log.warn("Could not index {}: {}", document.id(), e.toString());
            documents.computeIfPresent(document.id(), (id, d) -> d.failed());
        }
    }

    private Map<String, Source> readSources() throws IOException {
        Path file = properties.corpusDir().resolve("sources.json");
        if (!Files.exists(file)) {
            return Map.of();
        }
        return json.readValue(file.toFile(), new TypeReference<List<Source>>() { }).stream()
                .collect(Collectors.toMap(Source::file, source -> source));
    }

    private static List<Path> pdfsIn(Path directory) throws IOException {
        if (!Files.isDirectory(directory)) {
            return List.of();
        }
        try (Stream<Path> files = Files.list(directory)) {
            return files.filter(f -> f.toString().toLowerCase(Locale.ROOT).endsWith(".pdf")).sorted().toList();
        }
    }

    private static boolean startsWithPdfMagic(byte[] content) {
        for (int i = 0; i < PDF_MAGIC.length; i++) {
            if (content.length <= i || content[i] != PDF_MAGIC[i]) {
                return false;
            }
        }
        return true;
    }

    private static String titleOf(Path file) {
        return file.getFileName().toString().replaceFirst("(?i)\\.pdf$", "");
    }

    private static String slug(Path file) {
        return Normalizer.normalize(titleOf(file), Normalizer.Form.NFD).toLowerCase(Locale.ROOT)
                .replaceAll("\\p{M}", "").replaceAll("[^a-z0-9.]+", "-");
    }

    @PreDestroy
    void stop() {
        indexing.shutdownNow();
    }
}
