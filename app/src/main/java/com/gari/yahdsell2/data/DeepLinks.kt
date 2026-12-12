package com.gari.yahdsell2.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/** Screens to open from outside the app: tapped notifications and the payment page. */
@Singleton
class DeepLinks @Inject constructor() {
    sealed interface Target {
        data class Chat(val chatId: String) : Target
        data class Product(val productId: String) : Target
        data class User(val userId: String) : Target
        data class Payment(val paymentId: String) : Target
        data object Offers : Target
        data object Swaps : Target
        data object Notifications : Target
    }

    private val _pending = MutableStateFlow<Target?>(null)
    val pending: StateFlow<Target?> = _pending.asStateFlow()

    /** The payment the app is waiting on after sending the user to the payment page. */
    private val _payment = MutableStateFlow<String?>(null)
    val payment: StateFlow<String?> = _payment.asStateFlow()

    fun open(target: Target) {
        if (target is Target.Payment) _payment.value = target.paymentId else _pending.value = target
    }

    fun consume() {
        _pending.value = null
    }

    fun consumePayment() {
        _payment.value = null
    }
}
