package com.example.data.model

import androidx.annotation.Keep
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountBalance
import androidx.compose.material.icons.outlined.AccountBalanceWallet
import androidx.compose.material.icons.outlined.AttachMoney
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Campaign
import androidx.compose.material.icons.outlined.CreditCard
import androidx.compose.material.icons.outlined.DirectionsCar
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.HomeWork
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.LaptopMac
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.Payments
import androidx.compose.material.icons.outlined.ReceiptLong
import androidx.compose.material.icons.outlined.Restaurant
import androidx.compose.material.icons.outlined.Storefront
import androidx.compose.material.icons.outlined.TrendingUp
import androidx.compose.material.icons.outlined.WorkOutline
import androidx.compose.ui.graphics.vector.ImageVector
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

enum class TransactionType(val labelAr: String) {
    INCOME("إيراد"),
    EXPENSE("مصروف");

    companion object {
        fun safeValueOf(raw: String?): TransactionType =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: EXPENSE
    }
}

enum class TransactionCategory(
    val labelAr: String,
    val type: TransactionType,
    val icon: ImageVector
) {
    // Income
    SALES("مبيعات", TransactionType.INCOME, Icons.Outlined.Storefront),
    SERVICES("خدمات", TransactionType.INCOME, Icons.Outlined.WorkOutline),
    SALARY("راتب / دخل", TransactionType.INCOME, Icons.Outlined.Payments),
    INVESTMENT("استثمار", TransactionType.INCOME, Icons.Outlined.TrendingUp),
    OTHER_INCOME("إيرادات أخرى", TransactionType.INCOME, Icons.Outlined.AttachMoney),

    // Expense
    RENT("إيجار", TransactionType.EXPENSE, Icons.Outlined.HomeWork),
    UTILITIES("فواتير ومرافق", TransactionType.EXPENSE, Icons.Outlined.Bolt),
    SALARIES_PAID("رواتب وأجور", TransactionType.EXPENSE, Icons.Outlined.Groups),
    SUPPLIES("مستلزمات ومشتريات", TransactionType.EXPENSE, Icons.Outlined.Inventory2),
    MARKETING("تسويق وإعلان", TransactionType.EXPENSE, Icons.Outlined.Campaign),
    TRANSPORT("نقل ومواصلات", TransactionType.EXPENSE, Icons.Outlined.DirectionsCar),
    FOOD("طعام وضيافة", TransactionType.EXPENSE, Icons.Outlined.Restaurant),
    TAXES("ضرائب ورسوم", TransactionType.EXPENSE, Icons.Outlined.ReceiptLong),
    MAINTENANCE("صيانة", TransactionType.EXPENSE, Icons.Outlined.Build),
    SOFTWARE("برامج واشتراكات", TransactionType.EXPENSE, Icons.Outlined.LaptopMac),
    OTHER_EXPENSE("مصاريف أخرى", TransactionType.EXPENSE, Icons.Outlined.MoreHoriz);

    companion object {
        fun forType(type: TransactionType): List<TransactionCategory> =
            entries.filter { it.type == type }

        fun safeValueOf(raw: String?, fallbackType: TransactionType = TransactionType.EXPENSE): TransactionCategory =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) }
                ?: if (fallbackType == TransactionType.INCOME) OTHER_INCOME else OTHER_EXPENSE
    }
}

enum class PaymentMethod(val labelAr: String, val icon: ImageVector) {
    CASH("نقداً", Icons.Outlined.Payments),
    CARD("بطاقة", Icons.Outlined.CreditCard),
    BANK_TRANSFER("تحويل بنكي", Icons.Outlined.AccountBalance),
    WALLET("محفظة إلكترونية", Icons.Outlined.AccountBalanceWallet);

    companion object {
        fun safeValueOf(raw: String?): PaymentMethod =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: CASH
    }
}

enum class EntrySource(val labelAr: String) {
    MANUAL("إدخال يدوي"),
    AI_TEXT("تحليل نص ذكي"),
    AI_RECEIPT("مسح فاتورة ذكي");

    companion object {
        fun safeValueOf(raw: String?): EntrySource =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: MANUAL
    }
}

