package com.gari.yahdsell2.server

import com.google.auth.oauth2.GoogleCredentials
import com.google.auth.oauth2.ServiceAccountCredentials
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.forms.FormDataContent
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.Parameters
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import jakarta.mail.Message
import jakarta.mail.PasswordAuthentication
import jakarta.mail.Session
import jakarta.mail.Transport
import jakarta.mail.internet.InternetAddress
import jakarta.mail.internet.MimeMessage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.slf4j.LoggerFactory
import java.io.File
import java.util.Properties
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

private val log = LoggerFactory.getLogger("yahdsell.services")

val outboundHttp = HttpClient(CIO) {
    expectSuccess = false
    install(HttpTimeout) {
        requestTimeoutMillis = 60_000
        connectTimeoutMillis = 20_000
    }
}

// ---------------- Media storage ----------------

interface MediaStorage {
    /** Saves the file and returns the public web address it can be read from. */
    suspend fun put(path: String, bytes: ByteArray, contentType: String): String
    val description: String
}

/**
 * Supabase Storage (free plan: 1 GB). Files go into a public bucket, which the
 * server creates on first start if it doesn't exist.
 */
class SupabaseStorage(private val url: String, private val key: String, private val bucket: String) : MediaStorage {
    override val description = "Supabase Storage (bucket \"$bucket\")"

    private fun io.ktor.client.request.HttpRequestBuilder.auth() {
        header("apikey", key)
        // Older "service_role" keys are JWTs and also go in the Authorization header.
        if (key.startsWith("eyJ")) bearerAuth(key)
    }

    suspend fun ensureBucket() {
        val response = outboundHttp.post("$url/storage/v1/bucket") {
            auth()
            contentType(ContentType.Application.Json)
            setBody("""{"id":"$bucket","name":"$bucket","public":true}""")
        }
        if (response.status.isSuccess()) {
            log.info("Created public storage bucket '{}'", bucket)
        } else {
            val text = response.bodyAsText()
            if (!text.contains("already exists", ignoreCase = true) && !text.contains("Duplicate", ignoreCase = true)) {
                log.warn("Could not create storage bucket '{}': {} {}", bucket, response.status, text.take(300))
            }
        }
    }

    override suspend fun put(path: String, bytes: ByteArray, contentType: String): String {
        suspend fun send() = outboundHttp.post("$url/storage/v1/object/$bucket/$path") {
            auth()
            header("x-upsert", "false")
            header("cache-control", "max-age=31536000")
            setBody(io.ktor.http.content.ByteArrayContent(bytes, ContentType.parse(contentType)))
        }
        var response = send()
        if (!response.status.isSuccess()) {
            val text = response.bodyAsText()
            // The bucket may have been deleted, or creating it at start-up failed: make it and try once more.
            if (text.contains("Bucket not found", ignoreCase = true) || text.contains("NoSuchBucket")) {
                log.warn("Storage bucket '{}' is missing; creating it.", bucket)
                ensureBucket()
                response = send()
            }
        }
        if (!response.status.isSuccess()) {
            log.error("Upload to Supabase failed: {} {}", response.status, response.bodyAsText().take(300))
            throw ApiError(io.ktor.http.HttpStatusCode.BadGateway, "The file couldn't be saved. Please try again.")
        }
        return "$url/storage/v1/object/public/$bucket/$path"
    }
}

/** Saves files on the server's own disk. Good for testing or a server you run yourself. */
class LocalStorage(private val dir: File, private val publicBaseUrl: String) : MediaStorage {
    override val description = "local folder ${dir.absolutePath}"

    override suspend fun put(path: String, bytes: ByteArray, contentType: String): String = withContext(Dispatchers.IO) {
        val file = File(dir, path)
        file.parentFile.mkdirs()
        file.writeBytes(bytes)
        "$publicBaseUrl/media/$path"
    }

    fun file(path: String): File? {
        val f = File(dir, path).canonicalFile
        return if (f.path.startsWith(dir.canonicalPath) && f.isFile) f else null
    }
}

// ---------------- Push notifications (Firebase Cloud Messaging, free) ----------------

class PushSender(serviceAccountJson: String?) {
    private val credentials: GoogleCredentials?
    private val projectId: String?

    init {
        var creds: GoogleCredentials? = null
        var project: String? = null
        if (!serviceAccountJson.isNullOrBlank()) {
            runCatching {
                val sa = ServiceAccountCredentials.fromStream(serviceAccountJson.byteInputStream())
                project = sa.projectId
                creds = sa.createScoped(listOf("https://www.googleapis.com/auth/firebase.messaging"))
            }.onFailure { log.error("FCM_SERVICE_ACCOUNT_JSON could not be read; push notifications are off.", it) }
        }
        credentials = creds
        projectId = project
    }

    val enabled get() = credentials != null && projectId != null

