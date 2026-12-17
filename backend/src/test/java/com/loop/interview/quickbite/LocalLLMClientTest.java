package com.loop.interview.quickbite;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static com.loop.interview.quickbite.LLMClient.*;
import static org.junit.jupiter.api.Assertions.*;

// Drives LocalLLMClient against stub executables: no Spring, database or Apple Intelligence needed.
class LocalLLMClientTest {
    @TempDir Path dir;
    private final ObjectMapper json = new ObjectMapper();
    private final Prompt prompt = new Prompt(List.of(), "hello", List.of(), 240);

    private LocalLLMClient stub(String body) throws IOException {
        var script = Files.writeString(dir.resolve("model"), "#!/bin/sh\n" + body + "\n");
        Files.setPosixFilePermissions(script, PosixFilePermissions.fromString("rwx------"));
        return new LocalLLMClient(json, script);
    }

    @Test
    void returnsStepAndPassesPromptAndTokenCap() throws Exception {
        var client = stub("""
            [ "$1" = 240 ] || exit 64
            grep -q '"message":"hello"' || exit 65
            printf '{"text":"Hi","tool":"answer","args":{}}'""");
        var step = client.next(prompt);
        assertEquals("answer", step.tool());
        assertEquals("Hi", step.text());
    }

    @Test
    void missingBinaryNamesPathAndBuildCommand() {
        var client = new LocalLLMClient(json, dir.resolve("absent"));
        var error = assertThrows(IOException.class, () -> client.next(prompt));
        assertTrue(error.getMessage().contains(dir.resolve("absent").toString()));
        assertTrue(error.getMessage().contains("build.sh"));
    }

    @Test
    void failureCarriesExitReasonAndStderr() throws Exception {
        var client = stub("""
            cat >/dev/null
            echo 'Apple Intelligence model unavailable: appleIntelligenceNotEnabled' >&2
            exit 69""");
        var error = assertThrows(IOException.class, () -> client.next(prompt));
        assertTrue(error.getMessage().contains("exit 69"), error.getMessage());
        assertTrue(error.getMessage().contains("appleIntelligenceNotEnabled"), error.getMessage());
    }

    @Test
    void earlyExitWithoutReadingPromptIsReportedNotHidden() throws Exception {
        var client = stub("echo 'usage: quickbite-model' >&2; exit 64");
        var big = new Prompt(List.of(), "x".repeat(500_000), List.of(), 240);
        var error = assertThrows(IOException.class, () -> client.next(big));
        assertTrue(error.getMessage().contains("bad arguments"), error.getMessage());
    }

    @Test
    void largeOutputOnBothStreamsDoesNotDeadlock() throws Exception {
        var client = stub("""
            head -c 2000000 /dev/zero | tr '\\0' e >&2
            head -c 2000000 /dev/zero | tr '\\0' o
            cat >/dev/null""");
        assertTimeoutPreemptively(Duration.ofSeconds(20), () -> {
            var error = assertThrows(IOException.class, () -> client.next(prompt));
            assertTrue(error.getMessage().contains("unreadable step"), error.getMessage());
        });
    }

    @Test
    void malformedStepIsRejected() throws Exception {
        var client = stub("cat >/dev/null; printf 'not json'");
        assertThrows(IOException.class, () -> client.next(prompt));
        var trailing = stub("cat >/dev/null; printf '{\"text\":\"a\",\"tool\":\"answer\",\"args\":{}} extra'");
        assertThrows(IOException.class, () -> trailing.next(prompt));
    }

    @Test
    void cancellationKillsTheModelProcess() throws Exception {
        var pidFile = dir.resolve("pid");
        var client = stub("echo $$ > '" + pidFile + "'\nexec sleep 30");
        var thrown = new AtomicReference<Throwable>();
        var caller = Thread.startVirtualThread(() -> {
            try { client.next(prompt); } catch (Throwable t) { thrown.set(t); }
        });
        long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        while (Files.notExists(pidFile) || Files.readString(pidFile).isBlank()) {
            assertTrue(System.nanoTime() < deadline, "stub never started");
            Thread.sleep(20);
        }
        long pid = Long.parseLong(Files.readString(pidFile).strip());
        caller.interrupt();
        caller.join(Duration.ofSeconds(5));
        assertFalse(caller.isAlive(), "client ignored cancellation");
        assertInstanceOf(InterruptedIOException.class, thrown.get());
        var process = ProcessHandle.of(pid);
        if (process.isPresent())
            process.get().onExit().get(5, java.util.concurrent.TimeUnit.SECONDS);
        assertFalse(ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false), "model process left running");
    }

    @Test
    void resolvePrefersConfiguredPath() {
        assertEquals(Path.of("/opt/model").toAbsolutePath(), LocalLLMClient.resolve("/opt/model"));
        assertTrue(LocalLLMClient.resolve("").isAbsolute());
    }
}
