package com.dramaai.media;

import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Pattern;

import static java.nio.file.StandardCopyOption.ATOMIC_MOVE;
import static java.nio.file.StandardCopyOption.REPLACE_EXISTING;

@Component
public class MediaStorageService {
    public static final String URL_PREFIX = "/media/";
    private static final Pattern ARTIFACT = Pattern.compile(
            "(?:projects/[0-9]+/(?:final\\.mp4|shots/[0-9]+/v[0-9]+/(?:audio\\.mp3|image\\.png|shot\\.(?:srt|mp4)))"
                    + "|cache/[a-f0-9]{64}/(?:audio\\.mp3|image\\.png|shot\\.srt))");
    private final Path root;

    public MediaStorageService(MediaProperties settings) {
        root = settings.storageDir().toAbsolutePath().normalize();
    }

    Path root() {
        return root;
    }

    public Path shotFile(ShotMediaContext shot, String name) {
        return checkedPath("projects/%d/shots/%d/v%d/%s".formatted(shot.projectId(), shot.shotId(), shot.version(), name));
    }

    public Path finalFile(long projectId) {
        return checkedPath("projects/%d/final.mp4".formatted(projectId));
    }

    public String url(Path path) {
        String relative = root.relativize(path.toAbsolutePath().normalize()).toString().replace('\\', '/');
        checkedPath(relative);
        return URL_PREFIX + relative;
    }

    public Path resolve(String url) {
        if (url == null || !url.startsWith(URL_PREFIX)) {
            throw new IllegalArgumentException("需要本地媒体 URL");
        }
        Path file = checkedPath(url.substring(URL_PREFIX.length()));
        if (!Files.isRegularFile(file)) {
            throw new IllegalArgumentException("本地媒体文件不存在");
        }
        return file;
    }

    public boolean isAvailable(String url) {
        try {
            return Files.size(resolve(url)) > 0;
        } catch (IOException | IllegalArgumentException exception) {
            return false;
        }
    }

    public void save(Path file, byte[] bytes) throws IOException {
        if (bytes.length == 0) {
            throw new IOException("媒体文件为空");
        }
        Path temporary = temporarySibling(file, ".part");
        try {
            Files.write(temporary, bytes);
            publish(temporary, file);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    String preserveCachedArtifact(String url, String hash) {
        Path source = resolve(url);
        String directory = "cache/" + hash + "/";
        Path destination = checkedPath(directory + source.getFileName());
        try {
            if ("audio.mp3".equals(source.getFileName().toString())) {
                Path srt = source.resolveSibling("shot.srt");
                if (isAvailable(url(srt))) {
                    copy(srt, checkedPath(directory + "shot.srt"));
                }
            }
            copy(source, destination);
            return url(destination);
        } catch (IOException exception) {
            throw new IllegalStateException("无法保存本地媒体缓存", exception);
        }
    }

    private void copy(Path source, Path destination) throws IOException {
        Path temporary = temporarySibling(destination, ".part");
        try {
            Files.copy(source, temporary, REPLACE_EXISTING);
            publish(temporary, destination);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    Path temporarySibling(Path file, String suffix) throws IOException {
        url(file);
        Files.createDirectories(file.getParent());
        url(file);
        return Files.createTempFile(file.getParent(), ".media-", suffix);
    }

    void publish(Path temporary, Path file) throws IOException {
        url(file);
        Files.move(temporary, file, ATOMIC_MOVE, REPLACE_EXISTING);
    }

    private Path checkedPath(String relative) {
        if (!ARTIFACT.matcher(relative).matches()) {
            throw new IllegalArgumentException("媒体路径无效");
        }
        Path file = root.resolve(relative);
        try {
            if (Files.exists(root)) {
                Path realRoot = root.toRealPath();
                for (Path part = file; !part.equals(root); part = part.getParent()) {
                    if (Files.exists(part, java.nio.file.LinkOption.NOFOLLOW_LINKS)
                            && !part.toRealPath().startsWith(realRoot)) {
                        throw new IllegalArgumentException("媒体路径超出存储目录");
                    }
                }
            }
        } catch (IOException exception) {
            throw new IllegalArgumentException("媒体路径不可访问");
        }
        return file;
    }
}
