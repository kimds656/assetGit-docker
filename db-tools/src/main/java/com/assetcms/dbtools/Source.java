package com.assetcms.dbtools;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.regex.Pattern;

/**
 * 원문 정규화(구현방안 4장 방법 B): 파일과 DB(ALL_SOURCE)를 같은 모양으로 맞춰 비교·해시한다.
 * 줄 끝 공백은 바꾸지 않는다(원문 그대로가 원칙). 맞추는 것은 줄바꿈, "CREATE OR REPLACE" 머리, 끝의 "/" 와 빈 줄뿐이다.
 */
public final class Source {
    private static final Pattern HEAD = Pattern.compile(
            "^\\s*CREATE\\s+(OR\\s+REPLACE\\s+)?((NON)?EDITIONABLE\\s+)?", Pattern.CASE_INSENSITIVE);
    private static final Pattern TAIL_SLASH = Pattern.compile("\\n\\s*/\\s*$");

    private Source() {}

    public static String normalize(String text) {
        if (text == null) return null;
        String t = text.replace("\r\n", "\n").replace('\r', '\n');
        if (!t.isEmpty() && t.charAt(0) == '\uFEFF') t = t.substring(1);
        t = HEAD.matcher(t).replaceFirst("");
        t = stripEnd(t);
        t = TAIL_SLASH.matcher(t).replaceFirst("");
        return stripEnd(t);
    }

    public static String hash(String normalized) {
        if (normalized == null) return null;
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(normalized.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(d);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    public static String fileHash(byte[] raw) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String stripEnd(String t) {
        int e = t.length();
        while (e > 0 && Character.isWhitespace(t.charAt(e - 1))) e--;
        return t.substring(0, e);
    }
}
