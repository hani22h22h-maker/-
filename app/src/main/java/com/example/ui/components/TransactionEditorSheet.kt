package com.example.ui.components

import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.DocumentScanner
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.data.model.AiTaskState
import com.example.data.model.CurrencyOption
import com.example.data.model.EntrySource
import com.example.data.model.ParsedTransactionDraft
import com.example.data.model.PaymentMethod
import com.example.data.model.TransactionCategory
import com.example.data.model.TransactionItem
import com.example.data.model.TransactionType

enum class EditorLaunchMode {
    MANUAL, AI_TEXT, AI_RECEIPT
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TransactionEditorSheet(
    existing: TransactionItem?,
    launchMode: EditorLaunchMode,
    currency: CurrencyOption,
    parseDraftState: AiTaskState<ParsedTransactionDraft>,
    isSaving: Boolean,
    onParseText: (String) -> Unit,
    onParseReceiptBitmap: (android.graphics.Bitmap) -> Unit,
    onResetParseState: () -> Unit,
    onSave: (
        existingId: String?,
        title: String,
        amount: Double,
        taxAmount: Double?,
        type: TransactionType,
        category: TransactionCategory,
        paymentMethod: PaymentMethod,
        partyName: String?,
        invoiceNumber: String?,
        notes: String?,
        entrySource: EntrySource,
        transactionDateMillis: Long
    ) -> Unit,
    onDelete: ((String) -> Unit)?,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var title by remember(existing) { mutableStateOf(existing?.title.orEmpty()) }
    var amountText by remember(existing) {
        mutableStateOf(existing?.amount?.let { if (it % 1.0 == 0.0) it.toLong().toString() else it.toString() }.orEmpty())
    }
    var taxText by remember(existing) {
        mutableStateOf(existing?.taxAmount?.let { if (it % 1.0 == 0.0) it.toLong().toString() else it.toString() }.orEmpty())
    }
    var type by remember(existing) { mutableStateOf(existing?.typeEnum ?: TransactionType.EXPENSE) }
    var category by remember(existing) {
        mutableStateOf(existing?.categoryEnum ?: TransactionCategory.SUPPLIES)
    }
    var paymentMethod by remember(existing) {
        mutableStateOf(existing?.paymentMethodEnum ?: PaymentMethod.CASH)
    }
    var partyName by remember(existing) { mutableStateOf(existing?.partyName.orEmpty()) }
    var invoiceNumber by remember(existing) { mutableStateOf(existing?.invoiceNumber.orEmpty()) }
    var notes by remember(existing) { mutableStateOf(existing?.notes.orEmpty()) }
    var entrySource by remember(existing) { mutableStateOf(existing?.entrySourceEnum ?: EntrySource.MANUAL) }
    var dateMillis by remember(existing) { mutableLongStateOf(existing?.transactionDateMillis ?: System.currentTimeMillis()) }

    var smartText by remember { mutableStateOf("") }
    var aiBannerNote by remember { mutableStateOf<String?>(null) }
    var validationError by remember { mutableStateOf<String?>(null) }
    var showDatePicker by remember { mutableStateOf(false) }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri: Uri? ->
        if (uri != null) {
            try {
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    val bitmap = BitmapFactory.decodeStream(stream)
                    if (bitmap != null) {
                        onParseReceiptBitmap(bitmap)
                    } else {
                        validationError = "تعذر فتح صورة الفاتورة المختارة."
                    }
                }
            } catch (e: Exception) {
                validationError = e.localizedMessage ?: "حدث خطأ أثناء قراءة الصورة."
            }
        }
    }

    // Auto-launch photo picker once if opened directly in AI_RECEIPT mode
    LaunchedEffect(launchMode, existing) {
        if (existing == null && launchMode == EditorLaunchMode.AI_RECEIPT) {
            photoPickerLauncher.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
            )
        }
    }

    // Apply parsed AI draft into form fields when ready
    LaunchedEffect(parseDraftState) {
        if (parseDraftState is AiTaskState.Success) {
            val draft = parseDraftState.data
            title = draft.title
            amountText = draft.amount?.let { if (it % 1.0 == 0.0) it.toLong().toString() else String.format(java.util.Locale.US, "%.2f", it) }.orEmpty()
            taxText = draft.taxAmount?.let { if (it % 1.0 == 0.0) it.toLong().toString() else String.format(java.util.Locale.US, "%.2f", it) }.orEmpty()
            type = draft.type
            category = draft.category
            paymentMethod = draft.paymentMethod
            if (draft.partyName.isNotBlank()) partyName = draft.partyName
            if (draft.invoiceNumber.isNotBlank()) invoiceNumber = draft.invoiceNumber
            if (draft.notes.isNotBlank()) notes = draft.notes
            entrySource = draft.entrySource
            aiBannerNote = draft.confidenceNote.ifBlank { "تم استخراج البيانات تلقائياً — راجعها ثم اضغط حفظ." }
            validationError = null
            onResetParseState()
        }
    }

    // Keep category compatible when user toggles INCOME <-> EXPENSE
    val availableCategories = remember(type) { TransactionCategory.forType(type) }
    LaunchedEffect(type) {
        if (category.type != type) {
            category = availableCategories.first()
        }
    }

    ModalBottomSheet(
        onDismissRequest = {
            onResetParseState()
            onDismiss()
        },
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = if (existing == null) "تسجيل قيد محاسبي" else "تعديل القيد المحاسبي",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                Row {
                    if (existing != null && onDelete != null) {
                        IconButton(
                            onClick = { onDelete(existing.id) },
                            modifier = Modifier.testTag("sheet_delete_button")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.DeleteOutline,
                                contentDescription = "حذف القيد",
                                tint = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                    IconButton(onClick = {
                        onResetParseState()
                        onDismiss()
                    }) {
                        Icon(Icons.Outlined.Close, contentDescription = "إغلاق")
                    }
                }
            }

            // AI Assistant Quick Capture Box (only when creating new entry)
            if (existing == null) {
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f),
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Outlined.AutoAwesome,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "الإدخال بالذكاء الاصطناعي",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                        }

                        OutlinedTextField(
                            value = smartText,
                            onValueChange = { smartText = it.take(300) },
                            placeholder = {
                                Text("مثال: اشتريت مستلزمات مكتبية بمبلغ 240 ريال شاملة ضريبة 31.3")
                            },
                            maxLines = 3,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("ai_smart_text_input")
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = { onParseText(smartText) },
                                enabled = parseDraftState !is AiTaskState.Loading,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("ai_parse_text_button")
                            ) {
                                if (parseDraftState is AiTaskState.Loading) {
                                    CircularProgressIndicator(
                                        color = MaterialTheme.colorScheme.onPrimary,
                                        strokeWidth = 2.dp,
                                        modifier = Modifier.size(18.dp)
                                    )
                                } else {
                                    Icon(Icons.Outlined.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("تحليل النص")
                                }
                            }
                            OutlinedButton(
                                onClick = {
                                    photoPickerLauncher.launch(
                                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                    )
                                },
                                enabled = parseDraftState !is AiTaskState.Loading,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("ai_scan_receipt_button")
                            ) {
                                Icon(Icons.Outlined.DocumentScanner, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("مسح فاتورة")
                            }
                        }

                        AnimatedVisibility(visible = parseDraftState is AiTaskState.Error) {
                            val errMsg = (parseDraftState as? AiTaskState.Error)?.message.orEmpty()
                            Text(
                                text = errMsg,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
            }

            AnimatedVisibility(visible = aiBannerNote != null) {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.CheckCircle,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = aiBannerNote.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                }
            }

            // Transaction Type Toggle
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                TransactionType.entries.forEachIndexed { index, option ->
                    SegmentedButton(
                        selected = type == option,
                        onClick = { type = option },
                        shape = SegmentedButtonDefaults.itemShape(
                            index = index,
                            count = TransactionType.entries.size
                        ),
                        modifier = Modifier.testTag("type_${option.name.lowercase()}_button")
                    ) {
                        Text(option.labelAr, style = MaterialTheme.typography.labelLarge)
                    }
                }
            }

            // Title & Amounts
            OutlinedTextField(
                value = title,
                onValueChange = { title = it.take(160); validationError = null },
                label = { Text("وصف العملية *") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("tx_title_input")
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = amountText,
                    onValueChange = { input ->
                        if (input.isEmpty() || input.matches(Regex("^\\d*\\.?\\d{0,2}$"))) {
                            amountText = input
                            validationError = null
                        }
                    },
                    label = { Text("المبلغ (${currency.symbolAr}) *") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .weight(1.3f)
                        .testTag("tx_amount_input")
                )
                OutlinedTextField(
                    value = taxText,
                    onValueChange = { input ->
                        if (input.isEmpty() || input.matches(Regex("^\\d*\\.?\\d{0,2}$"))) {
                            taxText = input
                        }
                    },
                    label = { Text("الضريبة (اختياري)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.weight(1f)
                )
            }

            // Category Chips
            Text(
                text = "التصنيف المحاسبي",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                availableCategories.forEach { cat ->
                    FilterChip(
                        selected = category == cat,
                        onClick = { category = cat },
                        leadingIcon = {
                            Icon(cat.icon, contentDescription = null, modifier = Modifier.size(16.dp))
                        },
                        label = { Text(cat.labelAr) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedLabelColor = MaterialTheme.colorScheme.primary,
                            selectedLeadingIconColor = MaterialTheme.colorScheme.primary
                        )
                    )
                }
            }

            // Payment Method
            Text(
                text = "طريقة الدفع",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                PaymentMethod.entries.forEach { pm ->
                    FilterChip(
                        selected = paymentMethod == pm,
                        onClick = { paymentMethod = pm },
                        leadingIcon = {
                            Icon(pm.icon, contentDescription = null, modifier = Modifier.size(16.dp))
                        },
                        label = { Text(pm.labelAr) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedLabelColor = MaterialTheme.colorScheme.primary,
                            selectedLeadingIconColor = MaterialTheme.colorScheme.primary
                        )
                    )
                }
            }

            // Date selector
            OutlinedButton(
                onClick = { showDatePicker = true },
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
            ) {
                Icon(Icons.Outlined.CalendarMonth, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("تاريخ العملية: ${formatDateAr(dateMillis)}")
            }

            // Party & Invoice number
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = partyName,
                    onValueChange = { partyName = it.take(120) },
                    label = { Text(if (type == TransactionType.INCOME) "العميل" else "المورد / المتجر") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.weight(1.2f)
                )
                OutlinedTextField(
                    value = invoiceNumber,
                    onValueChange = { invoiceNumber = it.take(64) },
                    label = { Text("رقم الفاتورة") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.weight(1f)
                )
            }

            OutlinedTextField(
                value = notes,
                onValueChange = { notes = it.take(500) },
                label = { Text("ملاحظات (اختياري)") },
                maxLines = 3,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            )

            AnimatedVisibility(visible = validationError != null) {
                Text(
                    text = validationError.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }

            Button(
                onClick = {
                    val cleanTitle = title.trim()
                    val amount = amountText.toDoubleOrNull()
                    val tax = taxText.takeIf { it.isNotBlank() }?.toDoubleOrNull()
                    when {
                        cleanTitle.isEmpty() -> validationError = "يرجى إدخال وصف العملية."
                        amount == null || amount < 0.01 -> validationError = "يرجى إدخال مبلغ صحيح أكبر من صفر."
                        amount > 100_000_000.0 -> validationError = "المبلغ يتجاوز الحد المسموح."
                        tax != null && tax < 0.0 -> validationError = "الضريبة لا يمكن أن تكون سالبة."
                        else -> {
                            onSave(
                                existing?.id,
                                cleanTitle,
                                amount,
                                tax,
                                type,
                                category,
                                paymentMethod,
                                partyName.trim().takeIf { it.isNotEmpty() },
                                invoiceNumber.trim().takeIf { it.isNotEmpty() },
                                notes.trim().takeIf { it.isNotEmpty() },
                                entrySource,
                                dateMillis
                            )
                        }
                    }
                },
                enabled = !isSaving,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
                    .testTag("save_transaction_button")
            ) {
                if (isSaving) {
                    CircularProgressIndicator(
                        color = MaterialTheme.colorScheme.onPrimary,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                }
                Text(
                    text = if (existing == null) "حفظ القيد في الدفتر" else "حفظ التعديلات",
                    style = MaterialTheme.typography.labelLarge
                )
            }
        }
    }

    if (showDatePicker) {
        val pickerState = rememberDatePickerState(initialSelectedDateMillis = dateMillis)
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(onClick = {
                    pickerState.selectedDateMillis?.let { dateMillis = it }
                    showDatePicker = false
                }) { Text("تأكيد") }
            },
            dismissButton = {
                TextButton(onClick = { showDatePicker = false }) { Text("إلغاء") }
            }
        ) {
            DatePicker(state = pickerState)
        }
    }
}
