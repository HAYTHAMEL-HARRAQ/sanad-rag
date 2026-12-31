package dev.sanad.search;

import dev.sanad.config.SanadProperties;
import dev.sanad.ingest.Box;
import dev.sanad.ingest.Chunk;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.apache.lucene.analysis.Analyzer;
import org.apache.lucene.analysis.TokenStream;
import org.apache.lucene.analysis.ar.ArabicAnalyzer;
import org.apache.lucene.analysis.en.EnglishAnalyzer;
import org.apache.lucene.analysis.fr.FrenchAnalyzer;
import org.apache.lucene.analysis.miscellaneous.PerFieldAnalyzerWrapper;
import org.apache.lucene.analysis.standard.StandardAnalyzer;
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute;
import org.apache.lucene.document.Document;
import org.apache.lucene.document.Field;
import org.apache.lucene.document.KnnFloatVectorField;
import org.apache.lucene.document.StoredField;
import org.apache.lucene.document.StringField;
import org.apache.lucene.document.TextField;
import org.apache.lucene.index.IndexWriter;
import org.apache.lucene.index.IndexWriterConfig;
import org.apache.lucene.index.Term;
import org.apache.lucene.index.VectorSimilarityFunction;
import org.apache.lucene.search.BooleanClause;
import org.apache.lucene.search.BooleanQuery;
import org.apache.lucene.search.DisjunctionMaxQuery;
import org.apache.lucene.search.IndexSearcher;
import org.apache.lucene.search.KnnFloatVectorQuery;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.ScoreDoc;
import org.apache.lucene.search.SearcherManager;
import org.apache.lucene.search.TermQuery;
import org.apache.lucene.store.Directory;
import org.apache.lucene.store.FSDirectory;
import org.springframework.stereotype.Component;

/** Keyword index and vector index of the passages, both in one Lucene directory. */
@Component
public class PassageIndex {

    private static final String DOCUMENT = "document";
    private static final String VECTOR = "vector";
    private static final List<String> TEXT_FIELDS = List.of("text_fr", "text_en", "text_ar");
    /** Candidates taken from each list before merging, and the usual constant of reciprocal rank fusion. */
    private static final int FUSION_DEPTH = 30;
    private static final int FUSION_K = 60;

    private final Analyzer analyzer = new PerFieldAnalyzerWrapper(new StandardAnalyzer(), Map.of(
            "text_fr", new FrenchAnalyzer(), "text_en", new EnglishAnalyzer(), "text_ar", new ArabicAnalyzer()));
    private final Directory directory;
    private final IndexWriter writer;
    private final SearcherManager searchers;

    public PassageIndex(SanadProperties properties) throws IOException {
        directory = FSDirectory.open(Files.createDirectories(properties.dataDir().resolve("index")));
        writer = new IndexWriter(directory, new IndexWriterConfig(analyzer)
                .setOpenMode(IndexWriterConfig.OpenMode.CREATE));
        searchers = new SearcherManager(writer, null);
    }

