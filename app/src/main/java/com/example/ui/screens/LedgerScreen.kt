package com.example.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.model.CurrencyOption
import com.example.data.model.TransactionItem
import com.example.data.model.TransactionType
import com.example.data.model.UiState
import com.example.ui.components.DeleteConfirmDialog
import com.example.ui.components.EmptyLedgerCard
import com.example.ui.components.TransactionRowCard
import com.example.ui.components.formatMoney
import com.example.ui.theme.ExpenseRed
import com.example.ui.theme.IncomeGreen

@Composable
fun LedgerScreen(
    transactionsState: UiState<List<TransactionItem>>,
    currency: CurrencyOption,
    onAddClick: () -> Unit,
    onEditTransaction: (TransactionItem) -> Unit,
    onDeleteTransaction: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    var searchQuery by remember { mutableStateOf("") }
    var selectedTypeFilter by remember { mutableStateOf<TransactionType?>(null) }
    var pendingDeleteItem by remember { mutableStateOf<TransactionItem?>(null) }

    val allItems = (transactionsState as? UiState.Success)?.data.orEmpty()
    val filteredItems by remember(allItems, searchQuery, selectedTypeFilter) {
        derivedStateOf {
            allItems.filter { item ->
                val matchesType = selectedTypeFilter == null || item.typeEnum == selectedTypeFilter
                val q = searchQuery.trim()
                val matchesQuery = q.isEmpty() ||
                    item.title.contains(q, ignoreCase = true) ||
                    item.categoryEnum.labelAr.contains(q, ignoreCase = true) ||
                    (item.partyName?.contains(q, ignoreCase = true) == true) ||
                    (item.invoiceNumber?.contains(q, ignoreCase = true) == true) ||
                    (item.notes?.contains(q, ignoreCase = true) == true)
                matchesType && matchesQuery
            }
        }
    }

    val filteredIncome = remember(filteredItems) {
        filteredItems.filter { it.typeEnum == TransactionType.INCOME }.sumOf { it.amount }
    }
    val filteredExpense = remember(filteredItems) {
        filteredItems.filter { it.typeEnum == TransactionType.EXPENSE }.sumOf { it.amount }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 18.dp, vertical = 14.dp)
    ) {
        Text(
            text = "دفتر القيود والفواتير",
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onBackground
        )
        Spacer(Modifier.height(12.dp))

        OutlinedTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            placeholder = { Text("ابحث بالوصف، المورد، رقم الفاتورة، أو التصنيف…") },
            leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = "بحث") },
            trailingIcon = {
                if (searchQuery.isNotEmpty()) {
                    IconButton(onClick = { searchQuery = "" }) {
                        Icon(Icons.Outlined.Close, contentDescription = "مسح البحث")
                    }
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("ledger_search_input")
        )

        Spacer(Modifier.height(10.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilterChip(
                selected = selectedTypeFilter == null,
                onClick = { selectedTypeFilter = null },
                label = { Text("الكل (${allItems.size})") },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = MaterialTheme.colorScheme.primary,
                    selectedLabelColor = MaterialTheme.colorScheme.onPrimary
                ),
                modifier = Modifier.testTag("ledger_filter_all")
            )
            FilterChip(
                selected = selectedTypeFilter == TransactionType.INCOME,
                onClick = { selectedTypeFilter = TransactionType.INCOME },
                label = { Text("إيرادات") },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = IncomeGreen,
                    selectedLabelColor = MaterialTheme.colorScheme.onPrimary
                ),
                modifier = Modifier.testTag("ledger_filter_income")
            )
            FilterChip(
                selected = selectedTypeFilter == TransactionType.EXPENSE,
                onClick = { selectedTypeFilter = TransactionType.EXPENSE },
                label = { Text("مصاريف") },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = ExpenseRed,
                    selectedLabelColor = MaterialTheme.colorScheme.onPrimary
                ),
                modifier = Modifier.testTag("ledger_filter_expense")
            )
        }

        if (filteredItems.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "إيراد: ${formatMoney(filteredIncome, currency)}",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = IncomeGreen
                    )
                    Text(
                        text = "مصروف: ${formatMoney(filteredExpense, currency)}",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = ExpenseRed
                    )
                }
            }
        }

        Spacer(Modifier.height(12.dp))

        when (transactionsState) {
            is UiState.Loading -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }
            is UiState.Error -> {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = transactionsState.message,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }
            is UiState.Success -> {
                if (filteredItems.isEmpty()) {
                    EmptyLedgerCard(
                        title = if (allItems.isEmpty()) "لا توجد قيود مسجلة بعد" else "لا توجد نتائج مطابقة",
                        subtitle = if (allItems.isEmpty()) {
                            "ابدأ بتسجيل مبيعاتك ومصاريفك وفواتيرك يدوياً أو عبر الذكاء الاصطناعي"
                        } else {
                            "جرّب تغيير كلمات البحث أو إزالة الفلتر"
                        },
                        onAddClick = onAddClick
                    )
                } else {
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        contentPadding = PaddingValues(bottom = 96.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(filteredItems, key = { it.id }) { item ->
                            TransactionRowCard(
                                item = item,
                                currency = currency,
                                onClick = { onEditTransaction(item) },
                                onDelete = { pendingDeleteItem = item }
                            )
                        }
                    }
                }
            }
        }
    }

    pendingDeleteItem?.let { item ->
        DeleteConfirmDialog(
            title = "حذف القيد",
            message = "هل أنت متأكد من حذف \"${item.title}\" نهائياً من الدفتر؟",
            onConfirm = {
                onDeleteTransaction(item.id)
                pendingDeleteItem = null
            },
            onDismiss = { pendingDeleteItem = null }
        )
    }
}
