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
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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

/** Spendenknopf in Form einer Kaffeetasse (mit Henkel, Untertasse und Dampf); der Preis steht in der Tasse. */
@Composable
fun CoffeeCupButton(price: String, onClick: () -> Unit) {
    Box(Modifier.size(width = 104.dp, height = 92.dp).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(width = 104.dp, height = 92.dp)) {
            val w = size.width; val h = size.height
            val cream = Color(0xFFF4E8D2); val brown = Color(0xFF3B2410); val coffee = Color(0xFF6B3E1E)
            // Dampf
            for (i in 0..2) {
                val x = w * (0.22f + 0.15f * i)
                val p = Path().apply {
                    moveTo(x, h * 0.20f)
                    cubicTo(x - 6f, h * 0.14f, x + 6f, h * 0.08f, x, h * 0.01f)
                }
                drawPath(p, Color(0xFFE8A060), style = Stroke(width = 3f, cap = StrokeCap.Round))
            }
            // Henkel
            drawArc(cream, -90f, 180f, false, topLeft = Offset(w * 0.66f, h * 0.30f), size = Size(w * 0.26f, h * 0.36f), style = Stroke(width = 9f))
            // Tassenkörper
            val body = Path().apply {
                moveTo(w * 0.10f, h * 0.26f)
                lineTo(w * 0.76f, h * 0.26f)
                lineTo(w * 0.70f, h * 0.62f)
                quadraticBezierTo(w * 0.68f, h * 0.80f, w * 0.43f, h * 0.80f)
                quadraticBezierTo(w * 0.18f, h * 0.80f, w * 0.16f, h * 0.62f)
                close()
            }
            drawPath(body, cream)
            // Kaffeeoberfläche
            drawOval(coffee, topLeft = Offset(w * 0.10f, h * 0.22f), size = Size(w * 0.66f, h * 0.09f))
            // Untertasse
            drawOval(Color(0xFFE8A060), topLeft = Offset(w * 0.04f, h * 0.80f), size = Size(w * 0.78f, h * 0.12f))
        }
        Text(price, color = brown, fontSize = 15.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(end = 18.dp, top = 12.dp))
    }
}
