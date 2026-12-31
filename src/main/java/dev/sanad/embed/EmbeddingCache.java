package dev.sanad.embed;

import dev.sanad.config.SanadProperties;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Vectors by hash of model and text. The file shipped with the repository is read-only; new vectors are
 * appended to a second file in the data directory.
 */
@Component
public class EmbeddingCache {

    private static final Logger log = LoggerFactory.getLogger(EmbeddingCache.class);
    private static final int KEY_BYTES = 32;

    private final Map<String, float[]> vectors = new ConcurrentHashMap<>();
    private final Path writable;

    public EmbeddingCache(SanadProperties properties) throws IOException {
        writable = Files.createDirectories(properties.dataDir()).resolve("embeddings.bin");
        for (Path file : List.of(properties.embeddingCache(), writable)) {
            if (Files.isRegularFile(file)) {
                read(file);
            }
        }
        log.info("{} embeddings in cache", vectors.size());
    }

    float[] get(String model, String text) {
        return vectors.get(key(model, text));
    }

    synchronized void put(String model, String text, float[] vector) {
        String key = key(model, text);
        vectors.put(key, vector);
        try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(
                Files.newOutputStream(writable, StandardOpenOption.CREATE, StandardOpenOption.APPEND)))) {
            out.write(HexFormat.of().parseHex(key));
            out.writeInt(vector.length);
            for (float v : vector) {
                out.writeShort(Float.floatToFloat16(v));
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private void read(Path file) throws IOException {
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(Files.newInputStream(file)))) {
            while (true) {
                byte[] key = in.readNBytes(KEY_BYTES);
                if (key.length < KEY_BYTES) {
                    return;
                }
                float[] vector = new float[in.readInt()];
                for (int i = 0; i < vector.length; i++) {
                    vector[i] = Float.float16ToFloat(in.readShort());
                }
                // Half precision moves the length by a hair, and Lucene wants exactly 1.
                vectors.put(HexFormat.of().formatHex(key), Embedder.normalize(vector));
            }
        } catch (EOFException e) {
            log.warn("{} ends in the middle of a vector; the last one is computed again", file);
        }
    }

    private static String key(String model, String text) {
        try {
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            sha.update(model.getBytes(StandardCharsets.UTF_8));
            sha.update((byte) 0);
            return HexFormat.of().formatHex(sha.digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
