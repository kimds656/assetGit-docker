package com.assetcms.core.api;

import com.assetcms.common.ApiException;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RepoUploadServiceTest {
    private final RepoUploadService svc = new RepoUploadService(1024 * 1024, 100, 1024);

    private static RepoUploadService.Item item(String path, String text) {
        byte[] b = text.getBytes(StandardCharsets.UTF_8);
        return new RepoUploadService.Item() {
            public String path() { return path; }
            public long size() { return b.length; }
            public InputStream open() { return new ByteArrayInputStream(b); }
        };
    }

    @Test
    void blobShaIsGitHash() {
        // git hash-object 로 확인한 값: printf 'hello\n' | git hash-object --stdin
        assertThat(RepoUploadService.blobSha(item("a", "hello\n"), "SHA-1")).isEqualTo("ce013625030ba8dba906f756967f9e9ca394464a");
    }

    @Test
    void stripsCommonTopFolderAndAddsDir() {
        List<String> warn = new ArrayList<>();
        var out = svc.place(List.of(item("ICAM2021/src/a.sql", "x"), item("ICAM2021/README.md", "y")), "legacy", true, warn);
        assertThat(out).extracting(RepoUploadService.Item::path).containsExactly("legacy/src/a.sql", "legacy/README.md");
        assertThat(warn.get(0)).contains("ICAM2021");
    }

    @Test
    void keepsTopWhenFoldersDiffer() {
        assertThat(RepoUploadService.commonTop(List.of("a/x", "b/y"))).isNull();
        assertThat(RepoUploadService.commonTop(List.of("a/x", "root.txt"))).isNull();
        assertThat(RepoUploadService.commonTop(List.of("a/x", "a/y/z", "__MACOSX/a/._x"))).isEqualTo("a");
    }

    @Test
    void skipsJunkAndSecretLikeFiles() {
        List<String> warn = new ArrayList<>();
        var out = svc.place(List.of(item("src/.DS_Store", ""), item("__MACOSX/src/._a", ""), item(".env", "PW=1"),
                item("conf/server.key", "k"), item("src/a.java", "class A{}")), "", false, warn);
        assertThat(out).extracting(RepoUploadService.Item::path).containsExactly("src/a.java");
        assertThat(String.join("\n", warn)).contains(".env").contains("conf/server.key");
    }

    @Test
    void rejectsGitFolderTraversalAndDuplicates() {
        assertThatThrownBy(() -> svc.place(List.of(item("proj/.git/config", "")), "", false, new ArrayList<>()))
                .isInstanceOf(ApiException.class).hasMessageContaining(".git");
        assertThatThrownBy(() -> svc.place(List.of(item("../etc/passwd", "")), "", false, new ArrayList<>()))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> svc.place(List.of(item("a\\b.txt", ""), item("a/b.txt", "")), "", false, new ArrayList<>()))
                .isInstanceOf(ApiException.class).hasMessageContaining("Duplicate path");
    }

    @Test
    void rejectsTooBigFile() {
        String big = "x".repeat(2000);
        assertThatThrownBy(() -> svc.place(List.of(item("big.bin", big)), "", false, new ArrayList<>()))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void readsKoreanNamesFromCp949Zip() throws IOException {
        Path zip = Files.createTempFile("t", ".zip");
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            try (ZipOutputStream z = new ZipOutputStream(bos, java.nio.charset.Charset.forName("MS949"))) {
                z.putNextEntry(new ZipEntry("원본/화면.srw"));
                z.write("abc".getBytes(StandardCharsets.UTF_8));
                z.closeEntry();
            }
            Files.write(zip, bos.toByteArray());
            try (ZipFile f = RepoUploadService.openZip(zip)) {
                assertThat(f.entries().nextElement().getName()).isEqualTo("원본/화면.srw");
            }
        } finally {
            Files.deleteIfExists(zip);
        }
    }

    @Test
    void boundedStreamStopsZipBomb() {
        var in = new RepoUploadService.Bounded(new ByteArrayInputStream(new byte[10]), 5, "bomb");
        assertThatThrownBy(in::readAllBytes).isInstanceOf(IOException.class).hasMessageContaining("bomb");
    }
}
