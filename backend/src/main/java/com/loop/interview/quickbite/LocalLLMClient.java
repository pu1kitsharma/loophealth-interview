package com.loop.interview.quickbite;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

// Runs the Apple Foundation Models adapter built by backend/local/build.sh, one process per model call.
@Component
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(name = "quickbite.provider", havingValue = "apple")
class LocalLLMClient implements LLMClient {
    private static final Logger log = LoggerFactory.getLogger(LocalLLMClient.class);
    private final ObjectMapper json;
    private final Path binary;

    @Autowired
    LocalLLMClient(ObjectMapper json, @Value("${quickbite.model-binary:}") String configured) {
        this(json, resolve(configured));
    }

    LocalLLMClient(ObjectMapper json, Path binary) {
        this.json = json;
        this.binary = binary;
    }

    // Works whether the JVM starts in backend/ (npm run dev:api) or the repo root (IDE launch).
    static Path resolve(String configured) {
        if (configured != null && !configured.isBlank()) return Path.of(configured).toAbsolutePath().normalize();
        for (var candidate : List.of(Path.of("target/quickbite-model"), Path.of("backend/target/quickbite-model")))
            if (Files.isExecutable(candidate)) return candidate.toAbsolutePath().normalize();
        return Path.of("target/quickbite-model").toAbsolutePath().normalize();
    }

    @Override
    public Step next(Prompt prompt) throws IOException {
        var output = run(json.writeValueAsBytes(prompt), Integer.toString(prompt.maxOutputTokens()));
        if (output.exit() != 0)
            throw new IOException("Local model failed (exit " + output.exit() + ", " + describe(output.exit()) + "): " + output.stderr());
        try {
            return json.readerFor(Step.class).with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .with(com.fasterxml.jackson.core.JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
                .readValue(output.stdout());
        } catch (IOException e) {
            throw new IOException("Local model returned an unreadable step (" + output.stdout().length + " bytes)", e);
        }
    }

    // Logs once at startup whether chat can work, so MODEL_UNAVAILABLE never needs guesswork.
    @EventListener(ApplicationReadyEvent.class)
    void checkOnStartup() {
        Thread.startVirtualThread(() -> {
            try {
                var output = run(new byte[0], "--check");
                if (output.exit() == 0) log.info("Local model ready: {}", binary);
                else log.warn("Local model not ready: {}. Chat will report MODEL_UNAVAILABLE.", describe(output.exit()));
                var source = binary.getParent().getParent().resolve("local/QuickBite.swift");
                if (Files.exists(source) && Files.getLastModifiedTime(source).compareTo(Files.getLastModifiedTime(binary)) > 0)
                    log.warn("Local model binary is older than {}. Run sh backend/local/build.sh and restart.", source);
            } catch (IOException e) {
                log.warn("Local model not ready: {}", e.getClass().getSimpleName());
            }
        });
    }

    ModelProcess.Output run(byte[] input, String... args) throws IOException {
        if (!Files.isExecutable(binary))
            throw new IOException("Model binary missing or not executable at " + binary + ". Run sh backend/local/build.sh");
        var command = new ArrayList<String>();
        command.add(binary.toString());
        command.addAll(List.of(args));
        return ModelProcess.run(new ProcessBuilder(command), input);
    }

    static String describe(int exit) {
        return switch (exit) {
            case 64 -> "bad arguments";
            case 65 -> "bad prompt";
            case 69 -> "Apple Intelligence model unavailable";
            case 70 -> "generation failed";
            case 137 -> "killed";
            default -> "exit " + exit;
        };
    }
}
