package com.mealbridge;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;

/** MealBridge web server: JSON API under /api and the website files from the public folder. */
public final class Main {
    private Main() {}

    private record Session(long uid, long expires) {}

    private static final Map<String, Session> SESSIONS = new ConcurrentHashMap<>();
    private static final Map<String, long[]> FAILED_LOGINS = new ConcurrentHashMap<>(); // key -> {count, windowStart}
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final long SESSION_MS = 7L * 24 * 3600 * 1000;
    private static final int MAX_BODY = 64 * 1024;
    private static final Path PUBLIC = Paths.get(Db.env("PUBLIC_DIR", "public")).toAbsolutePath().normalize();
    private static final boolean SECURE_COOKIE = Boolean.parseBoolean(Db.env("COOKIE_SECURE", "false"));

    public static void main(String[] args) throws Exception {
        String host = Db.env("HOST", "127.0.0.1");
        int port = Integer.parseInt(Db.env("PORT", "8080"));

        try (Connection c = Db.open()) {
            String schema = System.getenv("SCHEMA_FILE");
            if (schema != null && !schema.isBlank()) Db.runScript(c, schema);
            String[] admin = Service.ensureAdmin(c);
            if (admin != null) {
                System.out.println("Created the first admin account.");
                System.out.println("  Admin email:    " + admin[0]);
                System.out.println(admin[1] != null
                        ? "  Admin password: " + admin[1] + "   (shown once, note it down)"
                        : "  Admin password: the value of ADMIN_PASSWORD");
            }
        }

        HttpServer server = HttpServer.create(new InetSocketAddress(host, port), 0);
        server.createContext("/", Main::handle);
        server.setExecutor(Executors.newFixedThreadPool(8));
        server.start();
        System.out.println("MealBridge is running at http://" + host + ":" + port + "/");
    }

    // ---------- request entry ----------

    private static void handle(HttpExchange ex) {
        try {
            String path = ex.getRequestURI().getPath();
            if (path.startsWith("/api/")) api(ex, path); else staticFile(ex, path);
        } catch (ApiException e) {
            try { json(ex, e.status, error(e.getMessage())); } catch (Exception ignored) { }
        } catch (Throwable t) {
            t.printStackTrace();
            try { json(ex, 500, error("Server error.")); } catch (Exception ignored) { }
        } finally {
            ex.close();
        }
    }

