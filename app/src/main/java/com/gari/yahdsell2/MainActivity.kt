package com.gari.yahdsell2

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.gari.yahdsell2.data.DeepLinks
import com.gari.yahdsell2.ui.YahdSellRoot
import com.gari.yahdsell2.ui.theme.YahdSellTheme
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    @Inject lateinit var deepLinks: DeepLinks

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handle(intent)
        setContent {
            YahdSellTheme {
                YahdSellRoot()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    /** Opens the right screen for a tapped notification or the return from the payment page. */
    private fun handle(intent: Intent?) {
        intent ?: return
        val data = intent.data
        if (data != null && data.scheme == "yahdsell" && data.host == "payment") {
            data.getQueryParameter("payment_id")?.let { deepLinks.open(DeepLinks.Target.Payment(it)) }
            return
        }
        val extras = intent.extras ?: return
        val chatId = extras.getString("chatId")
        val productId = extras.getString("productId")
        val swapId = extras.getString("swapId")
        val userId = extras.getString("userId")
        val type = extras.getString("type")
        when {
            chatId != null -> deepLinks.open(DeepLinks.Target.Chat(chatId))
            type == "offer" && productId == null -> deepLinks.open(DeepLinks.Target.Offers)
            swapId != null -> deepLinks.open(DeepLinks.Target.Swaps)
            productId != null -> deepLinks.open(DeepLinks.Target.Product(productId))
            userId != null -> deepLinks.open(DeepLinks.Target.User(userId))
            type != null -> deepLinks.open(DeepLinks.Target.Notifications)
        }
    }
}
