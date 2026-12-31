package dev.sanad.answer;

import dev.sanad.answer.Answer.Reason;
import dev.sanad.answer.Answer.Source;
import dev.sanad.config.SanadProperties;
import dev.sanad.ingest.Language;
import dev.sanad.library.DocumentLibrary;
import dev.sanad.search.Passage;
import dev.sanad.search.Retriever;
import dev.sanad.search.SearchMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.stereotype.Service;

/** Finds passages, has the LLM answer from them, and refuses when the answer can't be tied to a page. */
@Service
public class AnswerService {

    /** Follows an answer while it is written. */
    public interface Listener {
        void onSources(List<Source> sources);

        void onText(String text);
    }

    private static final Listener SILENT = new Listener() {
        @Override
        public void onSources(List<Source> sources) {
        }

        @Override
        public void onText(String text) {
        }
    };

    private final Retriever retriever;
    private final DocumentLibrary library;
    private final ChatClient llm;
    private final SanadProperties.Retrieval settings;

    public AnswerService(Retriever retriever, DocumentLibrary library, ChatClient.Builder llm,
                         SanadProperties properties) {
        this.retriever = retriever;
        this.library = library;
        this.llm = llm.build();
        this.settings = properties.retrieval();
    }

    public Answer answer(String question, SearchMode mode) {
        return answer(question, mode, SILENT);
    }

    /** @param requestedMode null for the configured one */
    public Answer answer(String question, SearchMode requestedMode, Listener listener) {
        long start = System.nanoTime();
        SearchMode mode = requestedMode == null ? settings.mode() : requestedMode;
        Language language = Language.detect(question);
        Retriever.Result found = retriever.retrieve(question, mode, settings.topK());
        long retrievalMillis = millisSince(start);

        List<Source> sources = number(found.passages());
        listener.onSources(sources);
        Double similarity = Double.isNaN(found.similarity()) ? null : found.similarity();
        if (sources.isEmpty() || (similarity != null && similarity < settings.minSimilarity())) {
            return refuse(question, language, Reason.NOTHING_CLOSE, sources, similarity, retrievalMillis, start);
        }

        String raw = ask(Prompt.user(question, language, sources), listener);
        if (raw.isBlank() || raw.contains(Prompt.NO_ANSWER)) {
            return refuse(question, language, Reason.NOT_IN_PASSAGES, sources, similarity, retrievalMillis, start);
        }
        String text = Citations.clean(raw, sources.size());
        Set<Integer> cited = Citations.numbers(text);
        if (cited.isEmpty()) {
            return refuse(question, language, Reason.NO_CITATION, sources, similarity, retrievalMillis, start);
        }
        List<Source> marked = sources.stream()
                .map(s -> new Source(s.number(), s.title(), cited.contains(s.number()), s.passage()))
                .toList();
        String citedText = marked.stream().filter(Source::cited)
                .map(s -> s.title() + "\n" + s.passage().text()).collect(Collectors.joining("\n"));
        // A number repeated from the question is not a claim of the answer.
        List<String> unverified = Citations.unverifiedNumbers(text, citedText + "\n" + question);
        return new Answer(question, language, true, text, null, marked, similarity, unverified, retrievalMillis,
                millisSince(start));
    }

    /** Streams the reply, holding back the first characters until they can't be the refusal keyword. */
    private String ask(String prompt, Listener listener) {
        StringBuilder reply = new StringBuilder();
        Consumer<String> append = piece -> {
            boolean wasOpen = !mayBeRefusal(reply);
            reply.append(piece);
            if (!mayBeRefusal(reply)) {
                listener.onText(wasOpen ? piece : reply.toString());
            }
        };
        llm.prompt().system(Prompt.system()).user(prompt).stream().content().toStream().forEach(append);
        return reply.toString();
    }

    private static boolean mayBeRefusal(CharSequence reply) {
        String text = reply.toString().stripLeading();
        return Prompt.NO_ANSWER.startsWith(text) || text.startsWith(Prompt.NO_ANSWER);
    }

    private List<Source> number(List<Passage> passages) {
        List<Source> sources = new ArrayList<>();
        for (Passage passage : passages) {
            sources.add(new Source(sources.size() + 1, library.get(passage.documentId()).title(), false, passage));
        }
        return sources;
    }

    private static Answer refuse(String question, Language language, Reason reason, List<Source> sources,
                                 Double similarity, long retrievalMillis, long start) {
        return new Answer(question, language, false, Prompt.refusal(language), reason, sources, similarity,
                List.of(), retrievalMillis, millisSince(start));
    }

    private static long millisSince(long start) {
        return (System.nanoTime() - start) / 1_000_000;
    }
}