    /** Replaces the passages of a document. */
    public void put(String documentId, List<Chunk> chunks, List<float[]> vectors) {
        List<Document> documents = new ArrayList<>();
        for (int i = 0; i < chunks.size(); i++) {
            documents.add(toLucene(documentId, chunks.get(i), vectors.get(i)));
        }
        try {
            writer.updateDocuments(new Term(DOCUMENT, documentId), documents);
            writer.commit();
            searchers.maybeRefreshBlocking();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public void remove(String documentId) {
        try {
            writer.deleteDocuments(new Term(DOCUMENT, documentId));
            writer.commit();
            searchers.maybeRefreshBlocking();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public List<Passage> searchKeywords(String question, int limit) {
        List<Query> perLanguage = TEXT_FIELDS.stream().map(field -> termsQuery(field, question)).toList();
        // The best language wins; adding them up would count a word shared by two analyzers twice.
        return run(new DisjunctionMaxQuery(perLanguage, 0f), limit, false);
    }

    /** Scores are cosine similarities. The vector must have length 1. */
    public List<Passage> searchVectors(float[] question, int limit) {
        return run(new KnnFloatVectorQuery(VECTOR, question, Math.max(limit, FUSION_DEPTH)), limit, true);
    }

    /** Reciprocal rank fusion: ranks are comparable between the two lists, scores are not. */
    public List<Passage> searchBoth(String question, float[] vector, int limit) {
        Map<String, Passage> passages = new LinkedHashMap<>();
        Map<String, Double> scores = new LinkedHashMap<>();
        for (List<Passage> ranking : List.of(searchVectors(vector, FUSION_DEPTH), searchKeywords(question, FUSION_DEPTH))) {
            for (int rank = 0; rank < ranking.size(); rank++) {
                Passage passage = ranking.get(rank);
                passages.putIfAbsent(passage.key(), passage);
                scores.merge(passage.key(), 1.0 / (FUSION_K + rank + 1), Double::sum);
            }
        }
        return passages.entrySet().stream()
                .map(entry -> entry.getValue().withScore(scores.get(entry.getKey())))
                .sorted(Comparator.comparingDouble(Passage::score).reversed())
                .limit(limit)
                .toList();
    }

    private Query termsQuery(String field, String question) {
        BooleanQuery.Builder query = new BooleanQuery.Builder();
        terms(field, question).forEach(term ->
                query.add(new TermQuery(new Term(field, term)), BooleanClause.Occur.SHOULD));
        return query.build();
    }

    private Collection<String> terms(String field, String text) {
        List<String> terms = new ArrayList<>();
        try (TokenStream tokens = analyzer.tokenStream(field, text)) {
            CharTermAttribute term = tokens.addAttribute(CharTermAttribute.class);
            tokens.reset();
            while (tokens.incrementToken()) {
                terms.add(term.toString());
            }
            tokens.end();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return terms.stream().distinct().toList();
    }

    private List<Passage> run(Query query, int limit, boolean cosine) {
        try {
            IndexSearcher searcher = searchers.acquire();
            try {
                List<Passage> passages = new ArrayList<>();
                for (ScoreDoc hit : searcher.search(query, limit).scoreDocs) {
                    // Lucene maps a dot product d to (1 + d) / 2 to keep scores positive.
                    double score = cosine ? 2 * hit.score - 1 : hit.score;
                    passages.add(fromLucene(searcher.storedFields().document(hit.doc), score));
                }
                return passages;
            } finally {
                searchers.release(searcher);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static Document toLucene(String documentId, Chunk chunk, float[] vector) {
        Document document = new Document();
        document.add(new StringField(DOCUMENT, documentId, Field.Store.YES));
        document.add(new StoredField("page", chunk.page()));
        document.add(new StoredField("position", chunk.position()));
        document.add(new StoredField("text", chunk.text()));
        document.add(new StoredField("boxes", encode(chunk.boxes())));
        TEXT_FIELDS.forEach(field -> document.add(new TextField(field, chunk.text(), Field.Store.NO)));
        document.add(new KnnFloatVectorField(VECTOR, vector, VectorSimilarityFunction.DOT_PRODUCT));
        return document;
    }

    private static Passage fromLucene(Document document, double score) {
        return new Passage(document.get(DOCUMENT), document.getField("page").numericValue().intValue(),
                document.getField("position").numericValue().intValue(), document.get("text"),
                decode(document.get("boxes")), score);
    }

    private static String encode(List<Box> boxes) {
        return boxes.stream()
                .map(b -> b.x() + "," + b.y() + "," + b.width() + "," + b.height())
                .collect(Collectors.joining(";"));
    }

    private static List<Box> decode(String boxes) {
        return Arrays.stream(boxes.split(";")).map(box -> {
            String[] v = box.split(",");
            return new Box(Float.parseFloat(v[0]), Float.parseFloat(v[1]), Float.parseFloat(v[2]), Float.parseFloat(v[3]));
        }).toList();
    }

    @PreDestroy
    void close() throws IOException {
        searchers.close();
        writer.close();
        directory.close();
    }
}
