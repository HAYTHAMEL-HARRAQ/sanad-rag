package dev.sanad.library;

import com.fasterxml.jackson.annotation.JsonIgnore;
import dev.sanad.ingest.Language;
import java.nio.file.Path;

/** A document as shown in the library. {@code licence} and {@code source} are null for uploads. */
public record DocumentInfo(String id, String title, Language language, int pages, int passages, Status status,
                           String licence, String source, boolean uploaded, @JsonIgnore Path file) {

    public enum Status { INDEXING, READY, FAILED }

    DocumentInfo ready(Language detected, int pageCount, int passageCount) {
        return new DocumentInfo(id, title, detected, pageCount, passageCount, Status.READY, licence, source, uploaded, file);
    }

    DocumentInfo failed() {
        return new DocumentInfo(id, title, language, pages, passages, Status.FAILED, licence, source, uploaded, file);
    }
}
