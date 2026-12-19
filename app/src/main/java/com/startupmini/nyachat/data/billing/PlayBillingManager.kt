package com.startupmini.nyachat.data.billing

import android.app.Activity
import android.content.Context
import com.android.billingclient.api.AcknowledgePurchaseParams
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.PendingPurchasesParams
import com.android.billingclient.api.ProductDetails
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.PurchasesUpdatedListener
import com.android.billingclient.api.QueryProductDetailsParams
import com.android.billingclient.api.QueryPurchasesParams
import com.google.firebase.functions.FirebaseFunctionsException
import com.startupmini.nyachat.BuildConfig
import kotlinx.coroutines.tasks.await

/** Penawaran langganan Pro yang siap diluncurkan ke Google Play Billing. */
data class ProOffer(
    val productId: String,
    val offerToken: String,
    val formattedPrice: String,
    val title: String
)

sealed interface ProVerifyResult {
    data class Success(val expiresAt: Long) : ProVerifyResult
    data class Error(val message: String) : ProVerifyResult
}

/** FASE BILLING: helper murni + verifikasi server-side pembelian Play. */
object PlayBillingManager {

    fun productId(): String = BuildConfig.PLAY_PRO_PRODUCT_ID

    /** Ambil penawaran pertama (base plan) dari ProductDetails langganan. */
    fun offerFrom(details: ProductDetails): ProOffer? {
        val offer = details.subscriptionOfferDetails?.firstOrNull() ?: return null
        val price = offer.pricingPhases.pricingPhaseList.firstOrNull()?.formattedPrice.orEmpty()
        return ProOffer(
            productId = details.productId,
            offerToken = offer.offerToken,
            formattedPrice = price,
            title = details.title.ifBlank { details.name }
        )
    }

    /**
     * Verifikasi purchase token ke Cloud Function `verifyPlayPurchase`. Server
     * memverifikasi ke Google Play Developer API, menulis entitlement, lalu
     * klien mengaktifkan plan workspace lewat `setWorkspacePlan`.
     */
    suspend fun verifyPurchase(purchaseToken: String): ProVerifyResult = try {
        val res = com.google.firebase.functions.FirebaseFunctions.getInstance()
            .getHttpsCallable("verifyPlayPurchase")
            .call(mapOf("productId" to productId(), "purchaseToken" to purchaseToken))
            .await()
        val data = res.data as? Map<*, *>
        val expiresAt = (data?.get("expiresAt") as? Number)?.toLong() ?: 0L
        if (data?.get("ok") == true) {
            ProVerifyResult.Success(expiresAt)
        } else {
            ProVerifyResult.Error("Verifikasi pembelian gagal.")
        }
    } catch (e: Exception) {
        val message = when ((e as? FirebaseFunctionsException)?.code) {
            FirebaseFunctionsException.Code.UNAVAILABLE ->
                "Tidak dapat terhubung ke server. Periksa koneksi lalu coba lagi."
            FirebaseFunctionsException.Code.FAILED_PRECONDITION ->
                "Pembelian belum dapat diverifikasi. Pastikan langganan aktif di Google Play."
            else -> "Verifikasi pembelian gagal."
        }
        ProVerifyResult.Error(message)
    }
}

/**
 * Pembungkus siklus hidup BillingClient: koneksi, query produk langganan,
 * peluncuran billing flow, pemulihan pembelian yang sudah dimiliki, dan ACK.
 * Callback dipanggil di main thread sesuai kontrak Play Billing.
 */
