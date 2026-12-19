package com.startupmini.nyachat.ui.screens

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.webkit.MimeTypeMap
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Circle
import androidx.compose.material.icons.rounded.OfflineBolt
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.Receipt
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import androidx.core.content.FileProvider
import com.startupmini.nyachat.Constants
import com.startupmini.nyachat.R
import com.startupmini.nyachat.data.local.ChatMessage
import com.startupmini.nyachat.data.remote.BitmapCache
import com.startupmini.nyachat.data.remote.ReceiptStats
import com.startupmini.nyachat.ui.theme.LocalSemanticColors
import com.startupmini.nyachat.ui.theme.Motion
import com.startupmini.nyachat.ui.util.AvatarImage
import com.startupmini.nyachat.ui.util.avatarColorFor
import com.startupmini.nyachat.ui.util.avatarNameColor
import com.startupmini.nyachat.ui.util.idrCurrencyFormat
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Audit A-L4: ukuran ikon status diseragamkan — indikator utama 12dp, centang dalam 8dp. */
private val StatusIconSize = 12.dp
private val StatusInnerIconSize = 8.dp

/** Audit A-M6: tinggi placeholder saat foto masih di-decode (dimensi asli baru
 *  diketahui setelah decode, jadi dipakai tinggi nominal supaya bubble tidak
 *  "lompat" saat gambar siap). */
private val MediaLoadingPlaceholderHeight = 200.dp

/** r1.7.0 (chat ephemeral): status pengiriman pesan milik user — dipakai bubble
 *  untuk menampilkan indikator ala WhatsApp: PENDING (jam ⏳, belum ke server),
 *  SYNCED (✓, sudah tersinkron), DELIVERED (✓✓, semua perangkat menerima).
 *  Audit UX H2: FAILED ditambahkan saat sinkronisasi gagal (bisa dicoba ulang
 *  lewat menu "Kirim ulang"). */
enum class DeliveryStatus {
    PENDING,
    /** R2-B7: sedang dicoba kirim ulang — indikator sementara, bukan "sukses". */
    RETRYING,
    SYNCED,
    DELIVERED,
    FAILED
}

/** Audit UX H3: hasil dekode foto lampiran — LOADING/FAILED dibedakan supaya
 *  bubble tidak pernah tampil kosong saat gambar belum/gagal dimuat. */
private sealed interface BubbleImageState {
    data object None : BubbleImageState
    data object Loading : BubbleImageState
    data class Ready(val bitmap: Bitmap) : BubbleImageState
    data object Failed : BubbleImageState
}

/** Buka file dokumen terkirim (PDF/invoice) lewat aplikasi pembaca eksternal. */
internal fun openAttachedFile(context: Context, message: ChatMessage) {
    val path = message.filePath ?: return
    val file = File(path)
    if (!file.exists()) return
    runCatching {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        // MIME ditebak dari ekstensi (bukan hardcode PDF) — lampiran non-PDF
        // (doc, xls, gambar) tetap bisa dibuka aplikasi yang sesuai.
        val mime = MimeTypeMap.getSingleton()
            .getMimeTypeFromExtension(file.extension.lowercase(Locale.ROOT))
            ?: "application/octet-stream"
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(intent)
    }.onFailure {
        // R2-H5: satu kanal umpan balik — Toast lokal dihapus.
        com.startupmini.nyachat.ui.AppSnackbar.show(
            context.getString(R.string.chat_file_open_failed)
        )
    }
}

