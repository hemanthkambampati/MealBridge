# MealBridge: surplus food donation website

Hotels, restaurants and functions post food they have left. NGOs and individuals accept it, collect it
before the deadline and confirm it. One account can both donate and receive.

**Stack:** HTML, CSS, JavaScript (frontend) + Java 17, JDBC, MySQL (backend). No framework: the server
uses the JDK built-in HTTP server, so the only library you need is the MySQL JDBC driver.

## Folders
```
schema.sql                      MySQL tables
src/main/java/com/mealbridge/   Java backend (Main, Service, Db, Json, Passwords, ApiException)
public/index.html               the website (talks to the backend with fetch)
tests/                          the tests I ran (see "Testing")
prototype/                      the older single-file version that stores data in the browser only
build.sh / build.bat            compile
run.sh / run.bat                start the server
lib/                            put the MySQL driver jar here
```

## Run it
1. Install JDK 17+ and MySQL 8.
2. In MySQL: `CREATE DATABASE mealbridge CHARACTER SET utf8mb4;` then run `schema.sql` on that database.
   (Or set `SCHEMA_FILE=schema.sql` in run.sh and the tables are created on start.)
3. Download the MySQL JDBC driver jar (mysql-connector-j) into `lib/`.
4. Edit `run.sh` (or `run.bat`): set `DB_USER`, `DB_PASS`, `ADMIN_PASSWORD`.
5. `./build.sh` then `./run.sh`, then open http://127.0.0.1:8080/

On the first start the server creates the admin account (email from `ADMIN_EMAIL`). If you do not set
`ADMIN_PASSWORD`, a random password is printed once in the console.

## API (all JSON, session cookie `mb_session`)
| Method and path | Who | What |
|---|---|---|
| POST /api/register, /api/login, /api/logout | anyone | account and session |
| GET /api/state | logged in | the data this user is allowed to see |
| POST /api/profile | user | donor or receiver details (once per role) |
| POST /api/donations | donor | post food |
| POST /api/donations/{id}/accept | receiver | accept with the safety checklist |
| POST /api/donations/{id}/cancel, handover, received, release | owner | status changes |
| POST /api/admin/donations/{id}/dismiss, remove | admin | review flagged posts |
| POST /api/admin/users/{id}/suspend, activate | admin | manage accounts |

## Testing (honest summary)
- The backend was tested with an in-memory Apache Derby database, not with MySQL (MySQL was not available
  where I built it). The SQL is standard, but if MySQL gives an error on the first run, send me the message.
- more than 50 API checks pass (rules, permissions, privacy, suspended users, login throttling, path traversal).
- 8 receivers accepting the same food at the same moment: exactly 1 wins, 7 get "already accepted".
- The website was run against the backend in a simulated browser with two users: sign up, donate, accept,
  handover, confirm, admin dashboard. All steps pass.
- Not done: real browser check on phones, HTTPS, connection pooling, automatic emails or SMS.
