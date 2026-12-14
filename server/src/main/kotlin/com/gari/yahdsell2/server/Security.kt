package com.gari.yahdsell2.server

import com.auth0.jwt.JWT
import com.auth0.jwt.algorithms.Algorithm
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.auth.principal
import org.mindrot.jbcrypt.BCrypt
import java.security.SecureRandom
import java.util.Date

/** An error the app should show to the user. */
class ApiError(val status: HttpStatusCode, override val message: String) : RuntimeException(message)

fun badRequest(message: String): Nothing = throw ApiError(HttpStatusCode.BadRequest, message)
fun notFound(message: String = "Not found."): Nothing = throw ApiError(HttpStatusCode.NotFound, message)
fun forbidden(message: String = "You can't do that."): Nothing = throw ApiError(HttpStatusCode.Forbidden, message)
fun conflict(message: String): Nothing = throw ApiError(HttpStatusCode.Conflict, message)
fun unauthorized(message: String = "Please sign in again."): Nothing = throw ApiError(HttpStatusCode.Unauthorized, message)

/** The signed-in user for a request. Admin status comes from the database, never from the app. */
data class AuthUser(
    val id: String,
    val email: String,
    val displayName: String,
    val isAdmin: Boolean
)

fun ApplicationCall.user(): AuthUser = principal<AuthUser>() ?: unauthorized()
fun ApplicationCall.userOrNull(): AuthUser? = principal<AuthUser>()

class Tokens(secret: String) {
    private val algorithm = Algorithm.HMAC256(secret)
    val verifier = JWT.require(algorithm).withIssuer(ISSUER).build()

    fun create(userId: String, tokenVersion: Int): String =
        JWT.create()
            .withIssuer(ISSUER)
            .withSubject(userId)
            .withClaim("ver", tokenVersion)
            .withIssuedAt(Date())
            .withExpiresAt(Date(System.currentTimeMillis() + VALID_FOR_MS))
            .sign(algorithm)

    companion object {
        const val ISSUER = "yahdsell"
        private const val VALID_FOR_MS = 90L * 24 * 60 * 60 * 1000
    }
}

object Passwords {
    fun hash(password: String): String = BCrypt.hashpw(password, BCrypt.gensalt(11))
    fun matches(password: String, hash: String): Boolean = runCatching { BCrypt.checkpw(password, hash) }.getOrDefault(false)

    private val random = SecureRandom()
    fun resetCode(): String = (100000 + random.nextInt(900000)).toString()
}

object Validate {
    private val emailRegex = Regex("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")

    fun email(email: String): String {
        val e = email.trim()
        if (e.length > 200 || !emailRegex.matches(e)) badRequest("Please enter a valid email address.")
        return e
    }

    fun password(password: String) {
        if (password.length < 8) badRequest("Use a password of at least 8 characters.")
        if (password.length > 200) badRequest("That password is too long.")
    }

    fun displayName(name: String): String {
        val n = name.trim()
        if (n.length < 2) badRequest("Please enter your name (at least 2 characters).")
        if (n.length > 60) badRequest("Names can be up to 60 characters.")
        return n
    }

    fun text(value: String, field: String, max: Int, required: Boolean = false): String {
        val v = value.trim()
        if (required && v.isEmpty()) badRequest("$field is required.")
        if (v.length > max) badRequest("$field can be up to $max characters.")
        return v
    }

    fun url(value: String?, field: String = "Link"): String? {
        val v = value?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (v.length > 1000 || !(v.startsWith("https://") || v.startsWith("http://"))) badRequest("$field is not a valid web address.")
        return v
    }

    fun location(lat: Double, lng: Double) {
        if (lat !in -90.0..90.0 || lng !in -180.0..180.0 || (lat == 0.0 && lng == 0.0)) {
            badRequest("Please choose a valid location for the item.")
        }
    }
}