enum class CurrencyOption(val code: String, val symbolAr: String, val labelAr: String) {
    SAR("SAR", "ر.س", "ريال سعودي"),
    AED("AED", "د.إ", "درهم إماراتي"),
    EGP("EGP", "ج.م", "جنيه مصري"),
    JOD("JOD", "د.أ", "دينار أردني"),
    KWD("KWD", "د.ك", "دينار كويتي"),
    QAR("QAR", "ر.ق", "ريال قطري"),
    BHD("BHD", "د.ب", "دينار بحريني"),
    OMR("OMR", "ر.ع", "ريال عماني"),
    IQD("IQD", "د.ع", "دينار عراقي"),
    SYP("SYP", "ل.س", "ليرة سورية"),
    LBP("LBP", "ل.ل", "ليرة لبنانية"),
    TRY("TRY", "₺", "ليرة تركية"),
    USD("USD", "$", "دولار أمريكي"),
    EUR("EUR", "€", "يورو");

    companion object {
        fun safeValueOf(code: String?): CurrencyOption =
            entries.firstOrNull { it.code.equals(code, ignoreCase = true) } ?: SAR
    }
}

enum class ReportPeriod(val labelAr: String) {
    WEEK("هذا الأسبوع"),
    MONTH("هذا الشهر"),
    YEAR("هذا العام"),
    ALL("الكل")
}

@Keep
@IgnoreExtraProperties
data class UserSettings(
    @DocumentId val id: String = "",
    val userId: String = "",
    val displayName: String = "",
    val currency: String = CurrencyOption.SAR.code,
    val businessName: String? = null,
    val monthlyBudget: Double? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    val currencyOption: CurrencyOption get() = CurrencyOption.safeValueOf(currency)
}

@Keep
@IgnoreExtraProperties
data class TransactionItem(
    @DocumentId val id: String = "",
    val userId: String = "",
    val title: String = "",
    val amount: Double = 0.0,
    val taxAmount: Double? = null,
    val type: String = TransactionType.EXPENSE.name,
    val category: String = TransactionCategory.OTHER_EXPENSE.name,
    val paymentMethod: String = PaymentMethod.CASH.name,
    val partyName: String? = null,
    val invoiceNumber: String? = null,
    val notes: String? = null,
    val entrySource: String = EntrySource.MANUAL.name,
    val transactionDateMillis: Long = System.currentTimeMillis(),
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    val typeEnum: TransactionType get() = TransactionType.safeValueOf(type)
    val categoryEnum: TransactionCategory get() = TransactionCategory.safeValueOf(category, typeEnum)
    val paymentMethodEnum: PaymentMethod get() = PaymentMethod.safeValueOf(paymentMethod)
    val entrySourceEnum: EntrySource get() = EntrySource.safeValueOf(entrySource)
}

@Keep
@IgnoreExtraProperties
data class ChatMessage(
    @DocumentId val id: String = "",
    val userId: String = "",
    val role: String = "USER",
    val content: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null
) {
    val fromUser: Boolean get() = role.equals("USER", ignoreCase = true)
}

data class ParsedTransactionDraft(
    val title: String = "",
    val amount: Double? = null,
    val taxAmount: Double? = null,
    val type: TransactionType = TransactionType.EXPENSE,
    val category: TransactionCategory = TransactionCategory.OTHER_EXPENSE,
    val paymentMethod: PaymentMethod = PaymentMethod.CASH,
    val partyName: String = "",
    val invoiceNumber: String = "",
    val notes: String = "",
    val entrySource: EntrySource = EntrySource.AI_TEXT,
    val confidenceNote: String = ""
)

data class FinancialSummary(
    val totalIncome: Double = 0.0,
    val totalExpenses: Double = 0.0,
    val netBalance: Double = 0.0,
    val totalTax: Double = 0.0,
    val transactionCount: Int = 0,
    val expensesByCategory: Map<TransactionCategory, Double> = emptyMap(),
    val incomeByCategory: Map<TransactionCategory, Double> = emptyMap(),
    val monthlySeries: List<MonthlyFlowPoint> = emptyList()
) {
    val profitMarginPercent: Float
        get() = if (totalIncome > 0.0) ((netBalance / totalIncome) * 100.0).toFloat() else 0f
}

data class MonthlyFlowPoint(
    val label: String,
    val income: Double,
    val expense: Double
)

sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data class Error(val message: String) : UiState<Nothing>
}

sealed interface AiTaskState<out T> {
    data object Idle : AiTaskState<Nothing>
    data object Loading : AiTaskState<Nothing>
    data class Streaming(val partialText: String) : AiTaskState<Nothing>
    data class Success<T>(val data: T) : AiTaskState<T>
    data class Error(val message: String) : AiTaskState<Nothing>
}
