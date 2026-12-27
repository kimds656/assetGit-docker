package com.assetgit.dbtools;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** git 명령 호출(작업 폴더 기준). 경로는 항상 "--" 뒤에 둔다. */
public final class Git {
    public record Change(char status, String path) {}

    private final Path dir;

    public Git(Path dir) {
        this.dir = dir;
    }

    public String run(String... args) {
        byte[] out = runBytes(args);
        return new String(out, StandardCharsets.UTF_8).strip();
    }

    public byte[] runBytes(String... args) {
        List<String> cmd = new ArrayList<>();
        cmd.add("git");
        cmd.add("-c");
        cmd.add("core.quotepath=false");
        cmd.addAll(List.of(args));
        try {
            Process p = new ProcessBuilder(cmd).directory(dir.toFile()).redirectError(ProcessBuilder.Redirect.PIPE).start();
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            p.getInputStream().transferTo(buf);
            String err = new String(p.getErrorStream().readAllBytes(), StandardCharsets.UTF_8);
            if (p.waitFor() != 0) throw new ToolException("git " + String.join(" ", args) + " 실패: " + err.strip());
            return buf.toByteArray();
        } catch (IOException e) {
            throw new ToolException("git 을 실행할 수 없습니다: " + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ToolException("중단됨");
        }
    }

    /** from..to 사이(또는 to 가 null 이면 작업 폴더까지) db/ 변경. 이름 바꿈은 지움 + 추가로 본다. */
    public List<Change> changes(String from, String to) {
        List<String> args = new ArrayList<>(List.of("diff", "--name-status", "--no-renames", "-z", from));
        if (to != null) args.add(to);
        args.add("--");
        args.add("db/");
        String out = new String(runBytes(args.toArray(String[]::new)), StandardCharsets.UTF_8);
        List<Change> list = new ArrayList<>();
        String[] parts = out.split("\0");
        for (int i = 0; i + 1 < parts.length; i += 2) {
            String st = parts[i].strip();
            if (st.isEmpty()) continue;
            list.add(new Change(st.charAt(0), parts[i + 1]));
        }
        return list;
    }

    /** 커밋의 파일 내용. 없으면 null. */
    public byte[] show(String rev, String path) {
        try {
            return runBytes("show", rev + ":" + path);
        } catch (ToolException e) {
            return null;
        }
    }

    public String mergeBase(String a, String b) { return run("merge-base", a, b); }
    public String head() { return run("rev-parse", "HEAD"); }
    /** 지금 브랜치. 서버 실행기는 분리된 HEAD 로 받으므로 DB_BRANCH(워크플로가 넣음)를 먼저 본다. */
    public String branch() {
        String b = System.getenv("DB_BRANCH");
        return b != null && !b.isBlank() ? b.strip() : run("rev-parse", "--abbrev-ref", "HEAD");
    }
    public String userName() {
        try { return run("config", "user.name"); } catch (ToolException e) { return System.getProperty("user.name"); }
    }
}
