package com.gari.yahdsell2.server

import com.gari.yahdsell2.shared.api.ApiJson
import com.gari.yahdsell2.shared.model.ErrorResponse
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationStopping
import io.ktor.server.application.install
import io.ktor.server.auth.Authentication
import io.ktor.server.auth.jwt.jwt
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.plugins.BadRequestException
import io.ktor.server.plugins.calllogging.CallLogging
import io.ktor.server.plugins.compression.Compression
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.plugins.defaultheaders.DefaultHeaders
import io.ktor.server.plugins.forwardedheaders.XForwardedHeaders
import io.ktor.server.plugins.origin
import io.ktor.server.plugins.ratelimit.RateLimit
import io.ktor.server.plugins.ratelimit.RateLimitName
import io.ktor.server.plugins.statuspages.StatusPages
import io.ktor.server.request.path
import io.ktor.server.response.respond
import io.ktor.server.routing.routing
import org.slf4j.LoggerFactory
import org.slf4j.event.Level
import kotlin.time.Duration.Companion.minutes

val AUTH_LIMIT = RateLimitName("auth")

fun main() {
    val config = ServerConfig.fromEnv()
    val app = App.create(config)
    embeddedServer(Netty, port = config.port, host = "0.0.0.0") { module(app) }.start(wait = true)
}

fun Application.module(app: App) {
    val log = LoggerFactory.getLogger("yahdsell")

    install(DefaultHeaders) { header("X-Content-Type-Options", "nosniff") }
    install(XForwardedHeaders)
    install(Compression)
    install(CallLogging) {
        level = Level.INFO
        filter { it.request.path() != "/health" }
    }
    install(ContentNegotiation) { json(ApiJson) }
    install(StatusPages) {
        exception<ApiError> { call, e -> call.respond(e.status, ErrorResponse(e.message)) }
        exception<BadRequestException> { call, _ ->
            call.respond(HttpStatusCode.BadRequest, ErrorResponse("The app sent something the server didn't understand. Please update the app."))
        }
        exception<Throwable> { call, e ->
            log.error("Unhandled error on ${call.request.path()}", e)
            call.respond(HttpStatusCode.InternalServerError, ErrorResponse("Something went wrong on our side. Please try again."))
        }
        status(HttpStatusCode.Unauthorized) { call, _ ->
            call.respond(HttpStatusCode.Unauthorized, ErrorResponse("Please sign in again."))
        }
    }
    install(RateLimit) {
        register(AUTH_LIMIT) {
            rateLimiter(limit = 10, refillPeriod = 1.minutes)
            requestKey { it.request.origin.remoteAddress }
        }
    }
    install(Authentication) {
        jwt("jwt") {
            verifier(app.tokens.verifier)
            validate { credential ->
                val userId = credential.payload.subject ?: return@validate null
                val version = credential.payload.getClaim("ver").asInt() ?: return@validate null
                app.db.read { c ->
                    c.one("SELECT id, email, display_name, role, token_version FROM users WHERE id = ? AND deleted_at IS NULL", listOf(userId)) { rs ->
                        if (rs.getInt("token_version") != version) null
                        else AuthUser(rs.str("id"), rs.str("email"), rs.str("display_name"), app.isAdmin(rs.str("role"), rs.str("email")))
                    }
                }
            }
            challenge { _, _ -> unauthorized() }
        }
    }

    routing {
        systemRoutes(app)
        authRoutes(app)
        userRoutes(app)
        productRoutes(app)
        tradeRoutes(app)
        chatRoutes(app)
        notificationRoutes(app)
        paymentRoutes(app)
        adminRoutes(app)
    }

    val jobs = if (app.config.runJobs) Jobs(app).also { it.start() } else null
    monitor.subscribe(ApplicationStopping) {
        jobs?.stop()
        app.db.close()
    }
}
