package com.startupmini.nyachat.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.startupmini.nyachat.Constants
import com.startupmini.nyachat.R
import com.startupmini.nyachat.data.analytics.RecurringSchedule
import com.startupmini.nyachat.data.local.RecurringRule
import com.startupmini.nyachat.ui.theme.LocalSemanticColors
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Draf aturan berulang dari dialog UI → ViewModel/Repository. */
data class RecurringDraft(
    val cloudId: String?,
    val title: String,
    val type: String,
    val category: String,
    val amount: Double,
    val cadence: String,
    val dayOfCycle: Int,
    val autoPost: Boolean,
    val isActive: Boolean
)

@Composable
fun RecurringSectionCard(
    rules: List<RecurringRule>,
    currencyFormat: NumberFormat,
    onAddRule: () -> Unit,
    onEditRule: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val semantic = LocalSemanticColors.current
    val dateFmt = remember { SimpleDateFormat("d MMM yyyy", Locale.forLanguageTag("id-ID")) }
    val weekdays = stringArrayResource(R.array.recurring_weekdays)
    Card(
        shape = RoundedCornerShape(Constants.Ui.CORNER_XL.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        modifier = modifier
            .fillMaxWidth()
            .testTag("recurring_section_card")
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
                        imageVector = Icons.Rounded.Repeat,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f),
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.recurring_section_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f),
                        fontWeight = FontWeight.Medium
                    )
                }
                TextButton(onClick = onAddRule) {
                    Text(stringResource(R.string.recurring_action_add))
                }
            }

            if (rules.isEmpty()) {
                Text(
                    text = stringResource(R.string.recurring_empty_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                rules.forEach { rule ->
                    val isIncome = rule.type == Constants.TransactionTypes.INCOME
                    val amountColor = if (isIncome) semantic.income else semantic.expense
                    val sign = if (isIncome) "+" else "-"
                    val scheduleText = if (rule.cadence == RecurringSchedule.MONTHLY) {
                        stringResource(R.string.recurring_schedule_monthly, rule.dayOfCycle)
                    } else {
                        stringResource(
                            R.string.recurring_schedule_weekly,
                            weekdays.getOrElse(rule.dayOfCycle - 1) { weekdays.first() }
                        )
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .alpha(if (rule.isActive) 1f else 0.55f)
                            .clickable { onEditRule(rule.cloudId) }
                            .padding(vertical = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = rule.title,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "$sign${currencyFormat.format(rule.amount)}",
                                style = MaterialTheme.typography.bodyMedium,
                                color = amountColor,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "$scheduleText · ${rule.category}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            val nextText = if (!rule.isActive) {
                                stringResource(R.string.recurring_status_inactive)
                            } else {
                                stringResource(
                                    R.string.recurring_next_run,
                                    dateFmt.format(Date(rule.nextRunAt))
                                )
                            }
                            Text(
                                text = nextText,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun RecurringEditDialog(
    initial: RecurringRule? = null,
    onDismiss: () -> Unit,
    onSave: (RecurringDraft) -> Unit,
    onDelete: (() -> Unit)? = null
) {
    val isEdit = initial != null
    val semantic = LocalSemanticColors.current
    val weekdays = stringArrayResource(R.array.recurring_weekdays)
    var title by remember(initial?.cloudId) { mutableStateOf(initial?.title ?: "") }
    var amountText by remember(initial?.cloudId) {
        mutableStateOf(initial?.amount?.toLong()?.toString() ?: "")
    }
    var type by remember(initial?.cloudId) {
        mutableStateOf(initial?.type ?: Constants.TransactionTypes.EXPENSE)
    }
    var category by remember(initial?.cloudId) {
        mutableStateOf(
            initial?.category ?: if (type == Constants.TransactionTypes.INCOME) {
                Constants.Categories.INCOME_ALL.first()
            } else {
                Constants.Categories.EXPENSE_ALL.first()
            }
        )
    }
    var cadence by remember(initial?.cloudId) {
        mutableStateOf(initial?.cadence ?: RecurringSchedule.MONTHLY)
    }
    var dayOfCycle by remember(initial?.cloudId) {
        mutableStateOf(
            initial?.dayOfCycle ?: java.util.Calendar.getInstance().get(java.util.Calendar.DAY_OF_MONTH)
        )
    }
    var dayText by remember(initial?.cloudId) {
        mutableStateOf(
            (initial?.dayOfCycle ?: java.util.Calendar.getInstance()
                .get(java.util.Calendar.DAY_OF_MONTH)).toString()
        )
    }
    var autoPost by remember(initial?.cloudId) { mutableStateOf(initial?.autoPost ?: true) }
    var isActive by remember(initial?.cloudId) { mutableStateOf(initial?.isActive ?: true) }

    val categories = if (type == Constants.TransactionTypes.INCOME) {
        Constants.Categories.INCOME_ALL
    } else {
        Constants.Categories.EXPENSE_ALL
    }
    val amount = amountText.toDoubleOrNull()
    val monthlyDay = dayText.toIntOrNull()?.takeIf { it in 1..31 }
    val valid = title.isNotBlank() && amount != null && amount > 0.0 && category.isNotBlank() &&
        (cadence == RecurringSchedule.WEEKLY || monthlyDay != null)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                stringResource(
                    if (isEdit) R.string.recurring_dialog_title_edit
                    else R.string.recurring_dialog_title_add
                )
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it.take(120) },
                    label = { Text(stringResource(R.string.recurring_dialog_title_label)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = amountText,
                    onValueChange = { input -> amountText = input.filter { it.isDigit() } },
                    label = { Text(stringResource(R.string.recurring_dialog_amount_label)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth()
                )

                Text(
                    text = stringResource(R.string.recurring_dialog_type_label),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val isExpense = type == Constants.TransactionTypes.EXPENSE
                    OutlinedButton(
                        onClick = {
                            type = Constants.TransactionTypes.EXPENSE
                            if (category !in Constants.Categories.EXPENSE_ALL) {
                                category = Constants.Categories.EXPENSE_ALL.first()
                            }
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            text = stringResource(R.string.type_expense),
                            color = if (isExpense) semantic.expense else MaterialTheme.colorScheme.onSurface
                        )
                    }
                    OutlinedButton(
                        onClick = {
                            type = Constants.TransactionTypes.INCOME
                            if (category !in Constants.Categories.INCOME_ALL) {
                                category = Constants.Categories.INCOME_ALL.first()
                            }
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            text = stringResource(R.string.type_income),
                            color = if (!isExpense) semantic.income else MaterialTheme.colorScheme.onSurface
                        )
                    }
                }

                DropdownField(
                    label = stringResource(R.string.recurring_dialog_category_label),
                    selected = category,
                    options = categories,
                    optionLabel = { it },
                    onSelect = { category = it }
                )
                DropdownField(
                    label = stringResource(R.string.recurring_dialog_cadence_label),
                    selected = stringResource(
                        if (cadence == RecurringSchedule.WEEKLY) R.string.recurring_cadence_weekly
                        else R.string.recurring_cadence_monthly
                    ),
                    options = listOf(RecurringSchedule.MONTHLY, RecurringSchedule.WEEKLY),
                    optionLabel = {
                        if (it == RecurringSchedule.WEEKLY) {
                            stringResource(R.string.recurring_cadence_weekly)
                        } else {
                            stringResource(R.string.recurring_cadence_monthly)
                        }
                    },
                    onSelect = { selected ->
                        cadence = selected
                        if (selected == RecurringSchedule.WEEKLY) {
                            dayOfCycle = dayOfCycle.coerceIn(1, 7)
                        }
                    }
                )

                if (cadence == RecurringSchedule.WEEKLY) {
                    DropdownField(
                        label = stringResource(R.string.recurring_dialog_day_weekly_label),
                        selected = weekdays.getOrElse(dayOfCycle.coerceIn(1, 7) - 1) { weekdays.first() },
                        options = (1..7).map { it.toString() },
                        optionLabel = { day -> weekdays[day.toInt() - 1] },
                        onSelect = { day -> dayOfCycle = day.toInt() }
                    )
                } else {
                    OutlinedTextField(
                        value = dayText,
                        onValueChange = { input ->
                            dayText = input.filter { it.isDigit() }.take(2)
                            dayText.toIntOrNull()?.takeIf { it in 1..31 }?.let { dayOfCycle = it }
                        },
                        label = { Text(stringResource(R.string.recurring_dialog_day_monthly_label)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = stringResource(R.string.recurring_dialog_auto_post),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f)
                    )
                    Switch(checked = autoPost, onCheckedChange = { autoPost = it })
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = stringResource(R.string.recurring_dialog_active),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f)
                    )
                    Switch(checked = isActive, onCheckedChange = { isActive = it })
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val a = amount
                    val day = if (cadence == RecurringSchedule.WEEKLY) {
                        dayOfCycle.coerceIn(1, 7)
                    } else {
                        monthlyDay
                    }
                    if (valid && a != null && day != null) {
                        onSave(
                            RecurringDraft(
                                cloudId = initial?.cloudId,
                                title = title.trim(),
                                type = type,
                                category = category,
                                amount = a,
                                cadence = cadence,
                                dayOfCycle = day,
                                autoPost = autoPost,
                                isActive = isActive
                            )
                        )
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
                            color = semantic.expense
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

/** Dropdown sederhana berbentuk OutlinedButton + DropdownMenu (konsisten dialog lain). */
@Composable
private fun DropdownField(
    label: String,
    selected: String,
    options: List<String>,
    optionLabel: @Composable (String) -> String,
    onSelect: (String) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    Column {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Box(modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(
                onClick = { expanded = true },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = selected.ifBlank { "-" },
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Icon(imageVector = Icons.Rounded.ArrowDropDown, contentDescription = null)
            }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                options.forEach { option ->
                    DropdownMenuItem(
                        text = { Text(optionLabel(option)) },
                        onClick = {
                            expanded = false
                            onSelect(option)
                        }
                    )
                }
            }
        }
    }
}
