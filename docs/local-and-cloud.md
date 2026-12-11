# Local SQLite and Railway MySQL

Without `ACCOUNTING_API_URL`, the desktop opens local SQLite and can optionally link that account to the cloud for offline sync. With `ACCOUNTING_API_URL` set, it uses the original direct API mode, which requires internet. Only the backend has MySQL credentials. For offline use, choose the local desktop and **Link / Sign In to Cloud**, or use the packaged **Start Synced.cmd** launcher.

## Offline sync

1. Deploy this version of the backend first. It adds `/api/sync` and creates sync metadata without replacing existing cloud transactions.
2. Open **Start Synced.cmd**, or launch the local desktop with `ACCOUNTING_SYNC_URL=https://your-api.up.railway.app` and `ACCOUNTING_API_URL` unset. The sync URL only prefills the link form; it never uploads without account linking.
3. Sign into your local account. For a new device, create a local account with the same email as your cloud account. Local and cloud passwords may differ.
4. Click **Link / Sign In to Cloud**, verify the backend URL, and enter that email's cloud password. If the cloud account does not exist, select **Create this account in the cloud**. This explicitly combines that account's local and cloud entries. Other accounts are unaffected.
5. Keep the app open. It syncs immediately after linking, every 30 seconds while the dashboard is visible, and when you click **Sync Now**. The status shows pending changes and the last completed sync. Work continues in SQLite during outages, with automatic retry when the connection returns.

Cloud passwords and bearer tokens are not stored on disk. After restarting the app, signing out, resetting the cloud password, or the eight-hour session expiry, sign into cloud again to resume sync. Offline local sign-in remains available. Closing the app does not wait for a final upload; pending changes survive restart. A plain local launch also resumes an existing link after cloud sign-in. Direct online mode remains available separately.

Entries get stable UUIDs independent of each device's integer IDs. Adds and deletions commit with their sync metadata, and deletions retain tombstones. Uploads use durable operation IDs and server revision checks, so retrying an interrupted upload does not duplicate it. Changes made locally during an upload remain pending. Conflicts retain both versions until **Review Conflicts** offers **Keep Local**, **Keep Cloud**, or **Decide Later**. A second remote change after review still requires another version check. The current UI has no entry-edit form; the protocol also checks updates submitted through sync.

Initial linking merges entries by UUID, not by matching date/amount/description. Independently entered copies of the same transaction are distinct and require manual reconciliation. For additional devices, start with an empty local ledger and download the cloud ledger. Do not separately import the same legacy ledger on multiple devices. Existing local SQLite files receive a `.before-sync-<id>.bak` snapshot before sync metadata is added. Keep backups until you verify the merged ledger. A ledger is bound to one backend URL to prevent accidentally mixing unrelated servers.

Only ledger entries and adjustments sync. Reports recalculate from them. Passwords, password-reset configuration and historical activity logs remain local to each system; uploads/downloads and conflict choices create their own audit entries. Tombstones and operation receipts are retained indefinitely for safe retries; the current pull reads the full account ledger, suitable for this app's current scale. Server restore or deliberate database replacement requires reconciliation; it must not silently discard client revision history.

Each account has its own transactions, adjustments, reports and activity history. API identity comes from an expiring bearer session, never an owner supplied by the client. Sessions are stored as SHA-256 token hashes in the database, expire after eight hours, and are revoked on logout and successful password reset. New passwords require 8–128 characters and use the existing salted PBKDF2 implementation.

## Existing local data

On the first local launch after this update, the app creates a consistent `accounting.db.before-accounts-<id>.bak` snapshot before adding ledger ownership. Existing transactions keep their IDs and amounts and are assigned to `admin@company.com`, as requested. New accounts start empty. Demo transactions are no longer inserted automatically. Existing local users and passwords remain usable; the cloud server never seeds a default administrator or demo data.

Keep the backup until you have checked the migrated ledger. The update uploads ledger entries only after you explicitly link that local account to cloud. Do not point an older app version at the migrated database.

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

The Docker context excludes databases, `.env`, mail credentials, build archives and Git history. No cloud resources are created by building this repository.

The initial server uses bounded request workers and one JDBC connection per request. It has a conservative in-memory authentication limit of 30 attempts per minute per direct peer address. Behind Railway's proxy this may be shared by users; before high-volume/multi-replica deployment, use a trusted-proxy-aware distributed rate limiter and a database connection pool. Sync and cloud linking run in background workers. Original direct API mode still performs HTTP operations synchronously, with timeouts.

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
| GET | `/api/sync` | Own ledger entries and deletion markers with stable UUIDs and revisions |
| POST | `/api/sync` | Own entry mutation with `uid`, `baseRevision`, `operation`, `deleted`, `transaction`; returns `accepted` and current `entry` |
| GET | `/api/activity?search=&limit=100&offset=0` | Own history, maximum 501 rows per page |
| POST | `/api/activity` | Page-view event with `page` string |

Send JSON with `Content-Type: application/json`. Protected routes require `Authorization: Bearer <token>`. Transaction amounts are decimal strings; balances and reports continue to use `BigDecimal` in the desktop.

## Validation

```powershell
mvn package
javac --release 17 -cp 'target/classes;lib/*' -d target/cloud-test-classes scripts/CloudModeTest.java
java -Djava.awt.headless=true -cp 'target/classes;target/cloud-test-classes;lib/*' CloudModeTest
javac --release 17 -cp 'target/classes;lib/*' -d target/sync-test-classes scripts/SyncTest.java
java -Djava.awt.headless=true -cp 'target/classes;target/sync-test-classes;lib/*' SyncTest
```

These tests use disposable local databases under `target`, and check migration backups, ledger isolation, forged owners, cross-account deletes, exact amounts, session invalidation, and the real HTTP desktop transport. To also run against MySQL, set `ACCOUNTING_TEST_MYSQL_URL` to a **dedicated disposable test schema**, never your live database. The CI workflow runs that MySQL path with a MySQL 8.4 service.

References: [Railway MySQL variables and private networking](https://docs.railway.com/databases/mysql), [Dockerfile deployment](https://docs.railway.com/builds/dockerfiles), [healthchecks and PORT](https://docs.railway.com/deployments/healthchecks).