@Composable
fun DateSeparator(label: String) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ChatMessageBubble(
    message: ChatMessage,
    currentActiveSender: String,
    modifier: Modifier = Modifier,
    showHeader: Boolean = true,
    onLongPress: (() -> Unit)? = null,
    // Audit gestur (2026-08-13, permintaan user): sentuh SEKALI pada bubble
    // GAMBAR membuka viewer foto full-screen (bukan menu). null → bubble teks
    // tanpa aksi saat tap (menu hanya via tahan lama).
    onOpenImage: (() -> Unit)? = null,
    onReply: (() -> Unit)? = null,
    onOpenFile: (() -> Unit)? = null,
    onOpenTransaction: (() -> Unit)? = null,
    // r1.2.3 (P1): path foto avatar pengirim (dari map nama→foto di ChatScreen).
    // null → fallback lingkaran inisial berwarna unik.
    senderAvatarPath: String? = null,
    // r1.4.0 (indikator AI memproses): true untuk bubble pesan milik user yang
    // sedang diproses AI — titik kecil muncul di samping waktu (menyatu dengan
    // bubble, bukan elemen terpisah di sisi chat).
    isProcessing: Boolean = false,
    // r1.7.0 (chat ephemeral): status pengiriman pesan milik user (✓ / ✓✓).
    // null → bukan pesan milik user → tanpa indikator.
    delivery: DeliveryStatus? = null,
    // r1.7.1 (tanda terima/baca #3): statistik titik baca/diterima pesan milik
    // user (hitung anggota LAIN, exclude sendiri). null → tanpa titik.
    receiptStats: ReceiptStats? = null
) {
    val isAi = message.sender == Constants.Sender.AI
    val isMe = message.sender == currentActiveSender
    // isDark dari token semantik (single source of truth) — sebelumnya
    // luminance() < 0.5f (pola rapuh yang malah bertentangan dengan
    // semantic.isDark di baris-baris lain file ini).
    val semantic = LocalSemanticColors.current
    val isDark = semantic.isDark

    val alignment = when {
        isAi -> Alignment.Start
        isMe -> Alignment.End
        else -> Alignment.Start
    }

    // Warna bubble (r1.8): pesan sendiri = mint primaryContainer, AI = biru
    // lembut aiBg, pesan anggota lain = surface bersih (light) / surfaceContainerHigh
    // (dark) supaya terbaca jelas di atas background sage tanpa terasa abu-abu.
    val bubbleColor = when {
        isAi -> if (semantic.isDark) MaterialTheme.colorScheme.surfaceVariant else semantic.aiBg
        isMe -> MaterialTheme.colorScheme.primaryContainer
        else -> if (semantic.isDark) {
            MaterialTheme.colorScheme.surfaceContainerHigh
        } else {
            MaterialTheme.colorScheme.surface
        }
    }

    val textColor = when {
        isAi -> if (isDark) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface
        isMe -> MaterialTheme.colorScheme.onPrimaryContainer
        else -> MaterialTheme.colorScheme.onSurface
    }

    // Audit UX M8: alpha 0.7f dihapus — waktu memakai warna penuh supaya kontras
    // teks memenuhi WCAG (sebelumnya ~3.5:1 di atas primaryContainer).
    val timeColor = when {
        isMe -> MaterialTheme.colorScheme.onPrimaryContainer
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    val senderLabel = when (message.sender) {
        Constants.Sender.BENDARAHA -> stringResource(R.string.sender_bendahara)
        Constants.Sender.ANGGOTA -> stringResource(R.string.sender_anggota)
        Constants.Sender.KETUA -> stringResource(R.string.sender_ketua)
        Constants.Sender.AI -> stringResource(R.string.sender_ai)
        else -> message.sender
    }

    // r1.2.3 (P0): warna sender UNIK per orang (dari hash nama) — sama dengan
    // topbar & fallback avatar, supaya konsisten identifikasi siapa bicara.
    // Teks memakai varian kontras-aman (avatarNameColor); lingkaran avatar
    // memakai warna murni dengan alpha tipis.
    val senderColor = when {
        isMe -> MaterialTheme.colorScheme.primary
        isAi -> semantic.ai
        else -> avatarNameColor(senderLabel, isDark)
    }
    val senderAvatarBase = when {
        isAi -> semantic.ai
        else -> avatarColorFor(senderLabel)
    }

    val timeFormat = remember { SimpleDateFormat("HH:mm", Locale.forLanguageTag("id-ID")) }
    val formattedTime = timeFormat.format(Date(message.timestamp))
    // Penanda pesan pernah diedit (mis. "14:05 • diedit")
    val timeDisplay = if (message.editedAt != null) {
        "$formattedTime • ${stringResource(R.string.chat_edited)}"
    } else formattedTime
    // Label custom accessibility action "Buka menu" — TalkBack tetap bisa membuka
    // menu pesan walau onClick bubble tidak lagi memicunya (audit gestur 2026-08-13).
    val openMenuActionLabel = stringResource(R.string.chat_open_menu_desc)
    // Audit UX M5/L2 + R2-H9: satu contentDescription ringkas yang juga menyebut
    // status nyata (pending / dibaca / AI memproses / gagal), bukan sekadar isi.
    val bubbleBody = message.messageText.takeIf { it.isNotBlank() }
        ?: message.fileName
        ?: message.imagePath?.let { stringResource(R.string.chat_image_desc) }
    val pendingLabel = stringResource(R.string.ux_bubble_pending)
    val aiProcessingLabel = stringResource(R.string.ux_bubble_ai_processing)
    val openTransactionLabel = stringResource(R.string.ux_bubble_open_transaction)
    // Catatan: `ux_bubble_send_failed` tidak tersedia di strings.xml file lain;
    // padanan yang ada adalah ux_send_failed — tidak menambah resource baru.
    val sendFailedLabel = stringResource(R.string.ux_send_failed)
    val hasFinancialBadge = message.isFinancial && message.detectedAmount != null
    val bubbleDescription = buildString {
        append(senderLabel)
        append(", ")
        append(timeDisplay)
        if (!bubbleBody.isNullOrBlank()) {
            append(", ")
            append(bubbleBody)
        }
        if (delivery == DeliveryStatus.PENDING || delivery == DeliveryStatus.RETRYING) {
            append(", ")
            append(pendingLabel)
        }
        if (isProcessing) {
            append(", ")
            append(aiProcessingLabel)
        }
        if (delivery == DeliveryStatus.FAILED) {
            append(", ")
            append(sendFailedLabel)
        }
        val stats = receiptStats
        if (stats != null && stats.read > 0) {
            append(", ")
            append(stringResource(R.string.ux_bubble_read_by, stats.read, stats.totalOthers))
        }
    }

    // Dekode foto lampiran untuk ditampilkan di bubble (disampling, aman memori).
    // P1 (audit performa 2026-08-12): pakai cache thumbnail media per sesi —
    // scroll bolak-balik TIDAK men-decode ulang file 1100px dari disk (penyebab
    // skipped frames). Key cache = maxDim|path, jadi preview 640px & bubble
    // 1100px dari file sama di-cache terpisah.
    val imagePath = message.imagePath
    val imageState by produceState<BubbleImageState>(
        initialValue = if (imagePath == null) BubbleImageState.None else BubbleImageState.Loading,
        key1 = imagePath
    ) {
        if (imagePath == null) {
            value = BubbleImageState.None
            return@produceState
        }
        value = withContext(Dispatchers.IO) {
            val decoded = BitmapCache.decodeMedia(imagePath, 1100)
            if (decoded != null) BubbleImageState.Ready(decoded) else BubbleImageState.Failed
        }
    }
    // Snapshot lokal supaya smart-cast berfungsi (imageState = delegated property).
    val mediaBitmap = (imageState as? BubbleImageState.Ready)?.bitmap
    val mediaFailed = imageState is BubbleImageState.Failed

    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = alignment
    ) {
        if (!isMe && showHeader) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(bottom = 4.dp, start = 4.dp, end = 4.dp)
            ) {
                // Avatar pengirim — FOTO bila tersedia (P1), else lingkaran inisial
                // berwarna unik (P0). Dekoratif (nama sudah di sampingnya);
                // disembunyikan dari pembaca layar (P3-2).
                // Audit avatar (2026-08-12): latar 0.16 alpha nyaris tak terlihat
                // di atas background chat (piksel = background murni) — dijadikan
                // SOLID supaya lingkaran warna identitas per orang tampak jelas,
                // konsisten dengan topbar & kartu identitas.
                // Teks inisial adaptif (audit WCAG, pola MainTopBar): bg avatar
                // terang (orange/sky/hijau) → inisial gelap; bg gelap (indigo/
                // ungu/crimson) → putih. Dipakai KEDUA jalur (fallback foto &
                // inisial) supaya kontras konsisten walau foto gagal di-decode.
                val avatarFg = if (senderAvatarBase.luminance() > 0.22f) {
                    Color(0xFF202124)
                } else {
                    Color.White
                }
                if (senderAvatarPath != null) {
                    AvatarImage(
                        name = senderLabel,
                        size = 24,
                        photoPath = senderAvatarPath,
                        backgroundColor = senderAvatarBase,
                        textColor = avatarFg,
                        textStyle = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.clearAndSetSemantics {}
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .size(24.dp)
                            .clip(CircleShape)
                            .background(senderAvatarBase)
                            .clearAndSetSemantics {},
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = senderLabel.take(1).uppercase(Locale.ROOT),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = avatarFg
                        )
                    }
                }
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = senderLabel,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = senderColor
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = timeDisplay,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // State animasi swipe — bubble bergerak mengikuti jari lalu snap balik (spring)
        val swipeOffsetX = remember { Animatable(0f) }
        val haptic = LocalHapticFeedback.current
        var hapticFired = remember { false }
        val swipeScope = rememberCoroutineScope()
        val density = androidx.compose.ui.platform.LocalDensity.current
        val swipeThresholdPx = with(density) { 60.dp.toPx() }

        // r1.7.2 (bentuk bubble): shape diekstrak ke variabel supaya feedback
        // sentuh/ripple DI-CLIP mengikuti bentuk bubble (sebelumnya ripple
        // kotak — persegi — tidak sesuai lekuk bubble). Surface pakai shape
        // yang sama, jadi warna & ripple sama-sama mengikuti lekukan.
        val bubbleShape = RoundedCornerShape(
            topStart = 20.dp,
            topEnd = 20.dp,
            bottomStart = if (isMe) 20.dp else 4.dp,
            bottomEnd = if (isMe) 4.dp else 20.dp
        )

        Surface(
            shape = bubbleShape,
            // Tanpa shadow untuk SEMUA bubble (2026-08-12): sisa shadow 1.dp
            // khusus bubble incoming membuat "bayangan" di mode terang — tidak
            // konsisten dengan prinsip tanpa-bayangan di seluruh app (composer
            // pill, chip, FAB, Rekap). Hierarki tetap jelas lewat warna bubble.
            color = bubbleColor,
            // r1.9 (UX P1): garis tepi halus untuk bubble masuk/AI — di mode terang
            // bubble putih menyatu dengan latar sage; border tipis memperjelas batas.
            border = if (isMe) null else androidx.compose.foundation.BorderStroke(
                1.dp,
                MaterialTheme.colorScheme.outlineVariant.copy(
                    alpha = if (semantic.isDark) 0.5f else 0.4f
                )
            ),
            shadowElevation = 0.dp,
            modifier = Modifier
                // Audit A-M6: batas lebar disatukan (300dp loading vs 280dp decoded
            // dulu bikin bubble "lompat" saat decode selesai). Lebar aktual bubble
            // media ditentukan kolom konten (A-H2/A-M2 = mediaW), jadi 280dp di sini
            // hanya plafon — bukan lebar paksa.
            .widthIn(min = 60.dp, max = 280.dp)
                // r1.4.0 (lint): lambda overload supaya offset mengikuti state
                // swipeOffsetX saat berubah (non-lambda hanya dibaca sekali).
                .offset {
                    IntOffset(with(density) { swipeOffsetX.value.toDp().roundToPx() }, 0)
                }
                .clip(bubbleShape)
                // GESTUR (audit 2026-08-13, permintaan user): sentuh SEKALI TIDAK
                // lagi membuka menu — menu hanya muncul lewat TAHAN LAMA (long-press).
                // Pada bubble GAMBAR, sentuh sekali membuka viewer foto full-screen
                // (onOpenImage). TalkBack/keyboard tetap punya jalur ke menu lewat
                // custom accessibility action "Buka menu" (semantics di bawah).
                .combinedClickable(
                    onClick = { onOpenImage?.invoke() },
                    onLongClick = { onLongPress?.invoke() }
                )
                // Aksesibilitas (lanjutan P1-2 audit keyboard): setelah onClick
                // dipakai viewer gambar, menu pesan di-expose sebagai custom
                // accessibility action supaya TalkBack tidak kehilangan akses.
                .semantics {
                    // R2-H9: jangan paksa Role.None bila ada ANAK INTERAKTIF
                    // (viewer gambar ATAU badge finansial yang bisa diketuk) —
                    // TalkBack harus tetap bisa menjangkau aksi tersebut.
                    val hasInteractiveChild = onOpenImage != null ||
                        (hasFinancialBadge && onOpenTransaction != null)
                    contentDescription = bubbleDescription
                    customActions = buildList {
                        add(CustomAccessibilityAction(openMenuActionLabel) {
                            onLongPress?.invoke()
                            true
                        })
                        // R2-H9: akses eksplisit "Buka transaksi" pada bubble
                        // teks ber-badge finansial.
                        if (hasFinancialBadge && onOpenTransaction != null) {
                            add(CustomAccessibilityAction(openTransactionLabel) {
                                onOpenTransaction?.invoke()
                                true
                            })
                        }
                    }
                }
                .then(
                    if (onReply != null) {
                        Modifier.pointerInput(Unit) {
                            detectHorizontalDragGestures(
                                onDragStart = { hapticFired = false },
                                onHorizontalDrag = { change, dragAmount ->
                                    change.consume()
                                    // Hanya izinkan geser ke kanan (untuk balas)
                                    val newOffset = (swipeOffsetX.value + dragAmount).coerceIn(0f, swipeThresholdPx * 1.2f)
                                    swipeScope.launch { swipeOffsetX.snapTo(newOffset) }
                                    // Haptic saat pertama kali melampaui threshold
                                    if (swipeOffsetX.value >= swipeThresholdPx && !hapticFired) {
                                        hapticFired = true
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    }
                                },
                                onDragEnd = {
                                    if (swipeOffsetX.value >= swipeThresholdPx) {
                                        onReply()
                                    }
                                    // Snap kembali ke posisi awal dengan spring LEMBUT
                                    // (audit motion 2026-08-12): MediumBouncy/StiffnessMedium
                                    // lama terasa "terlontar"; audit elastisitas 2026-08-12
                                    // menaikkan damping ke 0.88 — snap-back terasa "memberi"
                                    // tapi tanpa overshoot yang mengganggu, konsisten dengan
                                    // FAB jump-to-bottom & geser chips (satu motion
                                    // language: Motion.elastic).
                                    swipeScope.launch {
                                        swipeOffsetX.animateTo(
                                            0f,
                                            // Reduced-motion: settle instan (tanpa elastis)
                                            // saat sistem "Hapus animasi" aktif.
                                            animationSpec = Motion.springOrSnap(
                                                Motion.elastic(Spring.StiffnessMediumLow)
                                            )
                                        )
                                    }
                                    hapticFired = false
                                }
                            )
                        }
                    } else Modifier
                )
                .testTag("chat_bubble_${message.id}")
        ) {
            if (imagePath != null && mediaBitmap == null) {
                // Audit UX H3: foto belum selesai / gagal di-decode — dulu jalur
                // ini jatuh ke konten teks dan menghasilkan bubble kosong.
                // Sekarang tampilkan indikator + caption (atau pesan gagal).
                val captionText = message.messageText.takeIf { it.isNotBlank() }
                    ?: stringResource(R.string.ux_image_caption_placeholder)
                // A-M6: padding 12/8 (sama dengan jalur decoded & teks) dan
                // placeholder setinggi MediaLoadingPlaceholderHeight supaya
                // bubble tidak menyusut lalu melonjak saat decode selesai.
                Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(MediaLoadingPlaceholderHeight),
                        contentAlignment = Alignment.Center
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (mediaFailed) {
                                Icon(
                                    imageVector = Icons.Rounded.Warning,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = stringResource(R.string.ux_image_load_failed),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error
                                )
                            } else {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = captionText,
                        style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 22.sp),
                        color = textColor,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    // A-L3: jam tampil juga untuk pesan masuk (failed/loading) —
                    // footer tidak lagi eksklusif isMe.
                    MessageFooterRow(
                        message = message,
                        timeDisplay = timeDisplay,
                        timeColor = timeColor,
                        isProcessing = isProcessing,
                        isMe = isMe,
                        delivery = delivery,
                        receiptStats = receiptStats,
                        onOpenTransaction = onOpenTransaction,
                        placeTimeAtStart = !isMe,
                        showTimeForAll = true,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }
            } else if (mediaBitmap != null) {
                // ===== MEDIA MESSAGE (WhatsApp/Telegram): gambar = bubble =====
                // Layout terpisah dari pesan teks: TANPA padding generik bubble
                // (14/10dp), gambar mengisi hampir seluruh container, sudut
                // di-clip oleh shape Surface (radius tunggal, bukan ganda).
                ChatMediaBubbleContent(
                    message = message,
                    imageBitmap = mediaBitmap,
                    isMe = isMe,
                    textColor = textColor,
                    timeColor = timeColor,
                    senderColor = senderColor,
                    timeDisplay = timeDisplay,
                    isProcessing = isProcessing,
                    delivery = delivery,
                    receiptStats = receiptStats,
                    onOpenFile = onOpenFile,
                    onOpenTransaction = onOpenTransaction
                )
            } else {
            // A-M6: samakan padding dengan jalur loading/decoded (12/8dp).
            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                // r1.6.1 (audit pesan): pesan ber-foto dari perangkat lain yang
                // fotonya belum terunduh di perangkat ini (imageUrl ada di cloud,
                // file lokal belum ada). Tampilkan placeholder supaya penerima
                // tahu ini pesan FOTO — bukan teks kosong; unduhan berjalan
                // otomatis saat snapshot Firestore berikutnya & bubble berubah
                // jadi media begitu imagePath terisi.
                if (message.imageUrl != null && message.imagePath == null) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = bubbleColor.copy(alpha = 0.6f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 18.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "\uD83D\uDCF7",
                                style = MaterialTheme.typography.titleMedium
                            )
                            Text(
                                text = " ${stringResource(R.string.chat_photo_placeholder)}",
                                style = MaterialTheme.typography.bodyMedium,
                                // B22: teks memakai warna penuh (kontras WCAG).
                                color = textColor
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                }
                // Kutipan pesan yang dibalas (swipe kanan / menu Balas)
                message.replyToText?.takeIf { it.isNotBlank() }?.let { quoted ->
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = bubbleColor.copy(alpha = 0.8f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
                            Text(
                                text = message.replyToSender ?: "",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = senderColor
                            )
                            Text(
                                text = quoted,
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                color = textColor.copy(alpha = 0.85f)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                }

                // File dokumen (PDF/invoice/nota) — ketuk untuk membuka
                if (message.filePath != null) {
                    AttachedFileCard(
                        message = message,
                        isMe = isMe,
                        textColor = textColor,
                        timeColor = timeColor,
                        onOpenFile = onOpenFile
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                }

                // Catatan: pesan ber-foto SELALU lewat jalur media di atas
                // (mediaBitmap != null) — blok gambar lama di jalur teks tidak
                // lagi diperlukan (tidak akan pernah ter-render).
                if (message.messageText.isNotBlank()) {
                    // A-L2: batasi tinggi bubble untuk URL/emoji panjang — teks
                    // lengkap tetap ada di contentDescription bubble (bisa disalin
                    // lewat menu), hanya tampilan yang di-ellipsis.
                    Text(
                        text = message.messageText,
                        style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 22.sp),
                        color = textColor,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                // r1.7.0 (L5): footer SATU BARIS ala WhatsApp — [spark][badge]
                // di kiri, waktu + centang ✓/✓✓ di pojok kanan-bawah (bukan lagi
                // bertumpuk: caption → jam → badge).
                // r1.7.3 (permintaan user): untuk bubble TEKS footer pindah ke
                // pojok KIRI-bawah (placeTimeAtStart = true); bubble gambar tetap
                // di kanan-bawah (lihat ChatMediaBubbleContent).
                if (isMe || hasFinancialBadge) {
                    MessageFooterRow(
                        message = message,
                        timeDisplay = timeDisplay,
                        timeColor = timeColor,
                        isProcessing = isProcessing,
                        isMe = isMe,
                        delivery = delivery,
                        receiptStats = receiptStats,
                        onOpenTransaction = onOpenTransaction,
                        placeTimeAtStart = true,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }
            }
            }
        }
    }
}

/**
 * Kartu lampiran dokumen (PDF/invoice/nota) di dalam bubble — dipakai jalur
 * teks DAN media. Ketuk membuka file lewat aplikasi eksternal.
 */
@Composable
private fun AttachedFileCard(
    message: ChatMessage,
    isMe: Boolean,
    textColor: Color,
    timeColor: Color,
    onOpenFile: (() -> Unit)?
) {
    val semantic = LocalSemanticColors.current
    Surface(
        shape = RoundedCornerShape(12.dp),
        // A-H1: dulu latar putih transparan di atas primaryContainer light ≈
        // #B9F3D3 dengan ikon putih → kontras ~1.25:1. Latar & ikon memakai
        // onPrimaryContainer (kontras aman) di kedua mode.
        color = if (isMe) MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.12f) else MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f),
        modifier = Modifier
            .widthIn(max = 230.dp)
            .combinedClickable(onClick = { onOpenFile?.invoke() })
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Rounded.PictureAsPdf,
                contentDescription = null,
                // A-H1: ikon putih-di-putih diganti onPrimaryContainer (lihat latar).
                tint = if (isMe) MaterialTheme.colorScheme.onPrimaryContainer else semantic.expense,
                modifier = Modifier.size(22.dp)
            )
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = message.fileName ?: stringResource(R.string.chat_pdf_attached),
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold,
                    color = textColor,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = stringResource(R.string.chat_pdf_attached),
                    style = MaterialTheme.typography.labelSmall,
                    color = timeColor
                )
            }
        }
    }
}

