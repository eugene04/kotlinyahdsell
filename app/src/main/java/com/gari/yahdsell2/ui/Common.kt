package com.gari.yahdsell2.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.gari.yahdsell2.shared.api.ApiException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import java.text.NumberFormat
import java.util.Currency
import java.util.Locale
import java.util.concurrent.TimeUnit

/** Shared helpers for screens: short messages for the user, and errors turned into plain words. */
abstract class BaseViewModel : ViewModel() {
    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    protected fun say(message: String) {
        _messages.tryEmit(message)
    }

    protected fun launchSafely(
        onError: (String) -> Unit = { say(it) },
        finally: () -> Unit = {},
        block: suspend CoroutineScope.() -> Unit
    ): Job = viewModelScope.launch {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            onError(e.userMessage())
        } finally {
            finally()
        }
    }
}

fun Throwable.userMessage(): String = when (this) {
    is ApiException -> message?.takeIf { it.isNotBlank() } ?: "Something went wrong. Please try again."
    else -> "Something went wrong. Check your connection and try again."
}

object Format {
    fun money(cents: Long, currency: String = "USD"): String {
        val f = NumberFormat.getCurrencyInstance(Locale.US)
        runCatching { f.currency = Currency.getInstance(currency) }
        if (cents % 100 == 0L) f.maximumFractionDigits = 0
        return f.format(cents / 100.0)
    }

    /** "12.50" -> 1250 cents. Returns null for anything that isn't a positive amount. */
    fun parseCents(text: String): Long? {
        val clean = text.replace(",", "").replace("$", "").trim()
        if (clean.isEmpty()) return null
        val value = clean.toBigDecimalOrNull() ?: return null
        if (value.signum() < 0) return null
        return value.movePointRight(2).setScale(0, java.math.RoundingMode.HALF_UP).toLong()
    }

    fun centsToInput(cents: Long?): String = cents?.let {
        if (it % 100 == 0L) (it / 100).toString() else "%.2f".format(Locale.US, it / 100.0)
    } ?: ""

    fun timeAgo(millis: Long, now: Long = System.currentTimeMillis()): String {
        val diff = (now - millis).coerceAtLeast(0)
        val minutes = TimeUnit.MILLISECONDS.toMinutes(diff)
        return when {
            minutes < 1 -> "just now"
            minutes < 60 -> "${minutes}m ago"
            minutes < 60 * 24 -> "${minutes / 60}h ago"
            minutes < 60 * 24 * 7 -> "${minutes / (60 * 24)}d ago"
            else -> java.text.SimpleDateFormat("d MMM yyyy", Locale.getDefault()).format(java.util.Date(millis))
        }
    }

    fun timeLeft(endsAt: Long, now: Long = System.currentTimeMillis()): String {
        val diff = endsAt - now
        if (diff <= 0) return "Ended"
        val minutes = TimeUnit.MILLISECONDS.toMinutes(diff)
        return when {
            minutes < 1 -> "Less than a minute left"
            minutes < 60 -> "${minutes}m left"
            minutes < 60 * 24 -> "${minutes / 60}h ${minutes % 60}m left"
            else -> "${minutes / (60 * 24)}d ${(minutes / 60) % 24}h left"
        }
    }

    fun distance(km: Double?): String? = km?.let { if (it < 1) "${(it * 1000).toInt()} m away" else "%.1f km away".format(Locale.US, it) }

    fun clock(millis: Long): String = java.text.SimpleDateFormat("HH:mm", Locale.getDefault()).format(java.util.Date(millis))
}
