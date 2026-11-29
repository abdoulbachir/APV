package org.apvgakasinay.media.internal;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import org.apvgakasinay.media.PublicPictures;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Development-only pictures of the fixture dataset, so the frontend can be integrated before
 * case pictures are uploaded for real. Not present in production.
 *
 * It answers only when the token belongs to a published picture. The file location comes from
 * the database row, never from the request, and must stay inside the configured folder, also
 * after symbolic links are resolved. Every size variant returns the same original file here.
 */
@Component
@Profile({"dev", "test"})
class DevFixturePictures implements PublicPictures {

    private final JdbcClient jdbc;
    private final Path root;

    DevFixturePictures(JdbcClient jdbc, @Value("${apv.media.dev-root:}") String root) {
        this.jdbc = jdbc;
        this.root = root.isBlank() ? null : Path.of(root).toAbsolutePath().normalize();
    }

    @Override
    public Optional<Picture> find(String token, String variant, String format) {
        Optional<String> storageKey = jdbc
                .sql("select storage_key from media_asset where token = :token and format = :format and published")
                .param("token", token)
                .param("format", format)
                .query(String.class)
                .optional();
        if (root == null || storageKey.isEmpty()) {
            return Optional.empty();
        }
        Path file = root.resolve(storageKey.get()).normalize();
        if (!file.startsWith(root)) {
            return Optional.empty();
        }
        try {
            // Resolving symbolic links: a link inside the folder that points outside it is refused.
            Path real = file.toRealPath();
            if (!real.startsWith(root.toRealPath()) || !Files.isRegularFile(real)) {
                return Optional.empty();
            }
            file = real;
        } catch (IOException missing) {
            return Optional.empty();
        }
        return Optional.of(new Picture(new FileSystemResource(file), MediaType.parseMediaType("image/" + (format.equals("jpg") ? "jpeg" : format))));
    }
}