/**
 * Badge finansial (pengeluaran/pemasukan) di dalam bubble — dipakai pesan teks
 * DAN pesan media. Warna pastel mode-aware; tap membuka transaksi di Rekap.
 */
@Composable
private fun FinancialBadge(
    message: ChatMessage,
    modifier: Modifier = Modifier,
    onOpenTransaction: (() -> Unit)? = null
) {
    val semantic = LocalSemanticColors.current
    val isIncome = message.detectedType == Constants.TransactionTypes.INCOME
    // r1.4.0 (badge campuran): pesan berisi pemasukan DAN pengeluaran sekaligus
    // → latar gradien PELANGI (bukan hijau/merah) sebagai penanda campuran.
    val isMixed = message.hasMixedTypes == true
    // Token semantik sudah mode-aware: di dark mode teks memakai varian terang
    // (audit P0: sebelumnya teks hijau gelap di atas latar hijau gelap ≈1.5:1).
    val tagBg = when {
        isMixed -> Color.Transparent // diganti brush gradien di bawah
        isIncome -> semantic.moneyTagIncomeBg
        else -> semantic.moneyTagExpenseBg
    }
    val tagColor = when {
        isMixed -> semantic.moneyTagMixedText
        isIncome -> semantic.income
        else -> semantic.expense
    }
    val tagBrush = if (isMixed) {
        Brush.horizontalGradient(semantic.moneyTagMixedBg)
    } else null

    // Formatter dibuat SEKALI per nominal (bukan tiap komposisi) — murah &
    // deterministik; satu sumber kebenaran idrCurrencyFormat (audit screens/ 2026-08-14).
    val formatRp = remember(message.detectedAmount) {
        idrCurrencyFormat().format(message.detectedAmount)
    }

    // Badge bisa di-tap untuk membuka transaksi di Rekap — inner clickable
    // menang atas combinedClickable bubble. Label aksesibilitas di-hoist.
    val badgeDesc = stringResource(R.string.chat_open_transaction_desc)
    // Area sentuh badge ≥48dp (API minimumInteractiveComponentSize tidak ada
    // di versi Compose ini → pakai heightIn/widthIn) agar tap & TalkBack
    // tetap bisa menjangkau badge kecil (termasuk uji gesture tap).
    val badgeClickModifier = if (onOpenTransaction != null) {
        Modifier
            .testTag("financial_badge_${message.id}")
            .heightIn(min = 48.dp)
            .widthIn(min = 48.dp)
            .clickable(onClick = onOpenTransaction)
            .semantics {
                contentDescription = badgeDesc
                role = Role.Button
            }
    } else Modifier

    Box(modifier = badgeClickModifier.then(modifier)) {
        Surface(
        // Badge ringkas (2026-08-10): padding ramping + indikator sumber jadi
        // ikon kecil (AI teks 2 huruf / ⚡ heuristik) — bukan teks "heuristik".
        // Badge campuran: warna Surface dibiarkan transparan dan gradien
        // pelangi digambar lewat Modifier.background(brush) — Surface M3 tidak
        // punya param brush, jadi background modifier dipasang paling luar.
            shape = RoundedCornerShape(8.dp),
            color = tagBg,
            modifier = Modifier
                // A-M4: batas lebar badge supaya tidak mendorong/menabrak jam.
                .widthIn(max = 180.dp)
                .then(if (tagBrush != null) Modifier.background(tagBrush, RoundedCornerShape(8.dp)) else Modifier)
        ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                // Badge campuran: ikon pelangi (AutoAwesome) menandakan lebih dari
                // satu jenis transaksi; single-type tetap CheckCircle/Receipt.
                imageVector = when {
                    isMixed -> Icons.Rounded.AutoAwesome
                    isIncome -> Icons.Rounded.CheckCircle
                    else -> Icons.Rounded.Receipt
                },
                contentDescription = null,
                tint = tagColor,
                modifier = Modifier.size(12.dp)
            )
            Spacer(modifier = Modifier.width(4.dp))
            // r1.4.0 (audit Finance AI): pesan multi-transaksi menampilkan jumlah
            // transaksi + TOTAL semua nominal — tanpa tanda +/-, tanpa kategori
            // transaksi pertama (tidak men-netting pemasukan vs pengeluaran).
            // Transaksi tunggal tetap "+/- RpX · kategori" seperti sebelumnya.
            val multiCount = message.detectedCount ?: 0
            // A-M4: maxLines=1 + Ellipsis mencegah wrap 2 baris yang menabrak
            // baseline waktu di footer.
            if (multiCount > 1) {
                Text(
                    text = "$multiCount transaksi · $formatRp",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Medium,
                    color = tagColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            } else {
                val categoryLabel = message.detectedCategory?.take(18).orEmpty()
                Text(
                    text = "${if (isIncome) "+" else "-"} $formatRp · $categoryLabel",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Medium,
                    color = tagColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            // M7: indikator sumber deteksi (AI vs heuristik offline).
            // Ringkas: "AI" = teks pendek; heuristik = ikon ⚡ (OfflineBolt).
            message.detectedBy?.let { source ->
                if (source.equals("HEURISTIK", ignoreCase = true) ||
                    source.equals("AI", ignoreCase = true)
                ) {
                    Spacer(modifier = Modifier.width(5.dp))
                    val isAi = source.equals("AI", ignoreCase = true)
                    if (isAi) {
                        val indicatorDesc = stringResource(R.string.badge_detected_ai_desc)
                        Text(
                            text = stringResource(R.string.badge_detected_ai),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            // B22: "AI" & heuristik memakai warna penuh.
                            color = tagColor,
                            modifier = Modifier.semantics { contentDescription = indicatorDesc }
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.OfflineBolt,
                            contentDescription = stringResource(R.string.badge_detected_heuristic_desc),
                            tint = tagColor,
                            modifier = Modifier.size(12.dp)
                        )
                    }
                }
            }
        }
        }
    }
}

/**
 * Konten MEDIA message (gaya WhatsApp/Telegram) — gambar MENJADI bubble-nya
 * sendiri: tanpa padding generik bubble, gambar mengisi hampir seluruh
 * container, sudut di-clip oleh shape Surface (radius tunggal, bukan "frame di
 * dalam frame"). Caption/waktu/badge di bawah memakai padding kecil sendiri.
 */
@Composable
private fun ChatMediaBubbleContent(
    message: ChatMessage,
    imageBitmap: Bitmap,
    isMe: Boolean,
    textColor: Color,
    timeColor: Color,
    senderColor: Color,
    timeDisplay: String,
    isProcessing: Boolean,
    delivery: DeliveryStatus?,
    receiptStats: ReceiptStats?,
    onOpenFile: (() -> Unit)?,
    onOpenTransaction: (() -> Unit)?
) {
    // A-M2: satu faktor skala untuk LEBAR & TINGGI — terkecil dari plafon
    // 280dp (lebar) / 340dp (tinggi), tanpa upscale. Foto near-square kini tidak
    // letterbox (dulu lebar dipaksa 280dp tapi tinggi 340dp), foto potret tidak
    // menyisip strip kosong.
    val w = imageBitmap.width.coerceAtLeast(1).toFloat()
    val h = imageBitmap.height.coerceAtLeast(1).toFloat()
    val fitScale = minOf(280f / w, 340f / h, 1f)
    val mediaW = w * fitScale
    val mediaH = h * fitScale

    // A-H2: kunci lebar kolom ke lebar foto. Caption/footer fillMaxWidth di
    // dalamnya mengikuti foto — bukan memaksa bubble 280dp dan meninggalkan
    // strip kosong di samping foto potret.
    Column(modifier = Modifier.width(mediaW.dp)) {
        // Kutipan balasan (swipe kanan / menu Balas) — TANPA panel bersarang:
        // garis aksen kiri (gaya Telegram) supaya pola "panel di dalam panel"
        // tidak hidup lagi di bubble media.
        message.replyToText?.takeIf { it.isNotBlank() }?.let { quoted ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp)
                    .height(IntrinsicSize.Min),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .width(3.dp)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(2.dp))
                        .background(senderColor.copy(alpha = 0.6f))
                )
                Spacer(modifier = Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = message.replyToSender ?: "",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = senderColor
                    )
                    Text(
                        text = quoted,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        color = textColor.copy(alpha = 0.85f)
                    )
                }
            }
            Spacer(modifier = Modifier.height(4.dp))
        }

        // File dokumen (PDF/nota) — jarang bersamaan dengan foto
        if (message.filePath != null) {
            AttachedFileCard(
                message = message,
                isMe = isMe,
                textColor = textColor,
                timeColor = timeColor,
                onOpenFile = onOpenFile
            )
            Spacer(modifier = Modifier.height(6.dp))
        }

        // Gambar — EDGE-TO-EDGE di dalam kolom selebar mediaW (A-H2/A-M2):
        // Image memakai width(mediaW.dp).height(mediaH.dp) + contentScale=Fit,
        // sehingga foto mengisi bubble tanpa letterbox maupun strip kosong.
        // Sudut di-clip oleh shape Surface (radius tunggal, bukan "frame").

        // r1.7.0 (L5): gambar MURNI milik user (tanpa caption/badge/processing)
        // menampilkan waktu ala WhatsApp — OVERLAY di pojok kanan-bawah gambar
        // dengan chip scrim gelap agar terbaca di foto terang. Kalau ada
        // caption/badge/proses, waktu turun ke baris footer di bawah gambar.
        val hasCaption = message.messageText.isNotBlank()
        val hasBadge = message.isFinancial && message.detectedAmount != null
        val overlayTime = isMe && !hasCaption && !hasBadge && !isProcessing
        Box {
            Image(
                bitmap = imageBitmap.asImageBitmap(),
                contentDescription = stringResource(R.string.chat_image_desc),
                modifier = Modifier
                    .width(mediaW.dp)
                    .height(mediaH.dp),
                contentScale = ContentScale.Fit
            )
            if (overlayTime) {
                // A-M3: teruskan status ke overlay — gambar murni milik sendiri
                // ikut dapat pending/titik/centang, bukan cuma jam.
                TimeChipOverlay(
                    timeDisplay = timeDisplay,
                    delivery = delivery,
                    receiptStats = receiptStats,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(6.dp)
                )
            }
        }

        // Footer media: caption + SATU BARIS [badge][waktu] di pojok kanan-bawah
        // (r1.7.0 L5) — menggantikan tumpukan caption → jam → badge.
        // r1.7.2 (fix): kolom caption fillMaxWidth — teks membentang selebar
        // gambar/bubble (sebelumnya wrap-content: teks pendek menyempit di pojok
        // kiri & footer waktu/ticks "mengambang" di tengah bubble, menabrak tepi).
        if (hasCaption || hasBadge || isProcessing) {
            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
                if (hasCaption) {
                    // A-L2: samakan dengan reply/file text (2 baris + ellipsis).
                    Text(
                        text = message.messageText,
                        style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 22.sp),
                        color = textColor,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                MessageFooterRow(
                    message = message,
                    timeDisplay = timeDisplay,
                    timeColor = timeColor,
                    isProcessing = isProcessing,
                    isMe = isMe,
                    delivery = delivery,
                    receiptStats = receiptStats,
                    onOpenTransaction = onOpenTransaction,
                    modifier = Modifier.padding(top = if (hasCaption) 6.dp else 0.dp)
                )
            }
        }
    }
}