    /** Returns false when the token is no longer valid and should be deleted. */
    suspend fun send(token: String, title: String, body: String, data: Map<String, String>): Boolean {
        val creds = credentials ?: return true
        val accessToken = withContext(Dispatchers.IO) {
            creds.refreshIfExpired()
            creds.accessToken.tokenValue
        }
        val message = buildJsonObject {
            putJsonObject("message") {
                put("token", token)
                putJsonObject("notification") {
                    put("title", title)
                    put("body", body)
                }
                putJsonObject("data") { data.forEach { (k, v) -> put(k, v) } }
                putJsonObject("android") {
                    put("priority", "high")
                    putJsonObject("notification") { put("channel_id", "yahdsell_notifications") }
                }
            }
        }
        val response = outboundHttp.post("https://fcm.googleapis.com/v1/projects/$projectId/messages:send") {
            bearerAuth(accessToken)
            contentType(ContentType.Application.Json)
            setBody(message.toString())
        }
        if (response.status.isSuccess()) return true
        val text = response.bodyAsText()
        if (response.status.value == 404 || text.contains("UNREGISTERED") || text.contains("INVALID_ARGUMENT")) return false
        log.warn("Push failed: {} {}", response.status, text.take(300))
        return true
    }
}

// ---------------- Email (password reset codes) ----------------

class Mailer(private val config: ServerConfig) {
    val enabled get() = config.emailEnabled

    suspend fun send(to: String, subject: String, text: String) = withContext(Dispatchers.IO) {
        if (!enabled) return@withContext
        val props = Properties().apply {
            put("mail.smtp.host", config.smtpHost)
            put("mail.smtp.port", config.smtpPort.toString())
            put("mail.smtp.auth", (config.smtpUser != null).toString())
            if (config.smtpPort == 465) put("mail.smtp.ssl.enable", "true") else put("mail.smtp.starttls.enable", "true")
            put("mail.smtp.connectiontimeout", "15000")
            put("mail.smtp.timeout", "15000")
        }
        val session = if (config.smtpUser != null) {
            Session.getInstance(props, object : jakarta.mail.Authenticator() {
                override fun getPasswordAuthentication() = PasswordAuthentication(config.smtpUser, config.smtpPassword ?: "")
            })
        } else Session.getInstance(props)
        val msg = MimeMessage(session).apply {
            setFrom(InternetAddress(config.smtpFrom))
            setRecipients(Message.RecipientType.TO, InternetAddress.parse(to))
            setSubject(subject)
            setText(text)
        }
        Transport.send(msg)
    }
}

// ---------------- Payments (Stripe Checkout, optional) ----------------

class StripeClient(private val secretKey: String?, private val webhookSecret: String?) {
    val enabled get() = !secretKey.isNullOrBlank()

    data class Session(val id: String, val url: String)

    suspend fun createCheckoutSession(
        amountCents: Long,
        currency: String,
        productName: String,
        paymentId: String,
        successUrl: String,
        cancelUrl: String
    ): Session {
        val key = secretKey ?: throw ApiError(io.ktor.http.HttpStatusCode.ServiceUnavailable, "Payments are not set up yet.")
        val response = outboundHttp.post("https://api.stripe.com/v1/checkout/sessions") {
            bearerAuth(key)
            setBody(FormDataContent(Parameters.build {
                append("mode", "payment")
                append("line_items[0][quantity]", "1")
                append("line_items[0][price_data][currency]", currency.lowercase())
                append("line_items[0][price_data][unit_amount]", amountCents.toString())
                append("line_items[0][price_data][product_data][name]", productName.take(200))
                append("client_reference_id", paymentId)
                append("metadata[payment_id]", paymentId)
                append("success_url", successUrl)
                append("cancel_url", cancelUrl)
            }))
        }
        val text = response.bodyAsText()
        if (!response.status.isSuccess()) {
            log.error("Stripe checkout failed: {} {}", response.status, text.take(500))
            throw ApiError(io.ktor.http.HttpStatusCode.BadGateway, "The payment page couldn't be opened. Please try again.")
        }
        val json = Json.parseToJsonElement(text).jsonObject
        return Session(json["id"]!!.jsonPrimitive.content, json["url"]!!.jsonPrimitive.content)
    }

    /** True when Stripe says the checkout session is paid. */
    suspend fun isSessionPaid(sessionId: String): Boolean {
        val key = secretKey ?: return false
        val response = outboundHttp.get("https://api.stripe.com/v1/checkout/sessions/$sessionId") { bearerAuth(key) }
        if (!response.status.isSuccess()) return false
        val json = Json.parseToJsonElement(response.bodyAsText()).jsonObject
        return json["payment_status"]?.jsonPrimitive?.content == "paid"
    }

    /**
     * Checks the Stripe-Signature header of a webhook call and returns the event,
     * or null when the signature is wrong or too old.
     */
    fun verifyWebhook(payload: String, signatureHeader: String?): JsonObject? {
        val secret = webhookSecret ?: return null
        val parts = signatureHeader?.split(',')?.mapNotNull {
            val kv = it.split('=', limit = 2); if (kv.size == 2) kv[0].trim() to kv[1].trim() else null
        } ?: return null
        val timestamp = parts.firstOrNull { it.first == "t" }?.second?.toLongOrNull() ?: return null
        if (kotlin.math.abs(System.currentTimeMillis() / 1000 - timestamp) > 300) return null
        val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(secret.toByteArray(), "HmacSHA256")) }
        val expected = mac.doFinal("$timestamp.$payload".toByteArray()).joinToString("") { "%02x".format(it) }
        val ok = parts.any { it.first == "v1" && java.security.MessageDigest.isEqual(it.second.toByteArray(), expected.toByteArray()) }
        return if (ok) runCatching { Json.parseToJsonElement(payload).jsonObject }.getOrNull() else null
    }
}
