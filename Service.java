package com.mealbridge;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.security.SecureRandom;
import java.sql.*;
import java.util.*;
import java.util.regex.Pattern;

/**
 * All business rules and SQL live here. Every method gets a JDBC Connection from the caller.
 * Times are stored as UTC epoch milliseconds (BIGINT) to avoid time zone surprises.
 */
public final class Service {
    private Service() {}

    static final long HOUR = 3_600_000L;
    static final Set<String> SOURCES = Set.of("Hotel", "Restaurant", "Function / event");
    static final Set<String> FOOD_TYPES = Set.of("Veg", "Non-veg", "Mixed");
    static final Set<String> STORAGE = Set.of("Hot-held above 60\u00b0C", "Refrigerated below 5\u00b0C", "Sealed, room temperature");
    static final Set<String> UNITS = Set.of("packets", "plates", "kg", "litres");
    static final Set<String> DONOR_TYPES = Set.of("Hotel / Restaurant", "Function / event");
    static final Set<String> RECEIVER_TYPES = Set.of("NGO / organisation", "Individual");
    static final Pattern EMAIL = Pattern.compile("^\\S+@\\S+\\.\\S+$");

    // ---------- small helpers ----------

    static ApiException bad(String msg) { return new ApiException(400, msg); }

    static String s(Map<String, Object> m, String k) {
        Object v = m.get(k);
        return v == null ? "" : String.valueOf(v).trim();
    }

    static double num(Map<String, Object> m, String k) {
        Object v = m.get(k);
        if (v instanceof Number) return ((Number) v).doubleValue();
        try { return Double.parseDouble(String.valueOf(v)); } catch (Exception e) { return Double.NaN; }
    }

    static void max(String v, int len, String what) {
        if (v.length() > len) throw bad(what + " is too long.");
    }

    static void bind(PreparedStatement ps, Object[] args) throws SQLException {
        for (int i = 0; i < args.length; i++) {
            if (args[i] == null) ps.setNull(i + 1, Types.VARCHAR); else ps.setObject(i + 1, args[i]);
        }
    }