/**
 * Footer pesan — kluster SATU BARIS ala WhatsApp: [spark AI] [badge finansial]
 * ... [indikator] [waktu]. Wrap-content (TIDAK fillMaxWidth): bubble teks tetap
 * selebar isi terpanjang (bukan melebar penuh ke 300dp), sehingga area tengah
 * bubble tidak pernah tertutup elemen clickable badge — long-press/menu tetap
 * responsif. Dipakai footer bubble teks & media.
 *
 * r1.7.3 (permintaan user): posisi footer disesuaikan jenis pesan:
 *  - [placeTimeAtStart] = true (bubble TEKS)   → footer di pojok KIRI-bawah.
 *  - [placeTimeAtStart] = false (bubble GAMBAR) → footer tetap di pojok
 *    kanan-bawah (tempatnya tidak berubah).
 * Indikator status (lingkaran) selalu diletakkan di KIRI waktu:
 * [lingkaran] [waktu].
 */
@Composable
private fun ColumnScope.MessageFooterRow(
    message: ChatMessage,
    timeDisplay: String,
    timeColor: Color,
    isProcessing: Boolean,
    isMe: Boolean,
    delivery: DeliveryStatus?,
    receiptStats: ReceiptStats?,
    onOpenTransaction: (() -> Unit)?,
    placeTimeAtStart: Boolean = false,
    // A-L3: jalur loading/failed menampilkan jam juga untuk pesan masuk
    // (tanpa indikator status, yang tetap eksklusif pesan milik sendiri).
    showTimeForAll: Boolean = false,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier.align(if (placeTimeAtStart) Alignment.Start else Alignment.End),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (isProcessing) {
            AiProcessingSpark(
                tint = timeColor,
                modifier = Modifier.padding(end = 5.dp)
            )
        }
        if (message.isFinancial && message.detectedAmount != null) {
            FinancialBadge(
                message = message,
                onOpenTransaction = onOpenTransaction
            )
            Spacer(modifier = Modifier.width(8.dp))
        }
        if (isMe || showTimeForAll) {
            // A-L3: indikator status tetap hanya untuk pesan milik sendiri;
            // jam ikut tampil untuk pesan masuk saat showTimeForAll = true.
            if (isMe) {
                // r1.7.3 (permintaan user): indikator status di KIRI waktu —
                // [lingkaran] [waktu], konsisten untuk bubble teks & gambar.
                MessageStatusIndicators(
                    delivery = delivery,
                    receiptStats = receiptStats,
                    tint = timeColor,
                    modifier = Modifier.padding(end = 3.dp)
                )
            }
            Text(
                text = timeDisplay,
                style = MaterialTheme.typography.labelSmall,
                color = timeColor
            )
        }
    }
}

