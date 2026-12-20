package com.assetcms.dbtools;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * 데이터 사전 읽기(ALL_SOURCE·ALL_OBJECTS·ALL_ERRORS). Oracle 호환 뷰라 Tibero 에서도 같은 SQL 로 읽는다
 * [확인 필요: Tibero 6 의 ALL_ERRORS 열 이름].
 */
public final class Catalog {
    /** ALL_SOURCE 로 원문을 읽을 수 있는 종류. VIEW·SYNONYM 은 원문 대조를 하지 않는다. */
    static final Set<String> SOURCE_TYPES = Set.of("PROCEDURE", "FUNCTION", "PACKAGE", "PACKAGE BODY", "TRIGGER", "TYPE", "TYPE BODY");

    public record ObjRef(String owner, String type, String name) implements Comparable<ObjRef> {
        @Override public String toString() { return owner + "." + name + " (" + type + ")"; }
        @Override public int compareTo(ObjRef o) { return toString().compareTo(o.toString()); }
    }

    private final Connection c;

    public Catalog(Connection c) {
        this.c = c;
    }

    /** 원문(줄을 이어 붙인 것). 없으면 null. */
    public String source(String owner, String type, String name) throws SQLException {
        if (!SOURCE_TYPES.contains(type)) return null;
        try (PreparedStatement ps = c.prepareStatement("SELECT TEXT FROM ALL_SOURCE WHERE OWNER = ? AND NAME = ? AND TYPE = ? ORDER BY LINE")) {
            ps.setString(1, owner);
            ps.setString(2, name);
            ps.setString(3, type);
            StringBuilder sb = new StringBuilder();
            boolean any = false;
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    any = true;
                    String t = rs.getString(1);
                    if (t != null) sb.append(t);
                }
            }
            return any ? sb.toString() : null;
        }
    }

    public boolean exists(String owner, String type, String name) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT COUNT(*) FROM ALL_OBJECTS WHERE OWNER = ? AND OBJECT_NAME = ? AND OBJECT_TYPE = ?")) {
            ps.setString(1, owner);
            ps.setString(2, name);
            ps.setString(3, type);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getInt(1) > 0;
            }
        }
    }

    public String status(String owner, String type, String name) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT STATUS FROM ALL_OBJECTS WHERE OWNER = ? AND OBJECT_NAME = ? AND OBJECT_TYPE = ?")) {
            ps.setString(1, owner);
            ps.setString(2, name);
            ps.setString(3, type);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getString(1) : null;
            }
        }
    }

    /** 컴파일 오류 "줄:칸 내용". */
    public List<String> errors(String owner, String type, String name) throws SQLException {
        List<String> out = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT LINE, POSITION, TEXT FROM ALL_ERRORS WHERE OWNER = ? AND NAME = ? AND TYPE = ? ORDER BY SEQUENCE")) {
            ps.setString(1, owner);
            ps.setString(2, name);
            ps.setString(3, type);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) out.add(rs.getInt(1) + ":" + rs.getInt(2) + " " + String.valueOf(rs.getString(3)).strip());
            }
        }
        return out;
    }

    public Set<ObjRef> invalid(Collection<String> owners) throws SQLException {
        Set<ObjRef> out = new TreeSet<>();
        for (String o : owners) {
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT OBJECT_TYPE, OBJECT_NAME FROM ALL_OBJECTS WHERE OWNER = ? AND STATUS = 'INVALID'")) {
                ps.setString(1, o);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) out.add(new ObjRef(o, rs.getString(1), rs.getString(2)));
                }
            }
        }
        return out;
    }
}
