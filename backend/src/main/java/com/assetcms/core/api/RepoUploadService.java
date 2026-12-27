package com.assetcms.core.api;

import com.assetcms.common.ApiException;
import com.assetcms.core.gitea.GiteaClient;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 파일 올리기(GitHub "Add file → Upload files")와 빈 저장소의 최초 원본 올리기.
 * <ul>
 *   <li>사용자로서(Sudo) Gitea 파일 변경 API(POST /repos/{o}/{r}/contents)로 커밋한다. 보호 브랜치·보호 파일은 Gitea 가 막는다.</li>
 *   <li>압축(zip)은 서버에서 풀어 올린다. 경로 조작(.. · 절대 경로)·.git 폴더는 거부, 선언 크기보다 많이 풀리면 멈춘다(압축 폭탄).</li>
 *   <li>Windows 에서 만든 압축의 한글 파일 이름(CP949)도 읽는다.</li>
 *   <li>비밀값으로 보이는 파일(.env, 키 파일)은 올리지 않고 알린다.</li>
 *   <li>크기가 크면 여러 커밋으로 나눠 올린다(커밋 하나에 약 24MB).</li>
 * </ul>
 */
@Service
public class RepoUploadService {
    static final long CHUNK_BYTES = 24L * 1024 * 1024;
    private static final Set<String> JUNK = Set.of(".DS_Store", "Thumbs.db", "desktop.ini");
    private static final Pattern SECRET_LIKE = Pattern.compile(
            "(?i)(^|/)(\\.env(\\..*)?|id_rsa.*|id_ed25519.*|.*\\.(pem|key|pfx|p12|jks|keystore)|credentials(\\..*)?)$");

    private final long maxBytes;
    private final int maxFiles;
    private final long maxFileBytes;

    public RepoUploadService(@Value("${asset-cms.upload.max-bytes:1073741824}") long maxBytes,
                             @Value("${asset-cms.upload.max-files:50000}") int maxFiles,
                             @Value("${asset-cms.upload.max-file-bytes:52428800}") long maxFileBytes) {
        this.maxBytes = maxBytes;
        this.maxFiles = maxFiles;
        this.maxFileBytes = maxFileBytes;
    }

    /**
     * @param branch    올릴 브랜치(빈 저장소면 무시하고 기본 브랜치)
     * @param newBranch 값이 있으면 branch 에서 새 브랜치를 만들어 거기에 커밋(GitHub "Create a new branch … and start a pull request")
     * @param dir       저장소 안 올릴 폴더(빈 값이면 최상위)
     */
    public record Options(String branch, String newBranch, String message, String description, String dir,
                          boolean extractZip, boolean stripTop) {}

    public record Result(String branch, boolean createdBranch, boolean initialCommit, int files, int unchanged,
                         List<String> commits, List<String> warnings, String zipSha256) {}

    /** 올릴 파일 한 개. */
    interface Item {
        String path();
        long size();
        InputStream open() throws IOException;
    }