/**
 * r1.7.0 (L5): chip waktu OVERLAY di pojok kanan-bawah gambar murni milik
 * user (ala WhatsApp) — latar scrim gelap semi-transparan supaya terbaca di
 * foto terang. Non-clickable (gambar tetap satu area tap/tekan).
 */
@Composable
private fun TimeChipOverlay(
    timeDisplay: String,
    delivery: DeliveryStatus?,
    receiptStats: ReceiptStats?,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        // B23: scrim dinaikkan ke ≥0.6 supaya jam terbaca di foto terang.
        color = Color.Black.copy(alpha = 0.65f),
        modifier = modifier
    ) {
        // A-M3: indikator status + jam dalam SATU Row & scrim yang sama —
        // belum ada status (delivery null) → Row tetap hanya berisi jam.
        Row(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            MessageStatusIndicators(
                delivery = delivery,
                receiptStats = receiptStats,
                tint = Color.White,
                modifier = Modifier.padding(end = 3.dp)
            )
            Text(
                text = timeDisplay,
                style = MaterialTheme.typography.labelSmall,
                color = Color.White
            )
        }
    }
}

/**
 * r1.7.1 (tanda terima/baca #3): indikator status pesan milik user di pojok
 * kanan-bawah bubble — pengganti centang ✓/✓✓ (r1.7.0):
 *  - PENDING          → jam (belum punya cloudId / masih diantre).
 *  - RETRYING (R2-B7) → spinner kecil saat kirim ulang berjalan.
 *  - SYNCED + statistik → deretan titik per anggota LAIN: outline abu =
 *    diterima, isi hijau = dibaca (urutan = urutan yang membaca).
 *  - SYNCED + allRead → SATU titik pelangi (semua anggota lain sudah membaca).
 *  - null             → bukan pesan milik user → tidak digambar.
 * A11y: deretan titik adalah SATU node semantics (deskripsi ringkas "diterima/
 * dibaca oleh N dari M") — pembaca layar tidak dijejali satu deskripsi per titik.
 */
