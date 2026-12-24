package com.dramaai.media;

import org.springframework.stereotype.Component;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

@Component
class MediaProcessRunner {
    String run(List<String> command, Path directory, Duration timeout, String operation, String taskId) {
        Process process;
        try {
            var builder = new ProcessBuilder(command);
            if (directory != null) {
                builder.directory(directory.toFile());
            }
            process = builder.start();
        } catch (IOException exception) {
            throw new MediaCallException(operation + " 无法启动，请检查可执行文件路径", taskId);
        }

        var output = new FutureTask<>(() -> readOutput(process.getInputStream()));
        var errors = new FutureTask<>(() -> readErrors(process.getErrorStream()));
        Thread.startVirtualThread(output);
        Thread.startVirtualThread(errors);
        try {
            process.getOutputStream().close();
            if (!process.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS)) {
                throw new MediaCallException(operation + " 执行超时", taskId);
            }
            String error = errors.get(5, TimeUnit.SECONDS);
            if (process.exitValue() != 0) {
                throw new MediaCallException(operation + " 退出码 " + process.exitValue()
                        + (error.isBlank() ? "" : "，" + error), taskId);
            }
            return output.get(5, TimeUnit.SECONDS);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new MediaCallException(operation + " 已中断", taskId);
        } catch (IOException | ExecutionException | TimeoutException exception) {
            throw new MediaCallException(operation + " 输出读取失败", taskId);
        } finally {
            if (process.isAlive()) {
                process.descendants().forEach(ProcessHandle::destroyForcibly);
                process.destroyForcibly();
                process.onExit().orTimeout(5, TimeUnit.SECONDS).exceptionally(ignored -> null).join();
            }
            output.cancel(true);
            errors.cancel(true);
        }
    }

    static String executable(String value) {
        Path path = Path.of(value);
        return path.getParent() == null ? value : path.toAbsolutePath().normalize().toString();
    }

    private static String readOutput(InputStream stream) throws IOException {
        try (stream) {
            byte[] bytes = stream.readNBytes(1024 * 1024);
            if (stream.transferTo(java.io.OutputStream.nullOutputStream()) > 0) {
                throw new IOException("Media command output too large");
            }
            return new String(bytes, StandardCharsets.UTF_8);
        }
    }

    private static String readErrors(InputStream stream) throws IOException {
        var tail = new ArrayDeque<String>();
        try (var reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (!line.isBlank()) {
                    if (tail.size() == 5) {
                        tail.removeFirst();
                    }
                    tail.addLast(line.substring(0, Math.min(350, line.length())));
                }
            }
        }
        return String.join(" | ", tail);
    }
}
