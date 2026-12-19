package com.startupmini.nyachat.ui.screens

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import com.android.billingclient.api.Purchase
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.startupmini.nyachat.BuildConfig
import com.startupmini.nyachat.Constants
import com.startupmini.nyachat.R
import com.startupmini.nyachat.data.billing.PlayBillingController
import com.startupmini.nyachat.data.billing.PlayBillingManager
import com.startupmini.nyachat.data.billing.ProOffer
import com.startupmini.nyachat.data.billing.ProVerifyResult
import com.startupmini.nyachat.data.remote.MembershipManager
import com.startupmini.nyachat.ui.AppSnackbar
import kotlinx.coroutines.launch

private sealed interface PlayPhase {
    data object Loading : PlayPhase
    data object Ready : PlayPhase
    data object Verifying : PlayPhase
    data class Error(val message: String) : PlayPhase
    data object Success : PlayPhase
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/**
 * FASE BILLING: dialog upgrade Pro.
 * - Flavour play: query produk langganan dari Google Play, luncurkan billing
 *   flow, verifikasi purchase token di Cloud Function, ACK, lalu aktifkan plan
 *   workspace lewat `setWorkspacePlan`.
 * - Flavour github: hanya penjelasan (pembelian hanya via Google Play).
 */
@Composable
fun PlayUpgradeDialog(
    workspaceId: String,
    onDismiss: () -> Unit,
    onActivated: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val strUpgradeContact = stringResource(R.string.ux_upgrade_contact)
    val strSuccess = stringResource(R.string.plan_pro_label) + " aktif"
    val strFailed = stringResource(R.string.plan_upgrade_failed)
    val strUnavailable = stringResource(R.string.plan_billing_unavailable)
    val strLoading = stringResource(R.string.plan_billing_loading)
    val strVerifying = stringResource(R.string.plan_billing_verifying)

    if (!BuildConfig.PLAY_BILLING_ENABLED) {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(stringResource(R.string.plan_upgrade_title)) },
            text = {
                Column {
                    Text(
                        stringResource(
                            R.string.plan_upgrade_body,
                            Constants.Limits.FREE_MAX_MEMBERS,
                            Constants.Limits.PRO_MAX_MEMBERS
                        )
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = strUpgradeContact,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.recovery_dialog_close))
                }
            }
        )
        return
    }

    var phase by remember { mutableStateOf<PlayPhase>(PlayPhase.Loading) }
    var offer by remember { mutableStateOf<ProOffer?>(null) }
    var inFlight by remember { mutableStateOf(false) }
    val controllerHolder = remember { arrayOfNulls<PlayBillingController>(1) }

    fun verify(purchase: Purchase) {
        if (inFlight) return
        inFlight = true
        phase = PlayPhase.Verifying
        scope.launch {
            when (val result = PlayBillingManager.verifyPurchase(purchase.purchaseToken)) {
                is ProVerifyResult.Success -> {
                    // ACK hanya setelah server memverifikasi token.
                    controllerHolder[0]?.acknowledge(purchase)
                    val activated = MembershipManager.setPlan(workspaceId, Constants.Plans.PRO)
                    if (activated) {
                        phase = PlayPhase.Success
                        AppSnackbar.show(strSuccess)
                        onActivated()
                    } else {
                        phase = PlayPhase.Error(strFailed)
                    }
                }
                is ProVerifyResult.Error -> phase = PlayPhase.Error(result.message)
            }
            inFlight = false
        }
    }

    fun startPurchaseFlow() {
        val currentOffer = offer ?: return
        val activity = context.findActivity()
        if (activity == null) {
            phase = PlayPhase.Error(strUnavailable)
            return
        }
        val activeController = controllerHolder[0]
        if (activeController == null) {
            phase = PlayPhase.Error(strUnavailable)
            return
        }
        inFlight = true
        phase = PlayPhase.Verifying
        activeController.launchPurchase(activity, currentOffer)
    }

    val controller = remember {
        PlayBillingController(
            context = context,
            onPurchase = { purchase ->
                if (purchase.purchaseState == Purchase.PurchaseState.PURCHASED) {
                    inFlight = false
                    verify(purchase)
                }
            },
            onError = { message ->
                inFlight = false
                if (message.isNotBlank()) phase = PlayPhase.Error(message)
            },
            onCanceled = {
                inFlight = false
                if (phase is PlayPhase.Verifying) {
                    phase = if (offer != null) PlayPhase.Ready else PlayPhase.Error(strUnavailable)
                }
            }
        )
    }
    controllerHolder[0] = controller

    DisposableEffect(Unit) {
        controller.connect {
            controller.queryProOffer { queried ->
                if (queried != null) {
                    offer = queried
                    if (phase is PlayPhase.Loading) phase = PlayPhase.Ready
                } else if (phase is PlayPhase.Loading) {
                    phase = PlayPhase.Error(strUnavailable)
                }
            }
            controller.queryOwnedPurchases { owned ->
                val existing = owned.firstOrNull()
                if (existing != null && phase !is PlayPhase.Verifying && phase !is PlayPhase.Success) {
                    verify(existing)
                }
            }
        }
        onDispose { controller.destroy() }
    }

    AlertDialog(
        onDismissRequest = { if (!inFlight && phase !is PlayPhase.Verifying) onDismiss() },
        title = { Text(stringResource(R.string.plan_upgrade_title)) },
        text = {
            Column {
                when (val p = phase) {
                    PlayPhase.Loading -> Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(strLoading)
                    }
                    PlayPhase.Ready -> {
                        Text(
                            stringResource(
                                R.string.plan_upgrade_body,
                                Constants.Limits.FREE_MAX_MEMBERS,
                                Constants.Limits.PRO_MAX_MEMBERS
                            )
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        val price = offer?.formattedPrice.orEmpty()
                        Text(
                            text = if (price.isNotBlank()) {
                                stringResource(R.string.plan_billing_offer, price)
                            } else {
                                offer?.title.orEmpty()
                            },
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    PlayPhase.Verifying -> Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(strVerifying)
                    }
                    is PlayPhase.Error -> {
                        Text(
                            text = p.message,
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = strUpgradeContact,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    PlayPhase.Success -> Text(
                        text = strSuccess,
                        color = MaterialTheme.colorScheme.primary,
                        style = MaterialTheme.typography.titleSmall
                    )
                }
            }
        },
        confirmButton = {
            when (phase) {
                PlayPhase.Ready -> TextButton(
                    enabled = !inFlight,
                    onClick = { startPurchaseFlow() }
                ) { Text(stringResource(R.string.plan_upgrade_now)) }
                is PlayPhase.Error -> TextButton(
                    enabled = !inFlight,
                    onClick = {
                        inFlight = false
                        phase = PlayPhase.Loading
                        controller.connect {
                            controller.queryProOffer { queried ->
                                if (queried != null) {
                                    offer = queried
                                    phase = PlayPhase.Ready
                                } else {
                                    phase = PlayPhase.Error(strUnavailable)
                                }
                            }
                        }
                    }
                ) { Text(stringResource(R.string.plan_billing_retry)) }
                PlayPhase.Success -> TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.recovery_dialog_close))
                }
                else -> Unit
            }
        },
        dismissButton = {
            if (phase !is PlayPhase.Success) {
                TextButton(
                    enabled = !inFlight && phase !is PlayPhase.Verifying,
                    onClick = onDismiss
                ) { Text(stringResource(R.string.plan_upgrade_later)) }
            }
        }
    )
}