@Composable
private fun MessageStatusIndicators(
    delivery: DeliveryStatus?,
    receiptStats: ReceiptStats?,
    tint: Color,
    modifier: Modifier = Modifier
) {
    val d = delivery ?: return
    // Audit R2-C6: token semantik mode-aware (bukan literal hardcode).
    val semantic = LocalSemanticColors.current
    // stringResource tidak bisa dipanggil di dalam lambda semantics.
    val resendPendingLabel = stringResource(R.string.ux_resend_pending)
    // Audit UX H2: sinkron gagal → indikator peringatan + label "Gagal terkirim"
    // (menu "Kirim ulang" tersedia di overflow bubble).
    if (d == DeliveryStatus.FAILED) {
        Icon(
            imageVector = Icons.Rounded.Warning,
            contentDescription = stringResource(R.string.ux_send_failed),
            tint = MaterialTheme.colorScheme.error,
            modifier = modifier.size(StatusIconSize)
        )
        return
    }
    if (d == DeliveryStatus.PENDING) {
        Icon(
            imageVector = Icons.Rounded.Schedule,
            contentDescription = stringResource(R.string.chat_info_pending_desc),
            tint = semantic.receiptPending,
            modifier = modifier.size(StatusIconSize)
        )
        return
    }
    if (d == DeliveryStatus.RETRYING) {
        // R2-B7: indikator sementara saat kirim ulang berjalan — jangan tampil
        // sebagai "terkirim" sampai syncMessage benar-benar selesai.
        CircularProgressIndicator(
            color = tint,
            strokeWidth = 2.dp,
            modifier = modifier
                .size(StatusIconSize)
                .semantics { contentDescription = resendPendingLabel }
        )
        return
    }
    val stats = receiptStats ?: return
    if (stats.allRead) {
        // Semua anggota lain sudah membaca → titik pelangi gradien (merah →
        // oranye → hijau → biru), kontras cukup di bubble terang/gelap.
        // Audit UX M8: bentuk centang di tengah membedakan "semua dibaca"
        // dari "diterima" tanpa bergantung pada warna saja.
        Box(
            modifier = modifier.size(StatusIconSize),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.Circle,
                contentDescription = stringResource(R.string.chat_info_rainbow_desc),
                tint = Color.Transparent,
                modifier = Modifier
                    .matchParentSize()
                    .background(
                        brush = Brush.linearGradient(semantic.rainbowSegment),
                        shape = CircleShape
                    )
            )
            Icon(
                imageVector = Icons.Rounded.Check,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(StatusInnerIconSize)
            )
        }
        return
    }
    // Deretan titik: totalOthers titik (>=1), `read` pertama berisi hijau.
    val statusDesc = if (stats.read > 0) {
        stringResource(R.string.chat_info_dot_read_desc, stats.read, stats.delivered)
    } else {
        stringResource(R.string.chat_info_dot_desc, stats.delivered, stats.totalOthers)
    }
    Row(
        modifier = modifier.semantics { contentDescription = statusDesc },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        val total = stats.totalOthers.coerceAtLeast(1)
        repeat(total) { i ->
            val isRead = i < stats.read
            // Ikon titik dekoratif (deskripsi gabungan ada di Row di atas) —
            // TalkBack tidak membacakan satu-per-satu.
            if (isRead) {
                // Audit UX M8: "dibaca" memakai BENTUK centang, bukan sekadar
                // warna hijau — tetap terbaca oleh pengguna buta warna.
                Icon(
                    imageVector = Icons.Rounded.Check,
                    contentDescription = null,
                    // B23/C6: token hijau mode-aware (kontras ≥3:1), bentuk
                    // centang tetap dipertahankan.
                    tint = semantic.receiptRead,
                    modifier = Modifier.size(StatusIconSize)
                )
            } else {
                // r1.7.3 (permintaan user): indikator "diterima" memakai lingkaran
                // PENUH (bukan ring/outline seperti sebelumnya) — warna waktu
                // membedakannya dari centang hijau "dibaca".
                Icon(
                    imageVector = Icons.Rounded.Circle,
                    contentDescription = null,
                    tint = semantic.receiptPending,
                    modifier = Modifier.size(StatusIconSize)
                )
            }
        }
    }
}

