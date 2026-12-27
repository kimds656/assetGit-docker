package com.assetgit.config;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

/** 비밀값 파일 읽기. 값은 로그에 남기지 않는다. */
public final class SecretFiles {
    private SecretFiles() {}

    public static Optional<String> read(String file) {
        if (file == null || file.isBlank()) return Optional.empty();
        Path p = Path.of(file);
        if (!Files.isRegularFile(p)) return Optional.empty();
        try {
            String v = Files.readString(p, StandardCharsets.UTF_8).strip();
            return v.isEmpty() ? Optional.empty() : Optional.of(v);
        } catch (IOException e) {
            return Optional.empty();
        }
    }
}
