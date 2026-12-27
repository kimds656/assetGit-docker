package com.assetgit.dbtools;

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
 * 데이터 사전 읽기. SQL 은 DB 종류별({@link Dialect}): Oracle 계열은 ALL_SOURCE·ALL_OBJECTS·ALL_ERRORS,
 * PostgreSQL 은 pg_catalog(원문·컴파일 오류·INVALID 없음).
 */
public final class Catalog {
    /** ALL_SOURCE 로 원문을 읽을 수 있는 종류. VIEW·SYNONYM 은 원문 대조를 하지 않는다. */
    static final Set<String> SOURCE_TYPES = Set.of("PROCEDURE", "FUNCTION", "PACKAGE", "PACKAGE BODY", "TRIGGER", "TYPE", "TYPE BODY");

    public record ObjRef(String owner, String type, String name) implements Comparable<ObjRef> {
        @Override public String toString() { return owner + "." + name + " (" + type + ")"; }
        @Override public int compareTo(ObjRef o) { return toString().compareTo(o.toString()); }
    }

    private final Connection c;
    private final Dialect d;

    public Catalog(Connection c) {
        this.c = c;
        this.d = Dialect.of(c);
    }

    public Dialect dialect() { return d; }

    private PreparedStatement byName(String sql, String owner, String name, String type) throws SQLException {
        PreparedStatement ps = c.prepareStatement(sql);
        ps.setString(1, d.fold(owner));
        ps.setString(2, d.fold(name));
        ps.setString(3, type);
        return ps;
    }

    /** 원문(줄을 이어 붙인 것). 없으면 null. */
    public String source(String owner, String type, String name) throws SQLException {
        if (!SOURCE_TYPES.contains(type) || d.source() == null) return null;
        try (PreparedStatement ps = byName(d.source(), owner, name, type)) {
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
        try (PreparedStatement ps = byName(d.exists(), owner, name, type)) {
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getInt(1) > 0;
            }
        }
    }

    public String status(String owner, String type, String name) throws SQLException {
        try (PreparedStatement ps = byName(d.status(), owner, name, type)) {
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getString(1) : null;
            }
        }
    }

    /** 컴파일 오류 "줄:칸 내용". */
    public List<String> errors(String owner, String type, String name) throws SQLException {
        List<String> out = new ArrayList<>();
        if (d.errors() == null) return out;
        try (PreparedStatement ps = byName(d.errors(), owner, name, type)) {
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) out.add(rs.getInt(1) + ":" + rs.getInt(2) + " " + String.valueOf(rs.getString(3)).strip());
            }
        }
        return out;
    }

    public Set<ObjRef> invalid(Collection<String> owners) throws SQLException {
        Set<ObjRef> out = new TreeSet<>();
        if (d.invalid() == null) return out;
        for (String o : owners) {
            try (PreparedStatement ps = c.prepareStatement(d.invalid())) {
                ps.setString(1, d.fold(o));
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) out.add(new ObjRef(o, rs.getString(1), rs.getString(2)));
                }
            }
        }
        return out;
    }
}