    private static void api(HttpExchange ex, String path) throws IOException {
        String method = ex.getRequestMethod();
        Map<String, Object> body = new HashMap<>();
        if (method.equals("POST")) {
            String ct = ex.getRequestHeaders().getFirst("Content-Type");
            if (ct == null || !ct.toLowerCase().startsWith("application/json")) { json(ex, 415, error("Send JSON.")); return; }
            String raw = readBody(ex);
            try {
                if (!raw.isBlank()) body = Json.parseObject(raw);
            } catch (IllegalArgumentException e) { json(ex, 400, error("Invalid request.")); return; }
        } else if (!method.equals("GET")) {
            json(ex, 405, error("Method not allowed.")); return;
        }
        String[] seg = path.substring(5).split("/");
        boolean post = method.equals("POST");

        try (Connection c = Db.open()) {
            Service.expire(c);
            switch (seg[0]) {
                case "state": {
                    Long uid = currentUser(ex, c);
                    Map<String, Object> out = new HashMap<>();
                    out.put("state", uid == null ? null : Service.state(c, uid));
                    json(ex, 200, out);
                    return;
                }
                case "register": {
                    if (!post) { json(ex, 405, error("Method not allowed.")); return; }
                    long id = Service.register(c, body);
                    startSession(ex, id);
                    respondState(ex, c, id);
                    return;
                }
                case "login": {
                    if (!post) { json(ex, 405, error("Method not allowed.")); return; }
                    String email = Service.s(body, "email").toLowerCase();
                    String pw = body.get("password") == null ? "" : String.valueOf(body.get("password"));
                    String key = email + "|" + ex.getRemoteAddress().getAddress().getHostAddress();
                    throttleCheck(key);
                    long id;
                    try {
                        id = Service.login(c, email, pw);
                    } catch (ApiException e) {
                        if (e.status == 401) throttleFail(key);
                        throw e;
                    }
                    FAILED_LOGINS.remove(key);
                    startSession(ex, id);
                    respondState(ex, c, id);
                    return;
                }
                case "logout": {
                    String t = token(ex);
                    if (t != null) SESSIONS.remove(t);
                    ex.getResponseHeaders().add("Set-Cookie", cookie("", 0));
                    Map<String, Object> out = new HashMap<>();
                    out.put("state", null);
                    json(ex, 200, out);
                    return;
                }
                default:
            }

            // Everything below needs a logged-in user and a POST.
            if (!post) { json(ex, 405, error("Method not allowed.")); return; }
            Long uidObj = currentUser(ex, c);
            if (uidObj == null) { json(ex, 401, error("Please log in.")); return; }
            long uid = uidObj;

            switch (seg[0]) {
                case "profile":
                    Service.saveProfile(c, uid, body);
                    break;
                case "donations":
                    if (seg.length == 1) {
                        Service.createDonation(c, uid, body);
                    } else if (seg.length == 3) {
                        long id = id(seg[1]);
                        switch (seg[2]) {
                            case "accept": Service.accept(c, uid, id, body); break;
                            case "cancel": Service.cancel(c, uid, id); break;
                            case "handover": Service.handover(c, uid, id); break;
                            case "received": Service.received(c, uid, id); break;
                            case "release": Service.release(c, uid, id); break;
                            default: throw new ApiException(404, "Not found.");
                        }
                    } else throw new ApiException(404, "Not found.");
                    break;
                case "admin":
                    Service.requireAdmin(c, uid);
                    if (seg.length != 4) throw new ApiException(404, "Not found.");
                    long target = id(seg[2]);
                    if (seg[1].equals("donations") && seg[3].equals("dismiss")) Service.adminDismiss(c, target);
                    else if (seg[1].equals("donations") && seg[3].equals("remove")) Service.adminRemove(c, target);
                    else if (seg[1].equals("users") && seg[3].equals("suspend")) Service.adminSetUserStatus(c, target, "suspended");
                    else if (seg[1].equals("users") && seg[3].equals("activate")) Service.adminSetUserStatus(c, target, "active");
                    else throw new ApiException(404, "Not found.");
                    break;
                default:
                    throw new ApiException(404, "Not found.");
            }
            respondState(ex, c, uid);
        } catch (ApiException e) {
            json(ex, e.status, error(e.getMessage()));
        } catch (SQLException e) {
            e.printStackTrace();
            json(ex, 500, error("Database error. Check that MySQL is running and the settings are correct."));
        }
    }

    private static long id(String s) {
        try { return Long.parseLong(s); } catch (NumberFormatException e) { throw new ApiException(404, "Not found."); }
    }

    private static void respondState(HttpExchange ex, Connection c, long uid) throws IOException, SQLException {
        Map<String, Object> out = new HashMap<>();
        out.put("ok", true);
        out.put("state", Service.state(c, uid));
        json(ex, 200, out);
    }

    // ---------- sessions and login throttling ----------

    private static String token(HttpExchange ex) {
        String h = ex.getRequestHeaders().getFirst("Cookie");
        if (h == null) return null;
        for (String part : h.split(";")) {
            String p = part.trim();
            if (p.startsWith("mb_session=")) return p.substring("mb_session=".length());
        }
        return null;
    }

    private static Long currentUser(HttpExchange ex, Connection c) throws SQLException {
        String t = token(ex);
        if (t == null) return null;
        Session s = SESSIONS.get(t);
        if (s == null || s.expires() < System.currentTimeMillis()) { SESSIONS.remove(t); return null; }
        String[] rs = Service.roleAndStatus(c, s.uid());
        if (rs == null || !"active".equals(rs[1])) { SESSIONS.remove(t); return null; }
        return s.uid();
    }

