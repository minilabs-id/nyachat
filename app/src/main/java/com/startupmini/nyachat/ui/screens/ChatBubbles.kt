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
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Edit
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
import kotlin.math.roundToInt
import androidx.core.content.FileProvider
import com.startupmini.nyachat.Constants
import com.startupmini.nyachat.R
import com.startupmini.nyachat.data.local.ChatMessage
import com.startupmini.nyachat.data.remote.BitmapCache
import com.startupmini.nyachat.data.remote.ReceiptStats
import com.startupmini.nyachat.ui.theme.LocalSemanticColors
import com.startupmini.nyachat.ui.theme.Motion
import com.startupmini.nyachat.ui.theme.bodyChat
import com.startupmini.nyachat.ui.util.AvatarImage
import com.startupmini.nyachat.ui.util.avatarColorFor
import com.startupmini.nyachat.ui.util.avatarNameColor
import com.startupmini.nyachat.ui.util.compactIdr
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** r1.7.7 (bubble ringkas): indikator status diperkecil agar footer metadata
 *  tidak mendikte tinggi bubble — utama 10dp, centang dalam 6dp. */
private val StatusIconSize = 10.dp
private val StatusInnerIconSize = 6.dp

/** Audit A-M6 + r1.7.7: tinggi placeholder ringkas saat foto masih di-decode. */
private val MediaLoadingPlaceholderHeight = 180.dp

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
            .padding(vertical = 3.dp),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = RoundedCornerShape(8.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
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
    // r1.7.7 (evaluasi kritik): laporan AI yang sangat panjang dilipat 8 baris
    // dengan tombol "Selengkapnya" — teks pengguna biasa tetap mengalir penuh
    // (tidak ada pemotongan paksa).
    var aiExpanded by remember(message.id) { mutableStateOf(false) }
    var aiOverflow by remember(message.id) { mutableStateOf(false) }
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
    // r1.7.7 (metadata ringkas): waktu murni di footer; status "diedit"
    // dirender sebagai ikon pensil kecil di sampingnya (bukan teks tambahan).
    val timeDisplay = formattedTime
    val editedLabel = stringResource(R.string.chat_edited)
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
        if (message.editedAt != null) {
            append(", ")
            append(editedLabel)
        }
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
            // r1.7.7 (penempatan data): header hanya identitas pengirim
            // (avatar + nama). Waktu yang dulu menempel di sini pindah ke
            // footer bubble supaya semua metadata waktu terkumpul satu tempat.
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(bottom = 2.dp, start = 2.dp, end = 2.dp)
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
                        size = 18,
                        photoPath = senderAvatarPath,
                        backgroundColor = senderAvatarBase,
                        textColor = avatarFg,
                        textStyle = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.clearAndSetSemantics {}
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .size(18.dp)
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
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = senderLabel,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = senderColor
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
            topStart = 16.dp,
            topEnd = 16.dp,
            bottomStart = if (isMe) 16.dp else 3.dp,
            bottomEnd = if (isMe) 3.dp else 16.dp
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
                // A-M6 + r1.7.7: padding 10/6 (sama dengan jalur teks) dan
                // placeholder setinggi MediaLoadingPlaceholderHeight supaya
                // bubble tidak menyusut lalu melonjak saat decode selesai.
                Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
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
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = captionText,
                        style = bodyChat,
                        color = textColor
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
                        showTimeForAll = true,
                        modifier = Modifier.padding(top = 2.dp)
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
            // r1.7.7 (bubble ringkas): padding 10/6, hierarki mengalir:
            // kutipan → isi → lampiran → footer metadata (badge/status/waktu).
            Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
                // r1.6.1 (audit pesan): pesan ber-foto dari perangkat lain yang
                // fotonya belum terunduh di perangkat ini (imageUrl ada di cloud,
                // file lokal belum ada). Placeholder ringkas 1 baris.
                if (message.imageUrl != null && message.imagePath == null) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = bubbleColor.copy(alpha = 0.55f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "\uD83D\uDCF7",
                                style = MaterialTheme.typography.bodySmall
                            )
                            Text(
                                text = " ${stringResource(R.string.chat_photo_placeholder)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = textColor
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                }
                // Kutipan pesan yang dibalas — gaya garis aksen (tanpa panel
                // bersarang), 1 baris cuplikan, ringkas.
                message.replyToText?.takeIf { it.isNotBlank() }?.let { quoted ->
                    ReplyQuoteBlock(
                        message = message,
                        quoted = quoted,
                        textColor = textColor,
                        senderColor = senderColor
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                }
                // Isi utama lebih dulu, lampiran menyusul di bawahnya.
                if (message.messageText.isNotBlank()) {
                    // r1.7.7: pesan pengguna mengalir alami (tanpa potong paksa);
                    // khusus AI: lipat 8 baris + tombol Selengkapnya bila overflow.
                    val collapsedAi = isAi && !aiExpanded
                    Text(
                        text = message.messageText,
                        style = bodyChat,
                        color = textColor,
                        maxLines = if (collapsedAi) 8 else Int.MAX_VALUE,
                        overflow = if (collapsedAi) TextOverflow.Ellipsis else TextOverflow.Clip,
                        onTextLayout = { layout ->
                            if (collapsedAi && layout.hasVisualOverflow) aiOverflow = true
                        }
                    )
                    if (isAi && (aiOverflow || aiExpanded)) {
                        Text(
                            text = stringResource(
                                if (aiExpanded) R.string.chat_show_less else R.string.chat_show_more
                            ),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = senderColor,
                            modifier = Modifier
                                .padding(top = 2.dp)
                                .clickable { aiExpanded = !aiExpanded }
                                .semantics { role = Role.Button }
                                .testTag("chat_ai_toggle_${message.id}")
                        )
                    }
                }
                if (message.filePath != null) {
                    if (message.messageText.isNotBlank()) Spacer(modifier = Modifier.height(4.dp))
                    AttachedFileCard(
                        message = message,
                        isMe = isMe,
                        textColor = textColor,
                        onOpenFile = onOpenFile
                    )
                }
                // Footer metadata selalu tampil: [spark][badge][status][waktu][edit]
                // — satu tempat untuk semua metadata, semua pengirim.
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
                    showTimeForAll = true,
                    modifier = Modifier.padding(top = 2.dp)
                )
            }
            }
        }
    }
}

