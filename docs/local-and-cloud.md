# Local SQLite and Railway MySQL

The same desktop supports two explicit modes. Without `ACCOUNTING_API_URL`, it opens its local SQLite database. With that variable set, it uses the Railway HTTP API; only the backend has MySQL credentials. A failed online request does not switch to local data. The two databases are independent: there is no automatic offline synchronization.

Each account has its own transactions, adjustments, reports and activity history. API identity comes from an expiring bearer session, never an owner supplied by the client. Sessions are stored as SHA-256 token hashes in the database, expire after eight hours, and are revoked on logout and successful password reset. New passwords require 8–128 characters and use the existing salted PBKDF2 implementation.

## Existing local data

On the first local launch after this update, the app creates a consistent `accounting.db.before-accounts-<id>.bak` snapshot before adding ledger ownership. Existing transactions keep their IDs and amounts and are assigned to `admin@company.com`, as requested. New accounts start empty. Demo transactions are no longer inserted automatically. Existing local users and passwords remain usable; the cloud server never seeds a default administrator or demo data.

Keep the backup until you have checked the migrated ledger. The update does not upload the local database to MySQL. Do not point an older app version at the migrated database.

## Run the desktop locally

```powershell
mvn package
Remove-Item Env:ACCOUNTING_API_URL -ErrorAction SilentlyContinue
java -cp 'target/classes;lib/*' AccountingSystem
```

To use a different local data folder, add `-Daccounting.dataDir=C:\path\to\data` before `-cp`. The folder must exist and be writable. Configuration comes from process environment variables or Java system properties; `.env` is only automatically read by Docker Compose.

## Run the API with local MySQL

Install Docker with Compose, copy `.env.example` to `.env`, and replace both sample passwords. Then:

```powershell
docker compose up --build -d
Invoke-RestMethod http://localhost:8080/health
$env:ACCOUNTING_API_URL = 'http://localhost:8080'
java -cp 'target/classes;lib/*' AccountingSystem
```

MySQL is private inside Compose and persists in `mysql-data`. Use Create Account to create a cloud account. Local accounts are not automatically copied. Never use `docker compose down -v` unless you intend to delete that development database.

For API testing without MySQL, set `ACCOUNTING_SERVER_LOCAL=true` and launch `AccountingServer` with a separate writable `-Daccounting.dataDir` folder. This is for local testing; the deployed service requires MySQL by default.

## Deploy on Railway

1. Create a Railway project and add a MySQL service. Keep its database endpoint private.
2. Add a backend service from this repository, with the repository root as its root directory. Railway will build the root `Dockerfile`; it starts `AccountingServer`, not the Swing desktop.
3. Add backend variable `MYSQL_URL=${{MySQL.MYSQL_URL}}` (adjust `MySQL` if the database service has a different name). `DATABASE_URL` also works and takes precedence. JDBC URLs may use separate `DATABASE_USER` and `DATABASE_PASSWORD` variables.
4. Keep `DATABASE_SSL_MODE=REQUIRED` or use `VERIFY_IDENTITY` with the provider's trusted certificate configuration. For a provider that does not support TLS, only disable it deliberately on its private network. Do not disable verification on a public database connection.
5. Set the healthcheck path to `/health` in Railway service settings. The app binds to `0.0.0.0` and reads Railway's `PORT`. Generate an HTTPS domain for the backend service.
6. If password recovery is needed, set `ACCOUNTING_GMAIL_ADDRESS` and `ACCOUNTING_GMAIL_APP_PASSWORD` on the backend. They are not desktop settings in online mode. Confirm your Railway service allows the SMTP connection, then test recovery before giving users the URL.
7. In the desktop launch environment set `ACCOUNTING_API_URL=https://your-api.up.railway.app`. Use the service root URL, without `/api`. Restart the desktop and create an account.

The Docker context excludes databases, `.env`, mail credentials, build archives and Git history. No cloud resources are created by building this repository. No Railway deployment or existing-data upload has been performed.

The initial server uses bounded request workers and one JDBC connection per request. It has a conservative in-memory authentication limit of 30 attempts per minute per direct peer address. Behind Railway's proxy this may be shared by users; before high-volume/multi-replica deployment, use a trusted-proxy-aware distributed rate limiter and a database connection pool. The desktop currently performs HTTP operations synchronously, with timeouts; a slow network can temporarily pause its UI.

## API routes

| Method | Route | Access |
| --- | --- | --- |
| GET | `/health` | Public readiness check against the database |
| POST | `/api/auth/register`, `/api/auth/login` | Email/password; returns token and email |
| POST | `/api/auth/reset/request` | Email; generic response avoids disclosing registration |
| POST | `/api/auth/reset/complete` | Email, six-digit code, new password |
| POST | `/api/auth/logout` | Bearer session |
| GET/POST | `/api/transactions` | Own ledger; POST uses date, description, debit, credit, amount, adjustment |
| DELETE | `/api/transactions/{id}` | Own ledger only |
| GET | `/api/activity?search=&limit=100&offset=0` | Own history, maximum 501 rows per page |
| POST | `/api/activity` | Page-view event with `page` string |

Send JSON with `Content-Type: application/json`. Protected routes require `Authorization: Bearer <token>`. Transaction amounts are decimal strings; balances and reports continue to use `BigDecimal` in the desktop.

## Validation

```powershell
mvn package
javac --release 17 -cp 'target/classes;lib/*' -d target/cloud-test-classes scripts/CloudModeTest.java
java -Djava.awt.headless=true -cp 'target/classes;target/cloud-test-classes;lib/*' CloudModeTest
```

These tests use disposable local databases under `target`, and check migration backups, ledger isolation, forged owners, cross-account deletes, exact amounts, session invalidation, and the real HTTP desktop transport. To also run against MySQL, set `ACCOUNTING_TEST_MYSQL_URL` to a **dedicated disposable test schema**, never your live database. The CI workflow runs that MySQL path with a MySQL 8.4 service.

References: [Railway MySQL variables and private networking](https://docs.railway.com/databases/mysql), [Dockerfile deployment](https://docs.railway.com/builds/dockerfiles), [healthchecks and PORT](https://docs.railway.com/deployments/healthchecks).