    static int update(Connection c, String sql, Object... args) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            bind(ps, args);
            return ps.executeUpdate();
        }
    }

    static long insert(Connection c, String sql, Object... args) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            bind(ps, args);
            ps.executeUpdate();
            try (ResultSet rs = ps.getGeneratedKeys()) {
                return rs.next() ? rs.getLong(1) : -1;
            }
        }
    }

    // ---------- housekeeping ----------

    /** Food nobody collected before its deadline becomes Expired. Runs on every request. */
    public static void expire(Connection c) throws SQLException {
        update(c, "UPDATE food_donations SET status='Expired' WHERE status='Available' AND deadline_at < ?", System.currentTimeMillis());
    }

    /** Creates the first admin account if none exists. Returns {email, password-or-null}. */
    public static String[] ensureAdmin(Connection c) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT 1 FROM users WHERE user_role='admin'");
             ResultSet rs = ps.executeQuery()) {
            if (rs.next()) return null;
        }
        String email = Db.env("ADMIN_EMAIL", "admin@mealbridge.local").toLowerCase();
        String pw = System.getenv("ADMIN_PASSWORD");
        String shown = null;
        if (pw == null || pw.length() < 8) {
            String chars = "abcdefghijkmnpqrstuvwxyzABCDEFGHJKLMNPQRSTUVWXYZ23456789";
            SecureRandom r = new SecureRandom();
            StringBuilder b = new StringBuilder();
            for (int i = 0; i < 14; i++) b.append(chars.charAt(r.nextInt(chars.length())));
            pw = b.toString();
            shown = pw;
        }
        insert(c, "INSERT INTO users(user_role,name,email,password_hash,phone,area,status,created_at) VALUES('admin','MealBridge Admin',?,?,'','','active',?)",
                email, Passwords.hash(pw), System.currentTimeMillis());
        return new String[]{email, shown};
    }

    // ---------- accounts ----------

    public static long register(Connection c, Map<String, Object> b) throws SQLException {
        String name = s(b, "name"), email = s(b, "email").toLowerCase(), phone = s(b, "phone"), area = s(b, "area");
        String pw = b.get("password") == null ? "" : String.valueOf(b.get("password"));
        if (name.isEmpty() || email.isEmpty() || phone.isEmpty() || area.isEmpty() || pw.isEmpty()) throw bad("Fill in every field.");
        max(name, 100, "Name"); max(email, 150, "Email"); max(phone, 30, "Phone"); max(area, 100, "Area");
        if (!EMAIL.matcher(email).matches()) throw bad("Enter a valid email address.");
        if (pw.length() < 6) throw bad("Password needs at least 6 characters.");
        if (pw.length() > 200) throw bad("Password is too long.");
        try (PreparedStatement ps = c.prepareStatement("SELECT 1 FROM users WHERE email=?")) {
            ps.setString(1, email);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) throw new ApiException(409, "An account with this email already exists.");
            }
        }
        try {
            return insert(c, "INSERT INTO users(user_role,name,email,password_hash,phone,area,status,created_at) VALUES('user',?,?,?,?,?,'active',?)",
                    name, email, Passwords.hash(pw), phone, area, System.currentTimeMillis());
        } catch (SQLException e) {
            if (e.getSQLState() != null && e.getSQLState().startsWith("23")) throw new ApiException(409, "An account with this email already exists.");
            throw e;
        }
    }

    public static long login(Connection c, String email, String password) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT id,password_hash,status FROM users WHERE email=?")) {
            ps.setString(1, email.toLowerCase().trim());
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    Passwords.verifyDummy(password);
                    throw new ApiException(401, "Email or password is incorrect.");
                }
                if (!Passwords.verify(password, rs.getString(2))) throw new ApiException(401, "Email or password is incorrect.");
                if (!"active".equals(rs.getString(3))) throw new ApiException(403, "This account is suspended. Contact the admin.");
                return rs.getLong(1);
            }
        }
    }

    /** Returns {role, status} for a user id, or null if the user does not exist. */
    public static String[] roleAndStatus(Connection c, long uid) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT user_role,status FROM users WHERE id=?")) {
            ps.setLong(1, uid);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? new String[]{rs.getString(1), rs.getString(2)} : null;
            }
        }
    }

    public static void requireAdmin(Connection c, long uid) throws SQLException {
        String[] rs = roleAndStatus(c, uid);
        if (rs == null || !"admin".equals(rs[0])) throw new ApiException(403, "Admin access only.");
    }

    public static void saveProfile(Connection c, long uid, Map<String, Object> b) throws SQLException {
        String[] rs = roleAndStatus(c, uid);
        if (rs == null || "admin".equals(rs[0])) throw new ApiException(403, "Admin accounts do not have donor or receiver details.");
        String kind = s(b, "kind"), type = s(b, "type"), name = s(b, "name"), extra = s(b, "extra");
        if (!kind.equals("donor") && !kind.equals("receiver")) throw bad("Unknown profile kind.");
        if (!(kind.equals("donor") ? DONOR_TYPES : RECEIVER_TYPES).contains(type)) throw bad("Choose a type.");
        if (name.isEmpty()) throw bad("Enter the name.");
        max(name, 120, "Name"); max(extra, 200, "Details");
        if (kind.equals("receiver") && type.equals("Individual") && extra.isEmpty()) throw bad("Add your home address.");
        if (kind.equals("donor")) extra = "";
        int n = update(c, "UPDATE user_profiles SET ptype=?,pname=?,extra=? WHERE user_id=? AND kind=?", type, name, extra, uid, kind);
        if (n == 0) update(c, "INSERT INTO user_profiles(user_id,kind,ptype,pname,extra) VALUES(?,?,?,?,?)", uid, kind, type, name, extra);
    }

    static void requireProfile(Connection c, long uid, String kind) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT 1 FROM user_profiles WHERE user_id=? AND kind=?")) {
            ps.setLong(1, uid);
            ps.setString(2, kind);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) throw new ApiException(403, "Set up your " + kind + " details first.");
            }
        }
    }

    // ---------- donations ----------

    public static long createDonation(Connection c, long uid, Map<String, Object> b) throws SQLException {
        requireProfile(c, uid, "donor");
        String source = s(b, "source"), sourceName = s(b, "sourceName"), name = s(b, "name"), type = s(b, "type");
        String unit = s(b, "unit").isEmpty() ? "packets" : s(b, "unit");
        String storage = s(b, "storage"), area = s(b, "area"), address = s(b, "address");
        double qty = num(b, "qty"), prep = num(b, "prepared"), dead = num(b, "deadline");
        long now = System.currentTimeMillis();
        if (name.isEmpty() || sourceName.isEmpty() || address.isEmpty() || area.isEmpty()) throw bad("Add the donor name, food items, area and pickup address.");
        max(name, 150, "Food items"); max(sourceName, 120, "Donor name"); max(area, 100, "Area"); max(address, 200, "Address");
        if (!SOURCES.contains(source) || !FOOD_TYPES.contains(type) || !STORAGE.contains(storage) || !UNITS.contains(unit)) throw bad("Choose valid options for the food details.");
        if (Double.isNaN(qty) || qty <= 0) throw bad("Enter how much food is available.");
        if (qty > 100000) throw bad("That quantity is too large.");
        if (Double.isNaN(prep) || Double.isNaN(dead)) throw bad("Set the prepared time and pickup deadline.");
        if (prep > now + 60_000) throw bad("Prepared time cannot be in the future.");
        if (dead <= now) throw bad("Pickup deadline must be in the future.");
        long maxHours = storage.startsWith("Refrigerated") ? 48 : 12;
        if (dead - prep > maxHours * HOUR)
            throw bad("Food prepared more than " + maxHours + " hours before the deadline with this storage is not safe to donate. Shorten the deadline or change the storage.");
        if (!Boolean.TRUE.equals(b.get("packed"))) throw bad("Confirm the food is in clean, covered containers.");
        BigDecimal q = BigDecimal.valueOf(qty).setScale(2, RoundingMode.HALF_UP);
        return insert(c, "INSERT INTO food_donations(donor_id,source_type,source_name,food_name,food_kind,quantity,qty_unit,prepared_at,storage,deadline_at,area,address,status,reviewed,created_at) "
                        + "VALUES(?,?,?,?,?,?,?,?,?,?,?,?,'Available',0,?)",
                uid, source, sourceName, name, type, q, unit, (long) prep, storage, (long) dead, area, address, now);
    }

    /** The first receiver to accept wins: the status change is one atomic UPDATE. */
    public static void accept(Connection c, long uid, long id, Map<String, Object> b) throws SQLException {
        requireProfile(c, uid, "receiver");
        long donorId, deadline;
        try (PreparedStatement ps = c.prepareStatement("SELECT donor_id,deadline_at FROM food_donations WHERE id=?")) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) throw new ApiException(404, "Donation not found.");
                donorId = rs.getLong(1);
                deadline = rs.getLong(2);
            }
        }
        if (donorId == uid) throw bad("You cannot accept your own donation.");
        String contact = s(b, "contact");
        double pickup = num(b, "pickupAt");
        long now = System.currentTimeMillis();
        if (contact.isEmpty()) throw bad("Add a contact person for pickup.");
        max(contact, 100, "Contact person");
        if (Double.isNaN(pickup) || pickup < now - 60_000 || pickup > deadline) throw bad("Pickup time must be between now and the pickup deadline.");
        if (!Boolean.TRUE.equals(b.get("checklist"))) throw bad("Tick every item in the food safety checklist.");

        c.setAutoCommit(false);
        try {
            int n = update(c, "UPDATE food_donations SET status='Accepted' WHERE id=? AND status='Available' AND deadline_at > ?", id, now);
            if (n != 1) throw new ApiException(409, "Another receiver accepted this donation first, or it is no longer available.");
            long reqId = insert(c, "INSERT INTO donation_requests(donation_id,receiver_id,status,created_at) VALUES(?,?,'Accepted',?)", id, uid, now);
            update(c, "INSERT INTO pickup_details(donation_id,request_id,contact,pickup_at) VALUES(?,?,?,?)", id, reqId, contact, (long) pickup);
            c.commit();
        } catch (SQLException | RuntimeException e) {
            c.rollback();
            throw e;
        } finally {
            c.setAutoCommit(true);
        }
    }

    public static void cancel(Connection c, long uid, long id) throws SQLException {
        if (update(c, "UPDATE food_donations SET status='Cancelled' WHERE id=? AND donor_id=? AND status='Available'", id, uid) != 1)
            throw new ApiException(409, "This donation cannot be cancelled now.");
    }

    public static void handover(Connection c, long uid, long id) throws SQLException {
        if (update(c, "UPDATE food_donations SET status='Picked Up' WHERE id=? AND donor_id=? AND status='Accepted'", id, uid) != 1)
            throw new ApiException(409, "This donation is not waiting for handover.");
        update(c, "UPDATE pickup_details SET handed_over_at=? WHERE donation_id=?", System.currentTimeMillis(), id);
    }

    public static void received(Connection c, long uid, long id) throws SQLException {
        long now = System.currentTimeMillis();
        int n = update(c, "UPDATE food_donations SET status='Completed' WHERE id=? AND status='Picked Up' AND id IN "
                + "(SELECT p.donation_id FROM pickup_details p JOIN donation_requests r ON r.id=p.request_id WHERE r.receiver_id=?)", id, uid);
        if (n != 1) throw new ApiException(409, "This donation is not waiting for your confirmation.");
        update(c, "UPDATE pickup_details SET completed_at=? WHERE donation_id=?", now, id);
        update(c, "UPDATE donation_requests SET status='Completed' WHERE donation_id=? AND receiver_id=? AND status='Accepted'", id, uid);
    }

    public static void release(Connection c, long uid, long id) throws SQLException {
        c.setAutoCommit(false);
        try {
            int n = update(c, "UPDATE food_donations SET status='Available' WHERE id=? AND status='Accepted' AND id IN "
                    + "(SELECT p.donation_id FROM pickup_details p JOIN donation_requests r ON r.id=p.request_id WHERE r.receiver_id=?)", id, uid);
            if (n != 1) throw new ApiException(409, "You cannot release this donation now.");
            update(c, "UPDATE donation_requests SET status='Released' WHERE donation_id=? AND receiver_id=? AND status='Accepted'", id, uid);
            update(c, "DELETE FROM pickup_details WHERE donation_id=?", id);
            c.commit();
        } catch (SQLException | RuntimeException e) {
            c.rollback();
            throw e;
        } finally {
            c.setAutoCommit(true);
        }
    }

    // ---------- admin ----------

    public static void adminDismiss(Connection c, long id) throws SQLException {
        update(c, "UPDATE food_donations SET reviewed=1 WHERE id=?", id);
    }

    public static void adminRemove(Connection c, long id) throws SQLException {
        if (update(c, "UPDATE food_donations SET status='Cancelled', reviewed=1 WHERE id=? AND status IN ('Available','Accepted')", id) != 1)
            throw new ApiException(409, "Only available or accepted donations can be removed.");
        update(c, "UPDATE donation_requests SET status='Cancelled' WHERE donation_id=? AND status='Accepted'", id);
    }

    public static void adminSetUserStatus(Connection c, long id, String status) throws SQLException {
        if (update(c, "UPDATE users SET status=? WHERE id=? AND user_role<>'admin'", status, id) != 1)
            throw new ApiException(404, "Account not found.");
    }

    // ---------- what the browser is allowed to see ----------

    public static Map<String, Object> state(Connection c, long uid) throws SQLException {
        Map<Long, Map<String, Object>> users = new LinkedHashMap<>();
        try (PreparedStatement ps = c.prepareStatement("SELECT id,user_role,name,email,phone,area,status FROM users ORDER BY id");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                Map<String, Object> u = new LinkedHashMap<>();
                u.put("id", rs.getLong(1));
                u.put("role", rs.getString(2));
                u.put("name", rs.getString(3));
                u.put("email", rs.getString(4));
                u.put("phone", rs.getString(5));
                u.put("area", rs.getString(6));
                u.put("status", rs.getString(7));
                u.put("profiles", new LinkedHashMap<String, Object>());
                users.put(rs.getLong(1), u);
            }
        }
        try (PreparedStatement ps = c.prepareStatement("SELECT user_id,kind,ptype,pname,extra FROM user_profiles");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                Map<String, Object> u = users.get(rs.getLong(1));
                if (u == null) continue;
                Map<String, Object> p = new LinkedHashMap<>();
                p.put("type", rs.getString(3));
                p.put("name", rs.getString(4));
                p.put("extra", rs.getString(5));
                @SuppressWarnings("unchecked")
                Map<String, Object> profiles = (Map<String, Object>) u.get("profiles");
                profiles.put(rs.getString(2), p);
            }
        }
        Map<String, Object> me = users.get(uid);
        if (me == null) return null;
        boolean admin = "admin".equals(me.get("role"));

        String sql = "SELECT d.id,d.donor_id,d.source_type,d.source_name,d.food_name,d.food_kind,d.quantity,d.qty_unit,d.prepared_at,d.storage,d.deadline_at,"
                + "d.area,d.address,d.status,d.reviewed,d.created_at,r.receiver_id,p.contact,p.pickup_at "
                + "FROM food_donations d JOIN users du ON du.id=d.donor_id "
                + "LEFT JOIN pickup_details p ON p.donation_id=d.id LEFT JOIN donation_requests r ON r.id=p.request_id ";
        if (!admin) sql += "WHERE d.donor_id=? OR r.receiver_id=? OR (d.status='Available' AND d.donor_id<>? AND du.status='active') ";
        sql += "ORDER BY d.created_at DESC";

        List<Map<String, Object>> donations = new ArrayList<>();
        Set<Long> related = new HashSet<>();
        Set<Long> phoneVisible = new HashSet<>(); // counterpart of an Accepted or Picked Up donation
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            if (!admin) { ps.setLong(1, uid); ps.setLong(2, uid); ps.setLong(3, uid); }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> d = new LinkedHashMap<>();
                    d.put("id", rs.getLong("id"));
                    d.put("donorId", rs.getLong("donor_id"));
                    related.add(rs.getLong("donor_id"));
                    d.put("source", rs.getString("source_type"));
                    d.put("sourceName", rs.getString("source_name"));
                    d.put("name", rs.getString("food_name"));
                    d.put("type", rs.getString("food_kind"));
                    d.put("qty", rs.getBigDecimal("quantity"));
                    d.put("unit", rs.getString("qty_unit"));
                    d.put("prepared", rs.getLong("prepared_at"));
                    d.put("storage", rs.getString("storage"));
                    d.put("deadline", rs.getLong("deadline_at"));
                    d.put("area", rs.getString("area"));
                    d.put("address", rs.getString("address"));
                    d.put("status", rs.getString("status"));
                    d.put("reviewed", rs.getInt("reviewed") == 1);
                    d.put("created", rs.getLong("created_at"));
                    long rid = rs.getLong("receiver_id");
                    boolean hasReceiver = !rs.wasNull();
                    if (hasReceiver) { d.put("ngoId", rid); related.add(rid); }
                    String st = rs.getString("status");
                    if (hasReceiver && ("Accepted".equals(st) || "Picked Up".equals(st))) {
                        long donor = rs.getLong("donor_id");
                        if (donor == uid) phoneVisible.add(rid);
                        if (rid == uid) phoneVisible.add(donor);
                    }
                    String contact = rs.getString("contact");
                    if (contact != null) d.put("contact", contact);
                    long pickup = rs.getLong("pickup_at");
                    if (!rs.wasNull()) d.put("pickupAt", pickup);
                    donations.add(d);
                }
            }
        }

        List<Map<String, Object>> visibleUsers = new ArrayList<>();
        for (Map<String, Object> u : users.values()) {
            long id = (Long) u.get("id");
            if (admin || id == uid) { visibleUsers.add(u); continue; }
            if (!related.contains(id)) continue;
            // Other people only get their public names, never email, phone or home address.
            Map<String, Object> pub = new LinkedHashMap<>();
            pub.put("id", id);
            pub.put("role", u.get("role"));
            pub.put("name", u.get("name"));
            pub.put("status", u.get("status"));
            if (phoneVisible.contains(id)) pub.put("phone", u.get("phone"));
            Map<String, Object> profiles = new LinkedHashMap<>();
            @SuppressWarnings("unchecked")
            Map<String, Object> real = (Map<String, Object>) u.get("profiles");
            for (Map.Entry<String, Object> e : real.entrySet()) {
                @SuppressWarnings("unchecked")
                Map<String, Object> p = (Map<String, Object>) e.getValue();
                Map<String, Object> pp = new LinkedHashMap<>();
                pp.put("type", p.get("type"));
                pp.put("name", p.get("name"));
                profiles.put(e.getKey(), pp);
            }
            pub.put("profiles", profiles);
            visibleUsers.add(pub);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("me", me);
        out.put("users", visibleUsers);
        out.put("donations", donations);
        return out;
    }
}
