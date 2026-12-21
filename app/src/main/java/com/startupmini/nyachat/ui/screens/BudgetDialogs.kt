package com.startupmini.nyachat.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Savings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.startupmini.nyachat.Constants
import com.startupmini.nyachat.R
import com.startupmini.nyachat.data.analytics.BudgetLevel
import com.startupmini.nyachat.data.analytics.BudgetProgress
import com.startupmini.nyachat.ui.theme.LocalSemanticColors
import java.text.NumberFormat

/**
 * Rekap v2: ringkasan kesehatan anggaran dalam satu pita ringkas di bawah kartu
 * saldo — menjawab pertanyaan akuntansi mental "masih boleh belanja berapa?"
 * tanpa membuka rincian. Ambang sama dengan [BudgetSectionCard]; tap membuka
 * rincian (lihat RekapScreen).
 */
@Composable
fun BudgetStatusStrip(
    progressList: List<BudgetProgress>,
    title: String,
    currencyFormat: NumberFormat,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (progressList.isEmpty()) return
    val semantic = LocalSemanticColors.current
    val exceededCount = progressList.count { it.level == BudgetLevel.EXCEEDED }
    val warningCount = progressList.count { it.level == BudgetLevel.WARNING }
    val level = when {
        exceededCount > 0 -> BudgetLevel.EXCEEDED
        warningCount > 0 -> BudgetLevel.WARNING
        else -> BudgetLevel.SAFE
    }
    val badgeColor = when (level) {
        BudgetLevel.SAFE -> semantic.income
        BudgetLevel.WARNING -> semantic.warning
        BudgetLevel.EXCEEDED -> semantic.expense
    }
    val badgeText = when {
        exceededCount > 0 -> stringResource(R.string.rekap_budget_badge_exceeded, exceededCount)
        warningCount > 0 -> stringResource(R.string.rekap_budget_badge_warning, warningCount)
        else -> stringResource(R.string.rekap_budget_badge_safe)
    }
    val totalLimit = progressList.sumOf { it.limitAmount }
    val totalSpent = progressList.sumOf { it.spentAmount }
    val usedFraction = if (totalLimit > 0.0) (totalSpent / totalLimit).toFloat().coerceIn(0f, 1f) else 0f
    val openLabel = stringResource(R.string.rekap_budget_strip_open)

    Card(
        shape = RoundedCornerShape(Constants.Ui.CORNER_L.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("budget_status_strip")
                .clickable(
                    role = Role.Button,
                    onClickLabel = openLabel,
                    onClick = onClick
                )
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Savings,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f),
                    modifier = Modifier.size(20.dp)
                )
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Surface(
                    color = badgeColor.copy(alpha = 0.12f),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text(
                        text = badgeText,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = badgeColor,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
                Icon(
                    imageVector = Icons.Rounded.ChevronRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
            }
            LinearProgressIndicator(
                progress = { usedFraction },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(3.dp)),
                color = badgeColor,
                trackColor = MaterialTheme.colorScheme.surfaceVariant
            )
            Text(
                text = stringResource(
                    R.string.rekap_budget_used,
                    currencyFormat.format(totalSpent),
                    currencyFormat.format(totalLimit)
                ),
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/** Kartu ringkasan anggaran bulanan per kategori di layar Rekap (FASE 3.1). */
@Composable
fun BudgetSectionCard(
    progressList: List<BudgetProgress>,
    currencyFormat: NumberFormat,
    onAddBudget: () -> Unit,
    onEditBudget: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val semantic = LocalSemanticColors.current
    Card(
        shape = RoundedCornerShape(Constants.Ui.CORNER_XL.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        modifier = modifier
            .fillMaxWidth()
            .testTag("budget_section_card")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Rounded.Savings,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f),
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.budget_section_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f),
                        fontWeight = FontWeight.Medium
                    )
                }
                if (progressList.isEmpty()) {
                    TextButton(onClick = onAddBudget) {
                        Text(stringResource(R.string.budget_action_add))
                    }
                }
            }

            if (progressList.isEmpty()) {
                Text(
                    text = stringResource(R.string.budget_empty_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                progressList.forEach { p ->
                    val barColor = when (p.level) {
                        BudgetLevel.SAFE -> semantic.income
                        BudgetLevel.WARNING -> semantic.warning
                        BudgetLevel.EXCEEDED -> semantic.expense
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { onEditBudget(p.category) }
                            .padding(vertical = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = p.category,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = stringResource(
                                    if (p.level == BudgetLevel.EXCEEDED) {
                                        R.string.budget_percent_exceeded
                                    } else {
                                        R.string.budget_percent_used
                                    },
                                    p.percentUsed.toInt()
                                ),
                                style = MaterialTheme.typography.labelMedium,
                                color = barColor,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(8.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(
                                        (p.percentUsed / 100.0).toFloat().coerceIn(0f, 1f)
                                    )
                                    .height(8.dp)
                                    .background(barColor)
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = stringResource(
                                    R.string.budget_spent_of_limit,
                                    currencyFormat.format(p.spentAmount),
                                    currencyFormat.format(p.limitAmount)
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (p.level == BudgetLevel.EXCEEDED) {
                                Text(
                                    text = stringResource(R.string.budget_status_exceeded),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = semantic.expense,
                                    fontWeight = FontWeight.SemiBold
                                )
                            } else if (p.level == BudgetLevel.WARNING) {
                                Text(
                                    text = stringResource(R.string.budget_status_warning),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = semantic.warning,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Dialog tambah/ubah anggaran satu kategori. Kategori dipilih dari daftar
 * kategori pengeluaran valid; nominal & ambang peringatan divalidasi.
 */
@Composable
fun BudgetEditDialog(
    categories: List<String> = Constants.Categories.EXPENSE_ALL,
    initialCategory: String? = null,
    initialAmount: Double? = null,
    initialThreshold: Int = 80,
    onDismiss: () -> Unit,
    onSave: (String, Double, Int) -> Unit,
    onDelete: (() -> Unit)? = null
) {
    val isEdit = initialCategory != null
    var selectedCategory by remember(initialCategory) {
        mutableStateOf(initialCategory ?: categories.firstOrNull().orEmpty())
    }
    var categoryMenuOpen by remember { mutableStateOf(false) }
    var amountText by remember(initialAmount) {
        mutableStateOf(initialAmount?.toLong()?.toString() ?: "")
    }
    var thresholdText by remember(initialThreshold) {
        mutableStateOf(initialThreshold.coerceIn(1, 100).toString())
    }
    val amount = amountText.toDoubleOrNull()
    val threshold = thresholdText.toIntOrNull()?.coerceIn(1, 100)
    val valid = selectedCategory.isNotBlank() && amount != null && amount > 0.0 && threshold != null

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                stringResource(
                    if (isEdit) R.string.budget_dialog_title_edit else R.string.budget_dialog_title_add
                )
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (!isEdit) {
                    Text(
                        text = stringResource(R.string.budget_dialog_category_label),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Box {
                        OutlinedButton(
                            onClick = { categoryMenuOpen = true },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = selectedCategory.ifBlank {
                                    stringResource(R.string.budget_dialog_category_placeholder)
                                },
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Icon(
                                imageVector = Icons.Rounded.ArrowDropDown,
                                contentDescription = null
                            )
                        }
                        DropdownMenu(
                            expanded = categoryMenuOpen,
                            onDismissRequest = { categoryMenuOpen = false }
                        ) {
                            categories.forEach { cat ->
                                DropdownMenuItem(
                                    text = { Text(cat) },
                                    onClick = {
                                        selectedCategory = cat
                                        categoryMenuOpen = false
                                    }
                                )
                            }
                        }
                    }
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(LocalSemanticColors.current.expense)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = selectedCategory,
                            style = MaterialTheme.typography.titleSmall
                        )
                    }
                }

                OutlinedTextField(
                    value = amountText,
                    onValueChange = { input -> amountText = input.filter { it.isDigit() } },
                    label = { Text(stringResource(R.string.budget_dialog_limit_label)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = thresholdText,
                    onValueChange = { input ->
                        thresholdText = input.filter { it.isDigit() }.take(3)
                    },
                    label = { Text(stringResource(R.string.budget_dialog_threshold_label)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    text = stringResource(R.string.budget_dialog_threshold_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val a = amount
                    val t = threshold
                    if (valid && a != null && t != null) {
                        onSave(selectedCategory, a, t)
                    }
                },
                enabled = valid
            ) {
                Text(stringResource(R.string.action_save))
            }
        },
        dismissButton = {
            Row {
                if (onDelete != null) {
                    TextButton(onClick = onDelete) {
                        Text(
                            text = stringResource(R.string.action_delete),
                            color = LocalSemanticColors.current.expense
                        )
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        }
    )
}
