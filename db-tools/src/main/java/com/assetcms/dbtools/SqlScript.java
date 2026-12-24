package com.assetcms.dbtools;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 스크립트를 문장으로 나눈다(Oracle·Tibero 규칙, PostgreSQL 달러 따옴표 안의 ';' 는 나누지 않음).
 * <ul>
 *   <li>PL/SQL(CREATE PROCEDURE·FUNCTION·PACKAGE·TRIGGER·TYPE, DECLARE, BEGIN)은 혼자 있는 "/" 줄에서 끝난다. 안의 ';' 는 그대로 둔다.</li>
 *   <li>그 밖의 문장은 문자열·주석 밖의 ';' 에서 끝나고 ';' 는 뺀다. 혼자 있는 "/" 줄도 끝으로 본다.</li>
 * </ul>
 */
public final class SqlScript {
    private static final Pattern PLSQL_START = Pattern.compile(
            "^(CREATE\\s+(OR\\s+REPLACE\\s+)?((NON)?EDITIONABLE\\s+)?(PROCEDURE|FUNCTION|PACKAGE|TRIGGER|TYPE|LIBRARY)\\b|DECLARE\\b|BEGIN\\b)",
            Pattern.CASE_INSENSITIVE);

    private SqlScript() {}

    public static List<String> split(String script) {
        String t = script.replace("\r\n", "\n").replace('\r', '\n');
        if (!t.isEmpty() && t.charAt(0) == '\uFEFF') t = t.substring(1);
        List<String> out = new ArrayList<>();
        int pos = 0;
        while (true) {
            int start = skipBlank(t, pos);
            if (start >= t.length()) break;
            // 혼자 있는 "/" 줄(앞 문장의 끝 표시가 남은 것)은 건너뛴다
            int eol = lineEnd(t, start);
            if (t.substring(start, eol).strip().equals("/")) { pos = eol + 1; continue; }

            boolean plsql = PLSQL_START.matcher(t.substring(start, Math.min(t.length(), start + 200))).find();
            int end;
            int next;
            if (plsql) {
                int slash = findSlashLine(t, start);
                end = slash < 0 ? t.length() : slash;
                next = slash < 0 ? t.length() : lineEnd(t, slash) + 1;
                String s = t.substring(start, end).strip();
                if (!s.isEmpty()) out.add(s);
            } else {
                int[] r = scanPlain(t, start);
                end = r[0];
                next = r[1];
                String s = t.substring(start, end).strip();
                if (!s.isEmpty()) out.add(s);
            }
            pos = next;
        }
        return out;
    }

    /** 일반 문장의 끝: 문자열·주석 밖 ';' 또는 혼자 있는 "/" 줄. {문장 끝, 다음 시작}. */
    private static int[] scanPlain(String t, int start) {
        boolean inString = false;
        boolean inBlock = false;
        int i = start;
        while (i < t.length()) {
            char c = t.charAt(i);
            char n = i + 1 < t.length() ? t.charAt(i + 1) : '\0';
            if (inBlock) {
                if (c == '*' && n == '/') { inBlock = false; i += 2; } else i++;
                continue;
            }
            if (inString) {
                if (c == '\'') {
                    if (n == '\'') { i += 2; continue; }
                    inString = false;
                }
                i++;
                continue;
            }
            if (c == '\n' && i + 1 < t.length()) {
                int e = lineEnd(t, i + 1);
                if (t.substring(i + 1, e).strip().equals("/")) return new int[]{i, e + 1};
            }
            if (c == '-' && n == '-') { i = lineEnd(t, i); continue; }
            if (c == '/' && n == '*') { inBlock = true; i += 2; continue; }
            if (c == '\'') { inString = true; i++; continue; }
            if (c == '$') { int close = dollarEnd(t, i); if (close > 0) { i = close; continue; } }
            if (c == ';') return new int[]{i, i + 1};
            i++;
        }
        return new int[]{t.length(), t.length()};
    }

    /**
     * PostgreSQL 달러 따옴표($$ … $$, $tag$ … $tag$) 의 끝 다음 위치. 달러 따옴표가 아니면 -1.
     * 이름 안의 $(Oracle V$SESSION 등)는 앞 글자가 이름 글자이므로 따옴표로 보지 않는다.
     */
    static int dollarEnd(String t, int i) {
        if (i > 0 && (Character.isLetterOrDigit(t.charAt(i - 1)) || t.charAt(i - 1) == '_' || t.charAt(i - 1) == '$')) return -1;
        int j = i + 1;
        while (j < t.length() && (Character.isLetter(t.charAt(j)) || t.charAt(j) == '_' || (j > i + 1 && Character.isDigit(t.charAt(j))))) j++;
        if (j >= t.length() || t.charAt(j) != '$') return -1;
        String tag = t.substring(i, j + 1);
        int close = t.indexOf(tag, j + 1);
        return close < 0 ? -1 : close + tag.length();
    }

    /** start 다음 줄부터 혼자 있는 "/" 줄의 시작 위치. 없으면 -1. */
    private static int findSlashLine(String t, int start) {
        int i = lineEnd(t, start) + 1;
        while (i < t.length()) {
            int e = lineEnd(t, i);
            if (t.substring(i, e).strip().equals("/")) return i;
            i = e + 1;
        }
        return -1;
    }

    private static int lineEnd(String t, int i) {
        int e = t.indexOf('\n', i);
        return e < 0 ? t.length() : e;
    }

    /** 공백·주석 건너뛰기. */
    static int skipBlank(String s, int i) {
        while (i < s.length()) {
            char c = s.charAt(i);
            if (Character.isWhitespace(c)) { i++; continue; }
            if (c == '-' && i + 1 < s.length() && s.charAt(i + 1) == '-') { i = lineEnd(s, i) + 1; continue; }
            if (c == '/' && i + 1 < s.length() && s.charAt(i + 1) == '*') {
                int end = s.indexOf("*/", i + 2);
                i = end < 0 ? s.length() : end + 2;
                continue;
            }
            break;
        }
        return i;
    }
}