    public Result upload(GiteaClient.Calls g, String owner, String repo, List<MultipartFile> files, List<String> paths, Options o) {
        if (files == null || files.isEmpty()) throw bad("E_NO_FILES", "Choose files to upload.");
        String base = "/repos/" + owner + "/" + repo;
        JsonNode info = g.get(base);
        boolean empty = info.path("empty").asBoolean(false);
        String defaultBranch = info.path("default_branch").asText("main");
        String branch;
        String newBranch = blank(o.newBranch()) ? null : o.newBranch().strip();
        if (empty) {
            if (newBranch != null) throw bad("E_EMPTY_REPO", "An empty repository only accepts the initial upload on the default branch (" + defaultBranch + ").");
            branch = defaultBranch;
        } else {
            branch = RepoNames.ref(o.branch());
            if (branch == null) throw bad("E_BRANCH", "Choose a branch to upload to.");
            if (newBranch != null && (!BranchController.NEW_BRANCH.matcher(newBranch).matches() || newBranch.contains(".."))) {
                throw bad("E_BRANCH_NAME", "New branch name must start with feature/, fix/, hotfix/ or release/ and contain only letters, digits, '.', '_', '-'.");
            }
        }
        String dir = RepoNames.path(o.dir());

        List<String> warnings = new ArrayList<>();
        List<AutoCloseable> closers = new ArrayList<>();
        try {
            String zipSha = null;
            List<Item> items;
            MultipartFile first = files.get(0);
            if (o.extractZip() && files.size() == 1 && name(first).toLowerCase(Locale.ROOT).endsWith(".zip")) {
                Path tmp = Files.createTempFile("asset-cms-upload-", ".zip");
                closers.add(() -> Files.deleteIfExists(tmp));
                first.transferTo(tmp);
                zipSha = sha256(tmp);
                ZipFile zip = openZip(tmp);
                closers.add(zip);
                items = zipItems(zip, warnings);
            } else {
                items = new ArrayList<>();
                for (int i = 0; i < files.size(); i++) {
                    MultipartFile f = files.get(i);
                    String p = paths != null && i < paths.size() && !blank(paths.get(i)) ? paths.get(i) : name(f);
                    items.add(new Item() {
                        public String path() { return p; }
                        public long size() { return f.getSize(); }
                        public InputStream open() throws IOException { return f.getInputStream(); }
                    });
                }
            }
            items = place(items, dir, o.stripTop(), warnings);
            if (items.isEmpty()) throw bad("E_NO_FILES", "No files to upload." + (warnings.isEmpty() ? "" : " " + String.join(" / ", warnings)));

            Map<String, String> existing = empty ? Map.of() : tree(g, base, branch);
            String algo = existing.values().stream().findFirst().filter(s -> s.length() == 64).isPresent() ? "SHA-256" : "SHA-1";

            // 1회차: 바뀐 것만 고른다(같은 내용이면 건너뜀)
            List<Item> changed = new ArrayList<>();
            int unchanged = 0;
            for (Item it : items) {
                String old = existing.get(it.path());
                if (old != null && old.equalsIgnoreCase(blobSha(it, algo))) unchanged++;
                else changed.add(it);
            }
            if (changed.isEmpty()) {
                return new Result(branch, false, false, 0, unchanged, List.of(), add(warnings, "No files changed, so nothing was committed."), zipSha);
            }

            // 2회차: 약 24MB 씩 커밋
            List<List<Item>> chunks = new ArrayList<>();
            List<Item> cur = new ArrayList<>();
            long curBytes = 0;
            for (Item it : changed) {
                if (!cur.isEmpty() && curBytes + it.size() > CHUNK_BYTES) { chunks.add(cur); cur = new ArrayList<>(); curBytes = 0; }
                cur.add(it);
                curBytes += it.size();
            }
            chunks.add(cur);

            String msg = blank(o.message()) ? (empty ? "Initial upload" : "Upload files") : o.message().strip();
            List<String> commits = new ArrayList<>();
            String target = newBranch != null ? newBranch : branch;
            for (int i = 0; i < chunks.size(); i++) {
                List<Map<String, Object>> ops = new ArrayList<>();
                for (Item it : chunks.get(i)) {
                    Map<String, Object> op = new LinkedHashMap<>();
                    String old = existing.get(it.path());
                    op.put("operation", old == null ? "create" : "update");
                    op.put("path", it.path());
                    op.put("content", Base64.getEncoder().encodeToString(readAll(it)));
                    if (old != null) op.put("sha", old);
                    ops.add(op);
                }
                Map<String, Object> body = new LinkedHashMap<>();
                String title = chunks.size() > 1 ? msg + " (" + (i + 1) + "/" + chunks.size() + ")" : msg;
                body.put("message", blank(o.description()) ? title : title + "\n\n" + o.description().strip());
                body.put("files", ops);
                if (i == 0 && newBranch != null) {
                    body.put("branch", branch);
                    body.put("new_branch", newBranch);
                } else if (!(i == 0 && empty)) {
                    body.put("branch", target);
                }
                JsonNode res = g.post(base + "/contents", body);
                commits.add(res.path("commit").path("sha").asText());
            }
            return new Result(target, newBranch != null, empty, changed.size(), unchanged, commits, warnings, zipSha);
        } catch (IOException e) {
            throw bad("E_UPLOAD_READ", "Could not read the uploaded file: " + e.getMessage());
        } finally {
            for (int i = closers.size() - 1; i >= 0; i--) {
                try { closers.get(i).close(); } catch (Exception ignored) { /* 임시 파일 정리 실패는 무시 */ }
            }
        }
    }

