package de.autoknigge.solarprognose

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.ConsumeParams
import com.android.billingclient.api.PendingPurchasesParams
import com.android.billingclient.api.ProductDetails
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.PurchasesUpdatedListener
import com.android.billingclient.api.QueryProductDetailsParams
import com.android.billingclient.api.QueryPurchasesParams

/**
 * Freiwillige Spende („Kaffeekasse“) über Google Play. Es wird nichts freigeschaltet.
 * Die Beträge legt der Entwickler in der Play Console als einmalige Produkte an (IDs unten).
 * Solange sie dort fehlen, bleibt die Kachel unsichtbar.
 */
object Donate {
    val IDS = listOf("spende_1", "spende_3", "spende_5")
    val items = mutableStateOf<List<ProductDetails>>(emptyList())
    private var client: BillingClient? = null

    private val listener = PurchasesUpdatedListener { res, purchases ->
        if (res.responseCode == BillingClient.BillingResponseCode.OK && purchases != null) {
            purchases.forEach { handle(it, true) }
        }
    }

    fun start(ctx: Context) {
        if (client != null) return
        val app = ctx.applicationContext
        val c = BillingClient.newBuilder(app)
            .setListener(listener)
            .enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().build())
            .build()
        client = c
        c.startConnection(object : BillingClientStateListener {
            override fun onBillingSetupFinished(r: BillingResult) {
                if (r.responseCode != BillingClient.BillingResponseCode.OK) { client = null; return }
                loadProducts(c)
                // Nicht abgeschlossene Käufe (z. B. App wurde beim Bezahlen beendet) nachträglich abschließen
                c.queryPurchasesAsync(QueryPurchasesParams.newBuilder().setProductType(BillingClient.ProductType.INAPP).build()) { rr, list ->
                    if (rr.responseCode == BillingClient.BillingResponseCode.OK) list.forEach { handle(it, false) }
                }
            }
            override fun onBillingServiceDisconnected() { client = null }
        })
    }

    private fun loadProducts(c: BillingClient) {
        val params = QueryProductDetailsParams.newBuilder().setProductList(
            IDS.map { QueryProductDetailsParams.Product.newBuilder().setProductId(it).setProductType(BillingClient.ProductType.INAPP).build() }
        ).build()
        c.queryProductDetailsAsync(params) { r, res ->
            if (r.responseCode == BillingClient.BillingResponseCode.OK) {
                items.value = res.productDetailsList.sortedBy { it.oneTimePurchaseOfferDetails?.priceAmountMicros ?: 0L }
            }
        }
    }

    /** Spende abschließen: das Produkt wird verbraucht, damit man später erneut spenden kann. */
    private fun handle(p: Purchase, thank: Boolean) {
        if (p.purchaseState != Purchase.PurchaseState.PURCHASED) return
        client?.consumeAsync(ConsumeParams.newBuilder().setPurchaseToken(p.purchaseToken).build()) { r, _ ->
            if (thank && r.responseCode == BillingClient.BillingResponseCode.OK) {
                appToast?.invoke()
            }
        }
    }

    private var appToast: (() -> Unit)? = null

    fun buy(activity: Activity, pd: ProductDetails) {
        appToast = { Toast.makeText(activity.applicationContext, "Danke für den Kaffee!", Toast.LENGTH_LONG).show() }
        val flow = BillingFlowParams.newBuilder().setProductDetailsParamsList(
            listOf(BillingFlowParams.ProductDetailsParams.newBuilder().setProductDetails(pd).build())
        ).build()
        client?.launchBillingFlow(activity, flow)
    }

    fun activityOf(ctx: Context): Activity? {
        var c = ctx
        while (c is ContextWrapper) {
            if (c is Activity) return c
            c = c.baseContext
        }
        return null
    }
}

/** Kachel „Spende für die Kaffeekasse“, erscheint erst, wenn die Spendenbeträge in Google Play vorhanden sind. */
@Composable
fun DonateCard() {
    val ctx = LocalContext.current
    LaunchedEffect(Unit) { Donate.start(ctx) }
    val list = Donate.items.value
    if (list.isEmpty()) return
    SectionCard(title = "Spende für die Kaffeekasse", bg = TileTomorrow, borderColor = Color(0xFFE8A060), mutedColor = WarmMuted) {
        Text(
            "Die App ist kostenlos und ohne Werbung. Wenn sie dir gefällt, kannst du mir freiwillig einen Kaffee spendieren. Du bekommst dafür nichts freigeschaltet.",
            fontSize = 12.5.sp, color = Ink, lineHeight = 17.sp
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            list.forEach { pd ->
                CoffeeCupButton(pd.oneTimePurchaseOfferDetails?.formattedPrice ?: "Spenden") {
                    Donate.activityOf(ctx)?.let { Donate.buy(it, pd) }
                }
            }
        }
    }
}

/** Spendenknopf in Form einer Kaffeetasse (Henkel, Untertasse, Dampf); der Preis steht in der Tasse. */
@Composable
fun CoffeeCupButton(price: String, onClick: () -> Unit) {
    Box(Modifier.size(width = 104.dp, height = 92.dp).clickable(onClick = onClick)) {
        Canvas(Modifier.size(width = 104.dp, height = 92.dp)) {
            val u = size.width / 104f   // 1 Einheit = 1 dp der Vorlage
            fun o(x: Float, y: Float) = Offset(x * u, y * u)
            val cream = Color(0xFFF4E8D2); val shade = Color(0xFFD9C49F)
            val orange = Color(0xFFE8A060); val coffee = Color(0xFF6B3E1E)
            // Dampf
            for (x0 in listOf(30f, 44f, 58f)) {
                val p = Path().apply {
                    moveTo(x0 * u, 22 * u)
                    cubicTo((x0 - 7) * u, 17 * u, (x0 + 7) * u, 11 * u, x0 * u, 3 * u)
                }
                drawPath(p, orange, style = Stroke(width = 2.6f * u, cap = StrokeCap.Round))
            }
            // Untertasse
            drawOval(Color(0xFFB86E2E), topLeft = o(6f, 78f), size = Size(86 * u, 12 * u))
            drawOval(orange, topLeft = o(6f, 76f), size = Size(86 * u, 12 * u))
            // Henkel
            drawOval(cream, topLeft = o(66f + 3f, 32f + 3f), size = Size(22 * u, 26 * u), style = Stroke(width = 6f * u))
            // Körper
            val body = Path().apply {
                moveTo(10 * u, 26 * u); lineTo(76 * u, 26 * u)
                cubicTo(76 * u, 50 * u, 70 * u, 74 * u, 43 * u, 76 * u)
                cubicTo(16 * u, 74 * u, 10 * u, 50 * u, 10 * u, 26 * u)
                close()
            }
            drawPath(body, cream)
            val sh = Path().apply {
                moveTo(66 * u, 28 * u); lineTo(76 * u, 26 * u)
                cubicTo(76 * u, 50 * u, 70 * u, 74 * u, 43 * u, 76 * u)
                cubicTo(56 * u, 74 * u, 63 * u, 56 * u, 66 * u, 28 * u)
                close()
            }
            drawPath(sh, shade)
            // Kaffee
            drawOval(cream, topLeft = o(10f, 21f), size = Size(66 * u, 10 * u))
            drawOval(coffee, topLeft = o(13f, 22.2f), size = Size(60 * u, 7.6f * u))
        }
        Text(price, color = Color(0xFF3B2410), fontSize = 14.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.align(Alignment.TopStart).padding(start = 10.dp, top = 38.dp).width(66.dp),
            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}
