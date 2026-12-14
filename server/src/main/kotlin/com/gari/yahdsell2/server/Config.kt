package com.gari.yahdsell2.server

/**
 * Everything the server needs comes from environment variables, so no secret
 * is ever written into the code or the app. Only DATABASE_URL and JWT_SECRET
 * are required; every other service is optional and switches itself off when
 * its variables are missing.
 */
data class ServerConfig(
    val port: Int,
    val publicBaseUrl: String,
    val databaseUrl: String,
    val databaseUser: String?,
    val databasePassword: String?,
    val jwtSecret: String,
    val adminEmails: Set<String>,
    val currency: String,
    val listingDays: Int,
    // Media storage
    val supabaseUrl: String?,
    val supabaseKey: String?,
    val supabaseBucket: String,
    val mediaDir: String,
    // Push notifications (Firebase Cloud Messaging, free)
    val fcmServiceAccountJson: String?,
    // Payments (Stripe Checkout, optional)
    val stripeSecretKey: String?,
    val stripeWebhookSecret: String?,
    // Email for password reset codes (any SMTP server, e.g. Gmail with an app password)
    val smtpHost: String?,
    val smtpPort: Int,
    val smtpUser: String?,
    val smtpPassword: String?,
    val smtpFrom: String?,
    val runJobs: Boolean
) {
    val paymentsEnabled get() = !stripeSecretKey.isNullOrBlank()
    val pushEnabled get() = !fcmServiceAccountJson.isNullOrBlank()
    val emailEnabled get() = !smtpHost.isNullOrBlank() && !smtpFrom.isNullOrBlank()
    val supabaseStorageEnabled get() = !supabaseUrl.isNullOrBlank() && !supabaseKey.isNullOrBlank()

    companion object {
        fun fromEnv(env: Map<String, String> = System.getenv()): ServerConfig {
            fun opt(name: String) = env[name]?.trim()?.takeIf { it.isNotEmpty() }
            val port = opt("PORT")?.toIntOrNull() ?: 8080
            val jwt = opt("JWT_SECRET") ?: error(
                "JWT_SECRET is missing. Set it to a long random text (at least 32 characters)."
            )
            require(jwt.length >= 32) { "JWT_SECRET must be at least 32 characters long." }
            val (dbUrl, dbUser, dbPassword) = parseDatabaseUrl(
                opt("DATABASE_URL") ?: error("DATABASE_URL is missing."),
                opt("DATABASE_USER"),
                opt("DATABASE_PASSWORD")
            )
            return ServerConfig(
                port = port,
                publicBaseUrl = (opt("PUBLIC_BASE_URL") ?: opt("RENDER_EXTERNAL_URL") ?: "http://localhost:$port").trimEnd('/'),
                databaseUrl = dbUrl,
                databaseUser = dbUser,
                databasePassword = dbPassword,
                jwtSecret = jwt,
                adminEmails = opt("ADMIN_EMAILS")?.split(',')?.map { it.trim().lowercase() }?.filter { it.isNotEmpty() }?.toSet() ?: emptySet(),
                currency = opt("CURRENCY") ?: "USD",
                listingDays = opt("LISTING_DAYS")?.toIntOrNull() ?: 30,
                supabaseUrl = opt("SUPABASE_URL")?.trimEnd('/'),
                supabaseKey = opt("SUPABASE_SERVICE_KEY"),
                supabaseBucket = opt("SUPABASE_BUCKET") ?: "media",
                mediaDir = opt("MEDIA_DIR") ?: "media",
                fcmServiceAccountJson = opt("FCM_SERVICE_ACCOUNT_JSON"),
                stripeSecretKey = opt("STRIPE_SECRET_KEY"),
                stripeWebhookSecret = opt("STRIPE_WEBHOOK_SECRET"),
                smtpHost = opt("SMTP_HOST"),
                smtpPort = opt("SMTP_PORT")?.toIntOrNull() ?: 587,
                smtpUser = opt("SMTP_USER"),
                smtpPassword = opt("SMTP_PASSWORD"),
                smtpFrom = opt("SMTP_FROM"),
                runJobs = opt("RUN_JOBS")?.toBooleanStrictOrNull() ?: true
            )
        }

        /**
         * Accepts either a JDBC address (jdbc:postgresql://host:5432/db) or the
         * postgresql://user:password@host:5432/db form that Supabase, Neon and Render show.
         */
        fun parseDatabaseUrl(raw: String, user: String?, password: String?): Triple<String, String?, String?> {
            if (raw.startsWith("jdbc:")) return Triple(raw, user, password)
            val uri = java.net.URI(raw.replaceFirst("postgres://", "postgresql://"))
            val userInfo = uri.rawUserInfo?.split(':', limit = 2)
            val u = userInfo?.getOrNull(0)?.let { java.net.URLDecoder.decode(it, "UTF-8") } ?: user
            val p = userInfo?.getOrNull(1)?.let { java.net.URLDecoder.decode(it, "UTF-8") } ?: password
            val port = if (uri.port > 0) ":${uri.port}" else ""
            var query = uri.rawQuery ?: ""
            if (!query.contains("sslmode") && uri.host !in setOf("localhost", "127.0.0.1")) {
                query = if (query.isEmpty()) "sslmode=require" else "$query&sslmode=require"
            }
            // Supabase's "transaction" pooler (port 6543) can't keep prepared statements.
            if (uri.port == 6543 && !query.contains("prepareThreshold")) {
                query = if (query.isEmpty()) "prepareThreshold=0" else "$query&prepareThreshold=0"
            }
            val jdbc = "jdbc:postgresql://${uri.host}$port${uri.rawPath}" + if (query.isNotEmpty()) "?$query" else ""
            return Triple(jdbc, u, p)
        }
    }
}