    /** 경로 정리·검사: 폴더 붙이기, 최상위 폴더 벗기기, 거부·건너뜀, 한도. */
    List<Item> place(List<Item> in, String dir, boolean stripTop, List<String> warnings) {
        List<String> norm = new ArrayList<>();
        for (Item it : in) norm.add(it.path().replace('\\', '/').replaceAll("^\\./", ""));
        String top = stripTop ? commonTop(norm) : null;
        List<Item> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        long total = 0;
        int skippedSecret = 0;
        for (int i = 0; i < in.size(); i++) {
            String p = norm.get(i);
            if (top != null) p = p.substring(top.length() + 1);
            String fileName = p.substring(p.lastIndexOf('/') + 1);
            if (p.startsWith("__MACOSX/") || JUNK.contains(fileName)) continue;
            for (String seg : p.split("/")) {
                if (seg.equals(".git")) throw bad("E_UPLOAD_GIT", "The .git folder can't be uploaded. Use git push to bring history along: " + p);
            }
            if (p.startsWith("/") || p.matches("^[A-Za-z]:.*")) throw bad("E_UPLOAD_PATH", "Absolute paths can't be uploaded: " + p);
            String full = dir.isEmpty() ? p : dir + "/" + p;
            full = RepoNames.path(full);
            if (SECRET_LIKE.matcher(full).find()) { skippedSecret++; warnings.add("Skipped (looks like a secret): " + full); continue; }
            if (!seen.add(full)) throw bad("E_UPLOAD_DUP", "Duplicate path: " + full);
            Item src = in.get(i);
            if (src.size() > maxFileBytes) {
                throw bad("E_UPLOAD_FILE_TOO_BIG", full + " is larger than " + (maxFileBytes >> 20) + " MB. Don't put large binaries in the repository.");
            }
            total += src.size();
            String fp = full;
            out.add(new Item() {
                public String path() { return fp; }
                public long size() { return src.size(); }
                public InputStream open() throws IOException { return src.open(); }
            });
        }
        if (out.size() > maxFiles) throw bad("E_UPLOAD_TOO_MANY", "Too many files: " + out.size() + " (limit " + maxFiles + ").");
        if (total > maxBytes) throw bad("E_UPLOAD_TOO_BIG", "Extracted size exceeds " + (maxBytes >> 20) + " MB.");
        if (top != null) warnings.add(0, "Removed the top-level folder '" + top + "/' from the archive paths.");
        if (skippedSecret > 0) warnings.add("Skipped " + skippedSecret + " file(s) that look like secrets. Store them as secrets if needed.");
        return out;
    }

    /** 모든 경로가 같은 최상위 폴더 아래에 있으면 그 이름. */
    static String commonTop(List<String> paths) {
        String top = null;
        for (String p : paths) {
            if (p.startsWith("__MACOSX/")) continue;
            int slash = p.indexOf('/');
            if (slash <= 0) return null;
            String t = p.substring(0, slash);
            if (top == null) top = t;
            else if (!top.equals(t)) return null;
        }
        return top;
    }

    private List<Item> zipItems(ZipFile zip, List<String> warnings) throws IOException {
        List<Item> items = new ArrayList<>();
        Enumeration<? extends ZipEntry> en = zip.entries();
        while (en.hasMoreElements()) {
            ZipEntry e = en.nextElement();
            if (e.isDirectory()) continue;
            if (items.size() >= maxFiles) throw bad("E_UPLOAD_TOO_MANY", "The archive has more than " + maxFiles + " files.");
            long size = e.getSize();
            if (size < 0) throw bad("E_UPLOAD_ZIP", "Unknown archive entry size: " + e.getName());
            items.add(new Item() {
                public String path() { return e.getName(); }
                public long size() { return size; }
                public InputStream open() throws IOException { return new Bounded(zip.getInputStream(e), size, e.getName()); }
            });
        }
        return items;
    }