/**
 * Kutipan balasan ringkas — garis aksen kiri + nama pengirim + 1 baris cuplikan.
 * Dipakai bubble teks DAN media supaya pola penempatan data konsisten (tanpa
 * panel bersarang di dalam bubble).
 */
@Composable
private fun ReplyQuoteBlock(
    message: ChatMessage,
    quoted: String,
    textColor: Color,
    senderColor: Color,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .width(2.dp)
                .fillMaxHeight()
                .clip(RoundedCornerShape(1.dp))
                .background(senderColor.copy(alpha = 0.55f))
        )
        Spacer(modifier = Modifier.width(6.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = message.replyToSender ?: "",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = senderColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = quoted,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = textColor.copy(alpha = 0.78f)
            )
        }
    }
}

/**
 * Kartu lampiran dokumen (PDF/invoice/nota) ringkas SATU BARIS di dalam bubble —
 * ikon + nama file, tanpa baris keterangan tambahan. Ketuk membuka file.
 */
@Composable
private fun AttachedFileCard(
    message: ChatMessage,
    isMe: Boolean,
    textColor: Color,
    onOpenFile: (() -> Unit)?
) {
    val semantic = LocalSemanticColors.current
    val fallbackLabel = stringResource(R.string.chat_pdf_attached)
    val fileName = message.fileName ?: fallbackLabel
    // r1.7.7 (temuan simulasi lampiran A/B/C): jenis file dikenali dari ekstensi
    // nama asli (fallback path) — PDF tetap ikon PDF, XLSX/DOCX/JPG memakai
    // ikon dokumen generik + label ekstensi di ujung kanan supaya jenis file
    // tetap terlihat walau nama panjang ter-ellipsis.
    val sourceName = message.fileName ?: message.filePath.orEmpty()
    val extension = sourceName.substringAfterLast('.', "").trim().uppercase(Locale.ROOT).take(4)
    val isPdf = extension == "PDF"
    val iconTint = if (isMe) MaterialTheme.colorScheme.onPrimaryContainer else semantic.expense
    Surface(
        shape = RoundedCornerShape(8.dp),
        // A-H1: latar & ikon memakai onPrimaryContainer (kontras aman) di kedua mode.
        color = if (isMe) MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.12f) else MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f),
        modifier = Modifier
            .widthIn(max = 210.dp)
            .heightIn(min = 36.dp)
            .semantics { contentDescription = "$fileName, $fallbackLabel" }
            .combinedClickable(onClick = { onOpenFile?.invoke() })
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = if (isPdf) Icons.Rounded.PictureAsPdf else Icons.Rounded.Description,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = fileName,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.SemiBold,
                color = textColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (extension.isNotEmpty()) {
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = extension,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = iconTint,
                    maxLines = 1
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

    // r1.7.7: nominal ringkas (Rp50rb / Rp5jt) — satu sumber kebenaran compactIdr.
    val amount = message.detectedAmount ?: 0.0
    val compactAmount = remember(amount) {
        compactIdr(amount)
    }

    // Badge bisa di-tap untuk membuka transaksi di Rekap — inner clickable
    // menang atas combinedClickable bubble. Label aksesibilitas di-hoist.
    val badgeDesc = stringResource(R.string.chat_open_transaction_desc)
    // r1.7.7 (bubble ringkas) + evaluasi kritik: area sentuh badge dinaikkan
    // dari 24dp ke 36dp (kompromi keterbacaan/aksesibilitas tanpa memaksa 48dp).
    val badgeClickModifier = if (onOpenTransaction != null) {
        Modifier
            .testTag("financial_badge_${message.id}")
            .heightIn(min = 36.dp)
            .widthIn(min = 36.dp)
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
            shape = RoundedCornerShape(6.dp),
            color = tagBg,
            modifier = Modifier
                // A-M4 + r1.7.7: batas lebar badge supaya tetap satu baris
                // dengan waktu/status di footer yang ringkas.
                .widthIn(max = 150.dp)
                .then(if (tagBrush != null) Modifier.background(tagBrush, RoundedCornerShape(6.dp)) else Modifier)
        ) {
        Row(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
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
                modifier = Modifier.size(10.dp)
            )
            Spacer(modifier = Modifier.width(3.dp))
            // r1.4.0 (audit Finance AI): pesan multi-transaksi menampilkan jumlah
            // transaksi + TOTAL semua nominal — tanpa tanda +/-, tanpa kategori
            // transaksi pertama (tidak men-netting pemasukan vs pengeluaran).
            // Transaksi tunggal tetap "+/- RpX · kategori" seperti sebelumnya.
            val multiCount = message.detectedCount ?: 0
            // A-M4: maxLines=1 + Ellipsis mencegah wrap 2 baris yang menabrak
            // baseline waktu di footer.
            if (multiCount > 1) {
                Text(
                    // "3x · Rp75rb" — lebih ringkas dari "3 transaksi · Rp75.000".
                    text = "${multiCount}x · $compactAmount",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Medium,
                    color = tagColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            } else {
                val categoryLabel = message.detectedCategory.orEmpty()
                Text(
                    // Tanda +/− lalu nominal ringkas; kategori menyusul dan
                    // di-ellipsis alami bila ruang badge tidak cukup.
                    text = buildString {
                        append(if (isIncome) "+" else "−")
                        append(" ")
                        append(compactAmount)
                        if (categoryLabel.isNotBlank()) {
                            append(" · ")
                            append(categoryLabel)
                        }
                    },
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Medium,
                    color = tagColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            // M7 + r1.7.7: sumber deteksi cukup ikon kecil (AI = sparkle,
            // heuristik = petir) — label lengkap ada di contentDescription.
            message.detectedBy?.let { source ->
                if (source.equals("HEURISTIK", ignoreCase = true) ||
                    source.equals("AI", ignoreCase = true)
                ) {
                    Spacer(modifier = Modifier.width(4.dp))
                    val isAi = source.equals("AI", ignoreCase = true)
                    Icon(
                        imageVector = if (isAi) Icons.Rounded.AutoAwesome else Icons.Rounded.OfflineBolt,
                        contentDescription = stringResource(
                            if (isAi) R.string.badge_detected_ai_desc else R.string.badge_detected_heuristic_desc
                        ),
                        tint = tagColor,
                        modifier = Modifier.size(10.dp)
                    )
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
    // A-M2 + r1.7.7: plafon media 270x320 (lebih ringkas dari 280x340), satu
    // faktor skala untuk lebar & tinggi, tanpa upscale.
    val w = imageBitmap.width.coerceAtLeast(1).toFloat()
    val h = imageBitmap.height.coerceAtLeast(1).toFloat()
    val fitScale = minOf(270f / w, 320f / h, 1f)
    val mediaW = w * fitScale
    val mediaH = h * fitScale

    val hasCaption = message.messageText.isNotBlank()
    val hasBadge = message.isFinancial && message.detectedAmount != null
    val hasFile = message.filePath != null
    val hasFooter = hasCaption || hasBadge || isProcessing || hasFile
    // r1.7.7 (temuan simulasi): foto KECIL (mis. 80×110dp) yang punya caption/
    // badge tidak boleh menyusutkan kolom sampai badge nominal tergencet.
    // Kolom diberi lebar minimum 240dp saat ada footer; foto tetap pada ukuran
    // aslinya dan ditengahkan, jadi tidak ada peregangan gambar.
    val columnW = if (hasFooter) maxOf(mediaW, 240f).coerceAtMost(270f) else mediaW

    // A-H2: kunci lebar kolom ke lebar foto (atau minimum 240dp bila ber-footer).
    Column(modifier = Modifier.width(columnW.dp)) {
        // Kutipan balasan ringkas — komponen sama dengan bubble teks (garis
        // aksen kiri, 1 baris cuplikan).
        message.replyToText?.takeIf { it.isNotBlank() }?.let { quoted ->
            ReplyQuoteBlock(
                message = message,
                quoted = quoted,
                textColor = textColor,
                senderColor = senderColor,
                modifier = Modifier.padding(start = 10.dp, end = 10.dp, top = 6.dp, bottom = 4.dp)
            )
        }

        // Gambar — di dalam kolom; bila kolom lebih lebar dari foto (foto kecil
        // ber-footer), foto ditengahkan supaya tidak menyisakan strip asimetris.
        // r1.7.7: media murni (tanpa footer) menampilkan waktu overlay di pojok
        // kanan-bawah untuk SEMUA pengirim.
        val overlayTime = !hasFooter
        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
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
                        .padding(4.dp)
                )
            }
        }

        // File dokumen (PDF/nota) — jarang bersamaan dengan foto; tampil
        // setelah gambar, sebelum footer metadata.
        if (hasFile) {
            Box(modifier = Modifier.padding(start = 10.dp, end = 10.dp, top = 4.dp)) {
                AttachedFileCard(
                    message = message,
                    isMe = isMe,
                    textColor = textColor,
                    onOpenFile = onOpenFile
                )
            }
        }

        // Footer media: caption (mengalir alami, tanpa potong paksa) + SATU
        // BARIS [badge][status][waktu] di kanan-bawah. Waktu tampil untuk
        // pengirim mana pun.
        if (hasFooter) {
            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 5.dp)) {
                if (hasCaption) {
                    Text(
                        text = message.messageText,
                        style = bodyChat,
                        color = textColor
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
                    showTimeForAll = true,
                    modifier = Modifier.padding(top = if (hasCaption || hasFile) 2.dp else 0.dp)
                )
            }
        }
    }
}

/**
 * Footer metadata pesan — dua grup yang mengalir alami (FlowRow):
 *  - grup 1: [spark AI] [badge finansial]
 *  - grup 2: [indikator status] [waktu] [ikon diedit]
 * Normalnya satu baris; bila ruang tidak cukup (font besar, banyak anggota,
 * media sempit) grup 2 turun ke baris berikutnya — TIDAK ada yang dipaksa
 * tergencet/terpotong. Wrap-content (tidak fillMaxWidth) supaya bubble teks
 * tetap selebar isinya dan long-press tetap responsif.
 *
 * r1.7.3 (permintaan user): posisi footer disesuaikan jenis pesan:
 *  - [placeTimeAtStart] = true (bubble TEKS)   → pojok KIRI-bawah.
 *  - [placeTimeAtStart] = false (bubble GAMBAR) → pojok KANAN-bawah.
 */
@OptIn(ExperimentalLayoutApi::class)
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
    val editedLabel = stringResource(R.string.chat_edited)
    val hasMeta = isProcessing || (message.isFinancial && message.detectedAmount != null)
    val hasTimeBlock = isMe || showTimeForAll
    FlowRow(
        modifier = modifier.align(if (placeTimeAtStart) Alignment.Start else Alignment.End),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        if (hasMeta) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (isProcessing) {
                    AiProcessingSpark(
                        tint = timeColor,
                        iconSize = 11.dp,
                        modifier = Modifier.padding(end = 3.dp)
                    )
                }
                if (message.isFinancial && message.detectedAmount != null) {
                    FinancialBadge(
                        message = message,
                        onOpenTransaction = onOpenTransaction
                    )
                }
            }
        }
        if (hasTimeBlock) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                // A-L3: indikator status tetap hanya untuk pesan milik sendiri;
                // jam ikut tampil untuk pesan masuk saat showTimeForAll = true.
                if (isMe) {
                    // r1.7.3 (permintaan user): indikator status di KIRI waktu —
                    // [lingkaran] [waktu], konsisten untuk bubble teks & gambar.
                    MessageStatusIndicators(
                        delivery = delivery,
                        receiptStats = receiptStats,
                        tint = timeColor,
                        modifier = Modifier.padding(end = 2.dp)
                    )
                }
                Text(
                    text = timeDisplay,
                    style = MaterialTheme.typography.labelSmall,
                    color = timeColor
                )
                // r1.7.7: penanda "diedit" berupa ikon pensil kecil di samping
                // waktu — tidak menambah kata/lebar footer.
                if (message.editedAt != null) {
                    Spacer(modifier = Modifier.width(2.dp))
                    Icon(
                        imageVector = Icons.Rounded.Edit,
                        contentDescription = editedLabel,
                        tint = timeColor,
                        modifier = Modifier.size(10.dp)
                    )
                }
            }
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
        shape = RoundedCornerShape(6.dp),
        // B23: scrim dinaikkan ke ≥0.6 supaya jam terbaca di foto terang.
        color = Color.Black.copy(alpha = 0.68f),
        modifier = modifier
    ) {
        // A-M3: indikator status + jam dalam SATU Row & scrim yang sama —
        // belum ada status (delivery null) → Row tetap hanya berisi jam.
        Row(
            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            MessageStatusIndicators(
                delivery = delivery,
                receiptStats = receiptStats,
                tint = Color.White,
                modifier = Modifier.padding(end = 2.dp)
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
        horizontalArrangement = Arrangement.spacedBy(1.dp)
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
    iconSize: Dp = 11.dp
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
