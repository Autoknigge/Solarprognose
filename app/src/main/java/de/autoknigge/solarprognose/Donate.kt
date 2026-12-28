package de.autoknigge.solarprognose

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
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
    val names = listOf("Espresso", "Cappuccino", "Latte Macchiato")
    androidx.compose.foundation.layout.Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Color(0xFF062B1A)).padding(bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        androidx.compose.foundation.Image(
            painter = painterResource(R.drawable.kaffeekasse_kopf), contentDescription = "Kaffeekasse",
            modifier = Modifier.fillMaxWidth(), contentScale = androidx.compose.ui.layout.ContentScale.FillWidth
        )
        Text(
            "Diese App bleibt für alle kostenlos. Damit das auch so bleibt und ich nicht einschlafe, kannst du mir einen Kaffee ausgeben. Du schaltest damit zwar keine neuen Funktionen frei, aber dafür meinen ewigen Dank.",
            fontSize = 12.5.sp, color = Color(0xFFE9DDB8), lineHeight = 17.sp, modifier = Modifier.padding(horizontal = 14.dp)
        )
        // Dezent: drei schmale Kacheln nebeneinander, dunkelgrün mit Goldrand
        androidx.compose.foundation.layout.Row(
            Modifier.padding(horizontal = 14.dp).fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            list.forEachIndexed { i, pd ->
                val name = names.getOrElse(i) { "Spende" }
                val price = pd.oneTimePurchaseOfferDetails?.formattedPrice ?: ""
                val src = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
                val pressed by src.collectIsPressedAsState()
                val lift = if (pressed) 1.dp else 3.dp   // Höhe der 3D-Kante
                Box(Modifier.weight(1f).height(48.dp)) {
                    Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(44.dp)
                        .clip(RoundedCornerShape(11.dp)).background(Color(0xFF3A2A08)))
                    Box(
                        Modifier.align(Alignment.TopCenter).offset(y = 3.dp - lift).fillMaxWidth().height(44.dp)
                            .clip(RoundedCornerShape(11.dp))
                            .background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color(0xFF2F6A50), Color(0xFF1D4A33), Color(0xFF10301F))))
                            .border(1.5.dp, androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color(0xFFE6C464), Color(0xFF8A6418))), RoundedCornerShape(11.dp))
                            .clickable(interactionSource = src, indication = null) { Donate.activityOf(ctx)?.let { Donate.buy(it, pd) } },
                        contentAlignment = Alignment.Center
                    ) {
                        androidx.compose.foundation.layout.Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(name, color = Color(0xFFE9DDB8), fontSize = 11.sp, lineHeight = 14.sp, maxLines = 1)
                            Text(price, color = Color(0xFFF0C95A), fontSize = 13.sp, lineHeight = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}