    private static void startSession(HttpExchange ex, long uid) {
        byte[] b = new byte[32];
        RANDOM.nextBytes(b);
        String t = HexFormat.of().formatHex(b);
        SESSIONS.put(t, new Session(uid, System.currentTimeMillis() + SESSION_MS));
        ex.getResponseHeaders().add("Set-Cookie", cookie(t, (int) (SESSION_MS / 1000)));
    }

    private static String cookie(String value, int maxAge) {
        return "mb_session=" + value + "; Path=/; HttpOnly; SameSite=Lax; Max-Age=" + maxAge + (SECURE_COOKIE ? "; Secure" : "");
    }

    private static void throttleCheck(String key) {
        long[] f = FAILED_LOGINS.get(key);
        if (f == null) return;
        if (System.currentTimeMillis() - f[1] > 10 * 60 * 1000) { FAILED_LOGINS.remove(key); return; }
        if (f[0] >= 5) throw new ApiException(429, "Too many failed attempts. Try again in a few minutes.");
    }

    private static void throttleFail(String key) {
        FAILED_LOGINS.compute(key, (k, f) -> {
            long now = System.currentTimeMillis();
            if (f == null || now - f[1] > 10 * 60 * 1000) return new long[]{1, now};
            f[0]++;
            return f;
        });
    }

    // ---------- responses ----------

    private static Map<String, Object> error(String msg) {
        Map<String, Object> m = new HashMap<>();
        m.put("error", msg);
        return m;
    }

    private static String readBody(HttpExchange ex) throws IOException {
        try (InputStream in = ex.getRequestBody()) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                if (out.size() > MAX_BODY) throw new ApiException(413, "Request is too large.");
            }
            return out.toString(StandardCharsets.UTF_8);
        }
    }

    private static void json(HttpExchange ex, int status, Object body) throws IOException {
        send(ex, status, Json.stringify(body).getBytes(StandardCharsets.UTF_8), "application/json; charset=utf-8");
    }

    private static void send(HttpExchange ex, int status, byte[] bytes, String type) throws IOException {
        ex.getResponseHeaders().set("Content-Type", type);
        ex.getResponseHeaders().set("Cache-Control", "no-store");
        ex.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
        boolean head = ex.getRequestMethod().equals("HEAD");
        ex.sendResponseHeaders(status, head ? -1 : bytes.length);
        if (!head) ex.getResponseBody().write(bytes);
    }

    // ---------- website files ----------

    private static void staticFile(HttpExchange ex, String path) throws IOException {
        String m = ex.getRequestMethod();
        if (!m.equals("GET") && !m.equals("HEAD")) { json(ex, 405, error("Method not allowed.")); return; }
        if (path.equals("/")) path = "/index.html";
        Path f = PUBLIC.resolve(path.substring(1)).normalize();
        if (!f.startsWith(PUBLIC) || !Files.isRegularFile(f)) { send(ex, 404, "Not found".getBytes(StandardCharsets.UTF_8), "text/plain; charset=utf-8"); return; }
        String name = f.getFileName().toString().toLowerCase();
        String type = name.endsWith(".html") ? "text/html; charset=utf-8"
                : name.endsWith(".css") ? "text/css; charset=utf-8"
                : name.endsWith(".js") ? "text/javascript; charset=utf-8"
                : name.endsWith(".json") ? "application/json; charset=utf-8"
                : name.endsWith(".png") ? "image/png"
                : name.endsWith(".jpg") || name.endsWith(".jpeg") ? "image/jpeg"
                : name.endsWith(".svg") ? "image/svg+xml"
                : name.endsWith(".ico") ? "image/x-icon"
                : "application/octet-stream";
        byte[] bytes = Files.readAllBytes(f);
        ex.getResponseHeaders().set("Content-Type", type);
        ex.getResponseHeaders().set("Cache-Control", "no-cache");
        ex.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
        boolean head = m.equals("HEAD");
        ex.sendResponseHeaders(200, head ? -1 : bytes.length);
        if (!head) ex.getResponseBody().write(bytes);
    }
}