/**
 * Indikator "AI memproses" minimalis (r1.4.0 — permintaan user): ikon spark
 * kecil (✨ AutoAwesome) di pojok bubble pesan yang sedang diproses AI —
 * menggantikan bubble "AI sedang memproses..." yang terpisah di sisi chat.
 * Pulse alpha halus menandakan proses berjalan; reduced-motion → statis.
 * Label aksesibilitas [R.string.chat_ai_thinking] dibawa Icon (contentDescription)
 * dan ter-merge ke node bubble (bubble bersifat clickable).
 */
@Composable
fun AiProcessingSpark(
    tint: Color,
    modifier: Modifier = Modifier,
    iconSize: Dp = 13.dp
) {
    val alpha = if (Motion.reducedMotion) {
        // Reduced-motion (ANIMATOR_DURATION_SCALE=0): ikon statis, tanpa pulse.
        1f
    } else {
        val transition = rememberInfiniteTransition(label = "aiSpark")
        val a by transition.animateFloat(
            initialValue = 0.45f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1100, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "aiSparkAlpha"
        )
        a
    }
    Icon(
        imageVector = Icons.Rounded.AutoAwesome,
        contentDescription = stringResource(R.string.chat_ai_thinking),
        tint = tint,
        modifier = modifier
            .size(iconSize)
            .graphicsLayer { this.alpha = alpha }
    )
}
