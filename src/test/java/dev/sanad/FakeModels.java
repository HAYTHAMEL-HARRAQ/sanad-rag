package dev.sanad;

import java.util.List;
import java.util.Locale;
import java.util.stream.IntStream;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.Embedding;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.embedding.EmbeddingRequest;
import org.springframework.ai.embedding.EmbeddingResponse;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import reactor.core.publisher.Flux;

/** Stand-ins for the two models, so the tests need neither a download nor a server. */
@TestConfiguration
public class FakeModels {

    /** Repeats whatever a test puts in {@code reply}, a few letters at a time like a real model. */
    public static class ScriptedChatModel implements ChatModel {
        public volatile String reply = "";
        public volatile Prompt lastPrompt;

        @Override
        public ChatResponse call(Prompt prompt) {
            lastPrompt = prompt;
            return response(reply);
        }

        @Override
        public Flux<ChatResponse> stream(Prompt prompt) {
            lastPrompt = prompt;
            return Flux.fromStream(IntStream.iterate(0, i -> i < reply.length(), i -> i + 4)
                    .mapToObj(i -> response(reply.substring(i, Math.min(i + 4, reply.length())))));
        }

        private static ChatResponse response(String text) {
            return new ChatResponse(List.of(new Generation(new AssistantMessage(text))));
        }
    }

    /** Counts words into 64 buckets: close enough to an embedding for texts that share words. */
    public static class BagOfWordsModel implements EmbeddingModel {
        @Override
        public EmbeddingResponse call(EmbeddingRequest request) {
            return new EmbeddingResponse(request.getInstructions().stream()
                    .map(text -> new Embedding(embed(text), 0)).toList());
        }

        @Override
        public float[] embed(Document document) {
            return embed(document.getText());
        }

        @Override
        public float[] embed(String text) {
            float[] vector = new float[64];
            vector[0] = 0.1f;
            for (String word : text.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}]+")) {
                if (word.length() > 3) {
                    vector[Math.floorMod(word.hashCode(), 64)]++;
                }
            }
            return vector;
        }
    }

    @Bean
    ScriptedChatModel chatModel() {
        return new ScriptedChatModel();
    }

    @Bean
    BagOfWordsModel embeddingModel() {
        return new BagOfWordsModel();
    }
}
