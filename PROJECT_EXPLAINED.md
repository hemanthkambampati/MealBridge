# MealBridge: project explained (study guide)

Use this file to prepare for an interview. It explains what the project is, how it works, how the code is
organised, and the questions people usually ask. It is written in simple English.

## 1. What is MealBridge?
A website that connects hotels, restaurants and function halls (donors) with NGOs and individuals
(receivers) so that safe leftover food is collected instead of wasted.

- A **donor** posts food: what it is, how much, when it was prepared, how it is stored, and the pickup deadline.
- A **receiver** logs in, sees the available food, accepts it after a food safety checklist, and picks it up.
- The donor marks it handed over. The receiver confirms they received it. The donation is Completed.
- An **admin** manages accounts and reviews suspicious posts.
- **One account** can do both donating and receiving. After login the user chooses "Donate food" or
  "Receive food" and can switch at any time.

Status flow: `Available -> Accepted -> Picked Up -> Completed` (also `Expired` and `Cancelled`).

## 2. Architecture
```
Browser (HTML, CSS, JavaScript in public/index.html)
   |  fetch() with JSON, session cookie
   v
Java HTTP server (Main.java)  -- routes the request, checks login
   v
Service.java                  -- business rules + SQL (JDBC)
   v
MySQL (schema.sql)
```
- No framework. The server uses `com.sun.net.httpserver.HttpServer` from the JDK.
- The browser never talks to the database. It only calls the API. The server decides what each user may see.

## 3. Files and what each one does
| File | Purpose |
|---|---|
| `Main.java` | Starts the server, routes `/api/...` calls, serves the website files, manages sessions (random token in an HttpOnly cookie), limits failed logins |
| `Service.java` | All rules and SQL: register, login, profiles, create donation, accept, handover, received, release, cancel, admin actions, and `state()` which builds what a user may see |
| `Db.java` | Opens JDBC connections. Settings come from environment variables (no password in code). Can run a .sql file |
| `Passwords.java` | Hashes passwords with PBKDF2 (salted, 120,000 rounds). Never stores the real password |
| `Json.java` | A small JSON reader/writer so no extra library is needed |
| `ApiException.java` | An error with an HTTP status that is safe to show to the user |
| `public/index.html` | The whole website: home page, sign up, login, donor screen, receiver screen, admin screen |
| `schema.sql` | The 5 database tables |

## 4. Database (5 tables)
- `users` (id, user_role, name, email unique, password_hash, phone, area, status active/suspended)
- `user_profiles` (user_id, kind donor/receiver, type, name, extra) one row per role a user has
- `food_donations` (donor, source type and name, food, veg/non-veg, quantity + unit, prepared time, storage, deadline, area, address, status, reviewed flag)
- `donation_requests` (donation, receiver, status Accepted/Released/Completed/Cancelled) history of accepts
- `pickup_details` (donation, request, contact person, pickup time, handed over time, completed time)

Times are stored as UTC epoch milliseconds (BIGINT) to avoid time zone problems.

## 5. Important rules (all checked on the server)
- **Food safety:** hot or room-temperature food prepared more than 12 hours before the deadline is rejected;
  refrigerated food more than 48 hours. The donor must confirm clean, covered containers.
- **Receiver checklist:** four ticks required before accepting.
- **Pickup time** must be between now and the pickup deadline.
- **Expiry:** food not collected by the deadline becomes `Expired` (runs on every request).
- **No double accept:** accepting is one atomic SQL statement:
  `UPDATE food_donations SET status='Accepted' WHERE id=? AND status='Available' AND deadline_at > ?`
  If it changes 0 rows, someone else was first and the user gets "already accepted". Tested with 8 users
  at the same instant: exactly 1 wins. Accept also runs in a transaction (commit or rollback together
  with the request and pickup rows).
- **You cannot accept your own donation.**
- **Phone numbers are shared only after accept:** once a donation is Accepted or Picked Up, the donor sees the
  receiver's phone and the receiver sees the donor's phone, so they can arrange the pickup. Before that, and after
  the donation is completed, released or cancelled, the phone numbers are hidden. The server enforces this
  (`phoneVisible` in `Service.state`), not just the page.
