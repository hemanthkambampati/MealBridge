package com.mealbridge;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;

/** Plain JDBC access. Settings come from environment variables so no password lives in the code. */
public final class Db {
    private Db() {}

    static String env(String key, String fallback) {
        String v = System.getenv(key);
        return (v == null || v.isEmpty()) ? fallback : v;
    }

    private static final String URL = env("DB_URL",
            "jdbc:mysql://localhost:3306/mealbridge?useSSL=false&allowPublicKeyRetrieval=true&characterEncoding=UTF-8&serverTimezone=UTC");
    private static final String USER = env("DB_USER", "root");
    private static final String PASS = env("DB_PASS", "");

    public static Connection open() throws SQLException {
        return DriverManager.getConnection(URL, USER, PASS);
    }

    /** Runs a .sql file: statements separated by semicolons, lines starting with -- are comments. */
    public static void runScript(Connection c, String file) throws IOException, SQLException {
        StringBuilder sql = new StringBuilder();
        for (String line : Files.readAllLines(Paths.get(file), StandardCharsets.UTF_8)) {
            if (!line.trim().startsWith("--")) sql.append(line).append('\n');
        }
        for (String stmt : sql.toString().split(";")) {
            if (stmt.trim().isEmpty()) continue;
            try (Statement st = c.createStatement()) {
                st.execute(stmt);
            }
        }
    }
}
