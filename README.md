# YahdSell

A buy, sell and swap marketplace for Android, with its own small Kotlin server.
Everything here can run without paying for anything.

```
app/      Android app (Jetpack Compose, Hilt)
server/   Kotlin server (Ktor + PostgreSQL)
shared/   Code used by both: data models, the search parser and the API client
```

## What it costs

| Piece | Service | Price | Limits to know |
|---|---|---|---|
| Database and photo storage | Supabase free plan | Free, no card | 500 MB database, 1 GB files. A project with no activity for a week is paused; open the Supabase dashboard and press Restore. |
| Server | Render free web service | Free | Sleeps after 15 minutes with no requests, so the first request after that takes about 50 seconds. A free pinger (see below) keeps it awake. Render may ask for a card when you sign up; the free plan is not charged. |
| Maps | MapLibre + OpenFreeMap | Free, no key | None for normal use. |
| Push notifications | Firebase Cloud Messaging | Free on the Spark plan | Optional. |
| Payments | Stripe | Only Stripe's fee per payment | Optional and off by default. Listing is free unless you turn fees on. |
| Password reset emails | Any SMTP server, e.g. Gmail with an app password | Free | Optional. Without it, the app says reset is not available. |

Firebase is now used only for push notifications. Nothing else needs the paid Blaze plan.

## 1. Set up the database (Supabase)

1. Make a free project at supabase.com.
2. In **Project Settings > Database > Connection string**, copy the **Session pooler** URI. It looks like
   `postgresql://postgres.xxxx:PASSWORD@aws-0-REGION.pooler.supabase.com:5432/postgres`.
   Put your database password in place of `[YOUR-PASSWORD]`.
3. In **Project Settings > API**, copy the **Project URL** and the **service_role** key.
   The service_role key is a secret. Put it only in Render's settings, never in the app or in git.

The server creates its tables and a public `media` bucket by itself on first start.

## 2. Run the server (Render)

1. Push this repository to GitHub.
2. In Render choose **New > Blueprint** and pick the repository. It reads `render.yaml`.
3. Fill in the values it asks for:
   - `DATABASE_URL`: the Session pooler URI from step 1
   - `SUPABASE_URL`: the Project URL
   - `SUPABASE_SERVICE_KEY`: the service_role key
   - `ADMIN_EMAILS`: the email address(es) that should be admins, separated by commas
   - `JWT_SECRET` is generated for you.
4. When it is live, open `https://YOUR-SERVICE.onrender.com/health`. It should say `ok`.
5. Optional: add a free monitor at uptimerobot.com (or similar) that opens `/health` every 10 minutes, so the server doesn't sleep.

### Optional settings (add them in Render under Environment)

| Variable | What it turns on |
|---|---|
| `FCM_SERVICE_ACCOUNT_JSON` | Push notifications. In Firebase: Project settings > Service accounts > Generate new private key; paste the whole JSON file's contents. |
| `STRIPE_SECRET_KEY`, `STRIPE_WEBHOOK_SECRET` | Paid listing fees and promotions. Webhook address: `https://YOUR-SERVICE.onrender.com/stripe/webhook`, event `checkout.session.completed`. Fees stay at 0 until an admin changes them in the app. |
| `SMTP_HOST`, `SMTP_PORT`, `SMTP_USER`, `SMTP_PASSWORD`, `SMTP_FROM` | Password reset codes by email. |
| `CURRENCY` | Default `USD`. |
| `LISTING_DAYS` | How long a listing stays up. Default 30. |

## 3. Build the app

1. Make `local.properties` in the project root (it is not committed) and add your server address:
   ```
   API_BASE_URL=https://YOUR-SERVICE.onrender.com/
   ```
   Without it, the app talks to `http://10.0.2.2:8080/`, which is a server running on your own computer, seen from the emulator.
2. Keep `app/google-services.json` from your Firebase project if you want push notifications.
3. Open the project in Android Studio and run the `app` configuration.

### Install on a phone without Android Studio

Every push to `master` or `free-backend-rebuild` builds the app on GitHub and publishes it on the repository's **Releases** page as **Latest app build**. Open that page on your phone, tap `YahdSell.apk` and allow the install. The server address is set in `gradle.properties` (`API_BASE_URL`); a repository variable of the same name overrides it.

The published app is a shrunk release build signed with one fixed key, so each new build installs over the last. The key lives in three repository secrets (Settings > Secrets and variables > Actions > Secrets): `YAHDSELL_KEYSTORE_BASE64` (the keystore file, base64-encoded), `YAHDSELL_KEYSTORE_PASSWORD` and `YAHDSELL_KEY_ALIAS`. Keep a private backup of the keystore: if it is lost, updates can no longer install over the app. Without the secrets, builds use a throwaway key and the old app must be uninstalled before each update.

The first account whose email is in `ADMIN_EMAILS` gets the Admin screen under Profile.

## Run the server on your own computer

You need Java 17+ and PostgreSQL.

```
createdb yahdsell
cd server
DATABASE_URL=postgresql://localhost:5432/yahdsell \
JWT_SECRET=any-text-that-is-at-least-32-characters-long \
ADMIN_EMAILS=you@example.com \
./gradlew run
```

Photos are saved in `server/media/` when Supabase isn't set.

Tests need their own empty PostgreSQL database called `yahdsell_test` (user `postgres`), because they wipe it each time. Never point them at a real one. To use another database, set `TEST_DATABASE_URL`, `TEST_DATABASE_USER` and `TEST_DATABASE_PASSWORD`.

```
createdb yahdsell_test
cd server
./gradlew :shared:test test
```

## Housekeeping on the old Firebase project

- Move the Firebase project back to the free **Spark** plan once you no longer need Cloud Storage or Functions.
- The old Google Maps key was in the app's manifest. It has been removed from the app, but it is still in the git history. Restrict it to your app in Google Cloud Console, or delete it.
- Data in the old Firestore database is not copied to the new server.

## How it works

- Sign-in is the server's own (email and password, stored with bcrypt; the app gets a token that lasts 90 days). Changing your password signs out your other devices.
- Who is an admin is decided on the server (`ADMIN_EMAILS` or the `role` column), not by a flag users can change.
- No keys or secrets are in the app. The server reads them from its environment.
- Chats update every few seconds while open. Push notifications, when turned on, cover messages, offers, bids, swaps, follows and reviews.
- The map defaults to Harare when location is off.
