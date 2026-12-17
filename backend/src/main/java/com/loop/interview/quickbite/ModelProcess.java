package com.loop.interview.quickbite;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import static java.nio.charset.StandardCharsets.UTF_8;

final class ModelProcess {
    private static final int MAX_STDOUT = 64 * 1024;
    private static final int MAX_STDERR = 4 * 1024;
    // Backstop only: ModelBudget enforces the real per-call timeout and cancels the calling thread.
    private static final long HARD_TIMEOUT_SECONDS = 60;

    record Output(int exit, byte[] stdout, String stderr) {}

    static Output run(ProcessBuilder command, byte[] input) throws IOException {
        var process = command.start();
        var io = Executors.newVirtualThreadPerTaskExecutor();
        try {
            // Separate threads so a full pipe can never deadlock, and waitFor stays interruptible on timeout.
            Future<?> writer = io.submit(() -> {
                try (var stdin = process.getOutputStream()) { stdin.write(input); }
                return null;
            });
            Future<byte[]> stdout = io.submit(() -> read(process.getInputStream(), MAX_STDOUT));
            Future<byte[]> stderr = io.submit(() -> read(process.getErrorStream(), MAX_STDERR));
            if (!process.waitFor(HARD_TIMEOUT_SECONDS, TimeUnit.SECONDS))
                throw new IOException("Local model did not finish within " + HARD_TIMEOUT_SECONDS + "s");
            try {
                writer.get();
            } catch (ExecutionException ignored) {
                // Broken pipe: the process exited before reading the prompt. Its exit code and stderr explain why.
            }
            return new Output(process.exitValue(), stdout.get(), new String(stderr.get(), UTF_8).strip());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new InterruptedIOException("Local model call cancelled");
        } catch (ExecutionException e) {
            throw new IOException("Could not read local model output", e.getCause());
        } finally {
            process.destroyForcibly();
            io.shutdownNow();
        }
    }

    // Keeps the first `limit` bytes and drains the rest so the process never blocks on a full pipe.
    private static byte[] read(InputStream stream, int limit) throws IOException {
        var kept = new ByteArrayOutputStream();
        var buffer = new byte[8192];
        for (int n; (n = stream.read(buffer)) != -1; )
            kept.write(buffer, 0, Math.max(0, Math.min(n, limit - kept.size())));
        return kept.toByteArray();
    }

}
