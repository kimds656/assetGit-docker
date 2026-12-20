package com.assetcms.dbtools;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** 결과 모음: 화면 출력 + (선택) 마크다운 파일. PR 댓글·실행 요약으로 붙인다. */
public final class Report {
    public enum Level { OK, INFO, WARN, ERROR }

    public record Line(Level level, String file, String message) {}

    private final String title;
    private final List<Line> lines = new ArrayList<>();

    public Report(String title) {
        this.title = title;
    }

    public void add(Level level, String file, String message) {
        Line l = new Line(level, file, message);
        lines.add(l);
        String tag = switch (level) { case OK -> "[성공]"; case INFO -> "[안내]"; case WARN -> "[주의]"; case ERROR -> "[오류]"; };
        System.out.println(tag + " " + (file == null ? "" : file + " : ") + message);
    }

    public void ok(String f, String m) { add(Level.OK, f, m); }
    public void info(String f, String m) { add(Level.INFO, f, m); }
    public void warn(String f, String m) { add(Level.WARN, f, m); }
    public void error(String f, String m) { add(Level.ERROR, f, m); }

    public long errors() { return lines.stream().filter(l -> l.level() == Level.ERROR).count(); }

    public String markdown() {
        StringBuilder sb = new StringBuilder("### ").append(title).append("\n\n");
        long e = errors();
        long w = lines.stream().filter(l -> l.level() == Level.WARN).count();
        sb.append(e == 0 ? "통과" : "실패").append(" — 오류 ").append(e).append(", 주의 ").append(w).append("\n\n");
        sb.append("| 결과 | 파일 | 내용 |\n|---|---|---|\n");
        for (Line l : lines) {
            String tag = switch (l.level()) { case OK -> "성공"; case INFO -> "안내"; case WARN -> "주의"; case ERROR -> "**오류**"; };
            sb.append("| ").append(tag).append(" | ").append(l.file() == null ? "" : "`" + l.file() + "`")
              .append(" | ").append(l.message().replace("|", "\\|").replace("\n", " ")).append(" |\n");
        }
        return sb.toString();
    }

    public void write(Path file) {
        if (file == null) return;
        try {
            Files.writeString(file, markdown(), StandardCharsets.UTF_8);
        } catch (IOException ex) {
            System.err.println("보고서를 쓸 수 없습니다: " + file);
        }
    }
}