    /** UTF-8 로 읽다가 이름이 깨지면 CP949(Windows 한글)로 다시 연다. */
    static ZipFile openZip(Path p) throws IOException {
        for (Charset cs : List.of(StandardCharsets.UTF_8, Charset.forName("MS949"))) {
            ZipFile z = null;
            try {
                z = new ZipFile(p.toFile(), cs); // 이름이 그 문자 코드로 안 읽히면 여기서 ZipException
                for (Enumeration<? extends ZipEntry> en = z.entries(); en.hasMoreElements(); ) en.nextElement();
                return z;
            } catch (java.util.zip.ZipException | IllegalArgumentException e) {
                if (z != null) z.close();
            }
        }
        throw bad("E_UPLOAD_ZIP", "Not a valid zip file, or it is corrupted (file names must be UTF-8 or CP949).");
    }

    /** 대상 브랜치의 파일 경로 → blob sha. 트리가 크면 쪽으로 나눠 읽는다. */
    static Map<String, String> tree(GiteaClient.Calls g, String base, String branch) {
        Map<String, String> out = new HashMap<>();
        int perPage = 1000;
        for (int page = 1; page <= 1000; page++) {
            JsonNode t = g.get(base + "/git/trees/" + branch + "?recursive=true&per_page=" + perPage + "&page=" + page);
            t.path("tree").forEach(n -> { if ("blob".equals(n.path("type").asText())) out.put(n.path("path").asText(), n.path("sha").asText()); });
            long total = t.path("total_count").asLong(0);
            if (!t.path("truncated").asBoolean(false) || (long) page * perPage >= total) break;
        }
        return out;
    }

    /** git 이 쓰는 blob 해시: "blob <길이>\0" + 내용. */
    static String blobSha(Item it, String algo) {
        try (InputStream in = it.open()) {
            MessageDigest md = MessageDigest.getInstance(algo);
            md.update(("blob " + it.size() + "\0").getBytes(StandardCharsets.US_ASCII));
            byte[] buf = new byte[65536];
            for (int n; (n = in.read(buf)) > 0; ) md.update(buf, 0, n);
            return HexFormat.of().formatHex(md.digest());
        } catch (IOException | NoSuchAlgorithmException e) {
            throw bad("E_UPLOAD_READ", "Could not read file: " + it.path());
        }
    }

    private static byte[] readAll(Item it) throws IOException {
        try (InputStream in = it.open()) {
            byte[] b = in.readAllBytes();
            if (b.length != it.size()) throw new IOException("Size mismatch: " + it.path());
            return b;
        }
    }

    private static String sha256(Path p) throws IOException {
        try (InputStream in = Files.newInputStream(p)) {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[65536];
            for (int n; (n = in.read(buf)) > 0; ) md.update(buf, 0, n);
            return HexFormat.of().formatHex(md.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** 선언한 크기보다 많이 풀리면 멈춘다(압축 폭탄). */
    static final class Bounded extends InputStream {
        private final InputStream in;
        private final long limit;
        private final String name;
        private long read;

        Bounded(InputStream in, long limit, String name) { this.in = in; this.limit = limit; this.name = name; }

        @Override public int read() throws IOException {
            int b = in.read();
            if (b >= 0 && ++read > limit) throw new IOException("Larger than the declared size: " + name);
            return b;
        }

        @Override public int read(byte[] b, int off, int len) throws IOException {
            int n = in.read(b, off, len);
            if (n > 0 && (read += n) > limit) throw new IOException("Larger than the declared size: " + name);
            return n;
        }

        @Override public void close() throws IOException { in.close(); }
    }

    private static String name(MultipartFile f) {
        String n = f.getOriginalFilename();
        return n == null || n.isBlank() ? "file" : n;
    }

    private static List<String> add(List<String> l, String s) { l.add(s); return l; }
    private static boolean blank(String s) { return s == null || s.isBlank(); }
    private static ApiException bad(String code, String msg) { return new ApiException(HttpStatus.BAD_REQUEST, code, msg); }
}