- **Expiring soon alert:** available food with less than 1 hour left gets a red "Expiring soon" tag, and the donor's
  dashboard shows a banner. The list refreshes every 30 seconds. (Email or SMS alerts are a future step.)
- **Quantity units:** packets, plates/servings, kg, litres.
- **Flagged posts for admin:** very large quantity, 3+ posts within an hour, possible duplicates.

## 6. Security and privacy
- Passwords: salted PBKDF2 hash. The plain password is never stored or logged.
- Sessions: random 256-bit token in an HttpOnly, SameSite=Lax cookie. Suspended users are logged out immediately.
- Every action is authorised on the server (admin-only routes, owner-only actions).
- SQL: only `PreparedStatement` with `?` parameters, so SQL injection is prevented.
- Privacy: other users get only public names, never email, phone or home address. Admin sees everything.
- Login throttling: after 5 failed attempts, wait 10 minutes.
- POST requests must be `application/json`; request size is limited to 64 KB; static files are protected against `../` path tricks.
- The first admin is created from `ADMIN_EMAIL` and `ADMIN_PASSWORD` (or a random password printed once). The admin cannot be created from the website.

## 7. How a request flows (example: accept food)
1. Receiver ticks the checklist and clicks Confirm. `index.html` sends `POST /api/donations/12/accept`
   with `{contact, pickupAt, checklist:true}`.
2. `Main` reads the session cookie, finds the user, calls `Service.accept`.
3. `Service` checks: receiver profile exists, not own donation, contact given, pickup time valid, checklist ticked.
4. It runs the atomic UPDATE. 0 rows means error 409. 1 row means it inserts into `donation_requests` and
   `pickup_details` and commits.
5. The server returns the user's fresh `state`, and the page redraws.

## 8. What was tested and what was not
- Tested: more than 50 API checks, a race test with 8 simultaneous accepts, and a full browser-simulation run of the
  website against the real backend (two users plus admin).
- Tests ran on **Apache Derby (in memory)**, not MySQL. The SQL is standard, but MySQL was not available
  to test with. Be honest about this in an interview.
- Not done yet: HTTPS, connection pooling (one connection per request now), email/SMS alerts (only in-app alerts exist), photo upload,
  map search, automated unit tests in JUnit.

## 9. Interview questions and short answers
**Explain the project in one minute.**
MealBridge connects donors with surplus food to NGOs and individuals. Donors post food with a deadline,
receivers accept it after a safety checklist, and the status is tracked until completion. An admin
monitors everything. It is built with a Java and JDBC backend, MySQL and a plain JavaScript frontend.

**Why no Spring Boot?** I wanted to understand the basics first: HTTP, sessions, JDBC and SQL. Moving the
same Service logic into Spring Boot controllers is the next step.

**How do you stop two NGOs accepting the same food?** One atomic UPDATE with `WHERE status='Available'`.
The database lets only one statement win. I tested it with 8 parallel requests.

**How do you store passwords?** PBKDF2 with a random salt and 120,000 iterations, stored as one string.
Login compares hashes in constant time.

**How do you prevent SQL injection?** PreparedStatement with parameters everywhere.

**What is a transaction and where did you use it?** A group of SQL steps that all succeed or all fail.
In `accept` and `release`: status change, request row and pickup row are saved together.

**How do sessions work?** On login the server creates a random token, keeps it in memory with the user id,
and sends it as an HttpOnly cookie. Each request is matched to a user by that token.

**What would you improve?** Use a connection pool (HikariCP), move sessions to the database or Redis,
add HTTPS, email/SMS reminders, location search, image upload, JUnit tests, and Spring Boot.

**What was the hardest part?** Designing the status flow and handling concurrent accepts safely; also
deciding what each user is allowed to see.

**Why store time as epoch milliseconds?** It avoids time zone and daylight saving bugs between the
browser, the server and MySQL.

## 10. Demo script (2 minutes)
1. Sign up, choose Donate food, set up as Hotel / Restaurant, post food.
2. Log out, sign up as a second user, choose Receive food (NGO), accept the food with the checklist.
3. Log in as the donor again, mark Handed over.
4. As the receiver, Confirm food received. Status becomes Completed.
5. Log in as admin to show totals, flagged posts, and account suspend.