class PlayBillingController(
    context: Context,
    private val onPurchase: (Purchase) -> Unit,
    private val onError: (String) -> Unit,
    private val onCanceled: () -> Unit = {}
) : PurchasesUpdatedListener {

    private val appContext = context.applicationContext
    private var client: BillingClient? = null
    private var lastProductDetails: ProductDetails? = null
    private var connected = false

    fun connect(onReady: () -> Unit) {
        if (connected && client?.isReady == true) {
            onReady()
            return
        }
        val built = BillingClient.newBuilder(appContext)
            .setListener(this)
            .enablePendingPurchases(
                PendingPurchasesParams.newBuilder().enableOneTimeProducts().build()
            )
            .build()
        client = built
        built.startConnection(object : BillingClientStateListener {
            override fun onBillingSetupFinished(result: BillingResult) {
                if (result.responseCode == BillingClient.BillingResponseCode.OK) {
                    connected = true
                    onReady()
                } else {
                    connected = false
                    onError(messageFor(result))
                }
            }

            override fun onBillingServiceDisconnected() {
                connected = false
            }
        })
    }

    fun queryProOffer(onOffer: (ProOffer?) -> Unit) {
        val c = client
        if (c == null) {
            onOffer(null)
            return
        }
        val product = QueryProductDetailsParams.Product.newBuilder()
            .setProductId(PlayBillingManager.productId())
            .setProductType(BillingClient.ProductType.SUBS)
            .build()
        val params = QueryProductDetailsParams.newBuilder()
            .setProductList(listOf(product))
            .build()
        c.queryProductDetailsAsync(params) { result, queryResult ->
            if (result.responseCode != BillingClient.BillingResponseCode.OK) {
                onError(messageFor(result))
                onOffer(null)
                return@queryProductDetailsAsync
            }
            val details = queryResult.productDetailsList
                .firstOrNull { it.productId == PlayBillingManager.productId() }
            lastProductDetails = details
            val offer = details?.let { PlayBillingManager.offerFrom(it) }
            if (offer == null) {
                onError("Produk langganan Pro belum tersedia di Google Play.")
                onOffer(null)
            } else {
                onOffer(offer)
            }
        }
    }

    fun launchPurchase(activity: Activity, offer: ProOffer) {
        val c = client
        val details = lastProductDetails
        if (c == null || details == null) {
            onError("Google Play Billing belum siap.")
            return
        }
        val productParams = BillingFlowParams.ProductDetailsParams.newBuilder()
            .setProductDetails(details)
            .setOfferToken(offer.offerToken)
            .build()
        val flowParams = BillingFlowParams.newBuilder()
            .setProductDetailsParamsList(listOf(productParams))
            .build()
        val result = c.launchBillingFlow(activity, flowParams)
        if (result.responseCode != BillingClient.BillingResponseCode.OK) {
            onError(messageFor(result))
        }
    }

    /** Pulihkan langganan milik akun Google aktif (mis. setelah reinstall). */
    fun queryOwnedPurchases(onOwned: (List<Purchase>) -> Unit) {
        val c = client
        if (c == null) {
            onOwned(emptyList())
            return
        }
        c.queryPurchasesAsync(
            QueryPurchasesParams.newBuilder()
                .setProductType(BillingClient.ProductType.SUBS)
                .build()
        ) { result, purchases ->
            if (result.responseCode == BillingClient.BillingResponseCode.OK) {
                val productId = PlayBillingManager.productId()
                onOwned(
                    purchases.filter { p ->
                        p.purchaseState == Purchase.PurchaseState.PURCHASED &&
                            (p.products.contains(productId) || p.skus.contains(productId))
                    }
                )
            } else {
                onOwned(emptyList())
            }
        }
    }

    fun acknowledge(purchase: Purchase) {
        val c = client ?: return
        if (purchase.isAcknowledged) return
        c.acknowledgePurchase(
            AcknowledgePurchaseParams.newBuilder()
                .setPurchaseToken(purchase.purchaseToken)
                .build()
        ) { /* hasil ACK tidak memblokir aktivasi; server tetap sumber kebenaran */ }
    }

    override fun onPurchasesUpdated(result: BillingResult, purchases: MutableList<Purchase>?) {
        when (result.responseCode) {
            BillingClient.BillingResponseCode.OK -> {
                val list = purchases.orEmpty()
                val purchased = list.filter { it.purchaseState == Purchase.PurchaseState.PURCHASED }
                if (purchased.isNotEmpty()) {
                    purchased.forEach(onPurchase)
                } else if (list.any { it.purchaseState == Purchase.PurchaseState.PENDING }) {
                    onError("Pembayaran tertunda. Selesaikan pembayaran di Google Play lalu coba lagi.")
                }
            }
            BillingClient.BillingResponseCode.USER_CANCELED -> onCanceled()
            else -> onError(messageFor(result))
        }
    }

    fun destroy() {
        connected = false
        client?.endConnection()
        client = null
        lastProductDetails = null
    }

    private fun messageFor(result: BillingResult): String = when (result.responseCode) {
        BillingClient.BillingResponseCode.BILLING_UNAVAILABLE ->
            "Google Play Billing tidak tersedia di perangkat ini."
        BillingClient.BillingResponseCode.ITEM_UNAVAILABLE ->
            "Produk langganan Pro belum tersedia di Google Play."
        BillingClient.BillingResponseCode.SERVICE_UNAVAILABLE,
        BillingClient.BillingResponseCode.NETWORK_ERROR,
        BillingClient.BillingResponseCode.SERVICE_TIMEOUT ->
            "Tidak dapat terhubung ke Google Play. Periksa koneksi lalu coba lagi."
        else -> "Pembelian gagal (${result.responseCode})."
    }
}
