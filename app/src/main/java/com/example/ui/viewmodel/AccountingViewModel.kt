package com.example.ui.viewmodel

import android.graphics.Bitmap
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.ai.AccountingAiService
import com.example.data.firestore.AccountingRepository
import com.example.data.model.AiTaskState
import com.example.data.model.ChatMessage
import com.example.data.model.CurrencyOption
import com.example.data.model.EntrySource
import com.example.data.model.FinancialSummary
import com.example.data.model.MonthlyFlowPoint
import com.example.data.model.ParsedTransactionDraft
import com.example.data.model.PaymentMethod
import com.example.data.model.ReportPeriod
import com.example.data.model.TransactionCategory
import com.example.data.model.TransactionItem
import com.example.data.model.TransactionType
import com.example.data.model.UiState
import com.example.data.model.UserSettings
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

private const val TAG = "AccountingViewModel"
private const val STOP_TIMEOUT_MS = 5_000L

class AccountingViewModel(
    private val repository: AccountingRepository,
    private val aiService: AccountingAiService,
    private val currentUserId: String,
    private val initialDisplayName: String
) : ViewModel() {

    val userSettingsState: StateFlow<UiState<UserSettings?>> = repository.observeUserSettings(currentUserId)
        .map<UserSettings?, UiState<UserSettings?>> { UiState.Success(it) }
        .catch { error ->
            val fsError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (fsError == null && error is CancellationException) throw error
            val rootError = fsError ?: error
            Log.w(TAG, "Error observing user settings", rootError)
            emit(UiState.Error(rootError.localizedMessage ?: "تعذر تحميل إعدادات الحساب."))
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
            initialValue = UiState.Loading
        )

    val transactionsState: StateFlow<UiState<List<TransactionItem>>> = repository.observeTransactions(currentUserId)
        .map<List<TransactionItem>, UiState<List<TransactionItem>>> { UiState.Success(it) }
        .catch { error ->
            val fsError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (fsError == null && error is CancellationException) throw error
            val rootError = fsError ?: error
            Log.w(TAG, "Error observing transactions", rootError)
            emit(UiState.Error(rootError.localizedMessage ?: "تعذر تحميل القيود المحاسبية."))
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
            initialValue = UiState.Loading
        )

    val chatMessagesState: StateFlow<UiState<List<ChatMessage>>> = repository.observeChatMessages(currentUserId)
        .map<List<ChatMessage>, UiState<List<ChatMessage>>> { UiState.Success(it) }
        .catch { error ->
            val fsError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (fsError == null && error is CancellationException) throw error
            val rootError = fsError ?: error
            Log.w(TAG, "Error observing chat messages", rootError)
            emit(UiState.Error(rootError.localizedMessage ?: "تعذر تحميل المحادثة."))
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
            initialValue = UiState.Loading
        )

    private val _selectedPeriod = MutableStateFlow(ReportPeriod.MONTH)
    val selectedPeriod: StateFlow<ReportPeriod> = _selectedPeriod.asStateFlow()

    val periodSummary: StateFlow<FinancialSummary> = combine(
        transactionsState,
        selectedPeriod
    ) { state, period ->
        val list = (state as? UiState.Success)?.data.orEmpty()
        computeSummary(filterByPeriod(list, period), allTransactions = list)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
        initialValue = FinancialSummary()
    )

    val allTimeSummary: StateFlow<FinancialSummary> = transactionsState.map { state ->
        val list = (state as? UiState.Success)?.data.orEmpty()
        computeSummary(list, allTransactions = list)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
        initialValue = FinancialSummary()
    )

    private val _parseDraftState = MutableStateFlow<AiTaskState<ParsedTransactionDraft>>(AiTaskState.Idle)
    val parseDraftState: StateFlow<AiTaskState<ParsedTransactionDraft>> = _parseDraftState.asStateFlow()

    private val _reportAiState = MutableStateFlow<AiTaskState<String>>(AiTaskState.Idle)
    val reportAiState: StateFlow<AiTaskState<String>> = _reportAiState.asStateFlow()

    private val _advisorStreamingState = MutableStateFlow<AiTaskState<String>>(AiTaskState.Idle)
    val advisorStreamingState: StateFlow<AiTaskState<String>> = _advisorStreamingState.asStateFlow()

    private val _isSaving = MutableStateFlow(false)
    val isSaving: StateFlow<Boolean> = _isSaving.asStateFlow()

    private val _snackbarMessage = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val snackbarMessage: SharedFlow<String> = _snackbarMessage.asSharedFlow()

    init {
        viewModelScope.launch {
            repository.ensureUserSettings(currentUserId, initialDisplayName)
        }
    }

    fun selectPeriod(period: ReportPeriod) {
        _selectedPeriod.value = period
    }

    fun resetParseDraftState() {
        _parseDraftState.value = AiTaskState.Idle
    }

    private fun currentSettings(): UserSettings? =
        (userSettingsState.value as? UiState.Success)?.data

    private fun currentCurrency(): CurrencyOption =
        currentSettings()?.currencyOption ?: CurrencyOption.SAR

    private fun currentTransactions(): List<TransactionItem> =
        (transactionsState.value as? UiState.Success)?.data.orEmpty()

    fun saveSettings(
        displayName: String,
        currency: CurrencyOption,
        businessName: String?,
        monthlyBudget: Double?,
        onDone: () -> Unit = {}
    ) {
        viewModelScope.launch {
            _isSaving.value = true
            val result = repository.updateUserSettings(
                userId = currentUserId,
                displayName = displayName,
                currency = currency,
                businessName = businessName,
                monthlyBudget = monthlyBudget
            )
            _isSaving.value = false
            result.onSuccess {
                _snackbarMessage.tryEmit("تم حفظ الإعدادات بنجاح.")
                onDone()
            }.onFailure { err ->
                _snackbarMessage.tryEmit(err.localizedMessage ?: "تعذر حفظ الإعدادات.")
            }
        }
    }

    fun saveTransaction(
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
        transactionDateMillis: Long,
        onSaved: () -> Unit = {}
    ) {
        viewModelScope.launch {
            _isSaving.value = true
            val result = if (existingId.isNullOrBlank()) {
                repository.addTransaction(
                    userId = currentUserId,
                    title = title,
                    amount = amount,
                    taxAmount = taxAmount,
                    type = type,
                    category = category,
                    paymentMethod = paymentMethod,
                    partyName = partyName,
                    invoiceNumber = invoiceNumber,
                    notes = notes,
                    entrySource = entrySource,
                    transactionDateMillis = transactionDateMillis
                ).map { Unit }
            } else {
                repository.updateTransaction(
                    userId = currentUserId,
                    transactionId = existingId,
                    title = title,
                    amount = amount,
                    taxAmount = taxAmount,
                    type = type,
                    category = category,
                    paymentMethod = paymentMethod,
                    partyName = partyName,
                    invoiceNumber = invoiceNumber,
                    notes = notes,
                    transactionDateMillis = transactionDateMillis
                )
            }
            _isSaving.value = false
            result.onSuccess {
                _snackbarMessage.tryEmit(
                    if (existingId.isNullOrBlank()) "تم إضافة القيد بنجاح." else "تم تحديث القيد بنجاح."
                )
                onSaved()
            }.onFailure { err ->
                _snackbarMessage.tryEmit(err.localizedMessage ?: "تعذر حفظ القيد.")
            }
        }
    }

    fun deleteTransaction(transactionId: String) {
        viewModelScope.launch {
            val result = repository.deleteTransaction(currentUserId, transactionId)
            result.onSuccess {
                _snackbarMessage.tryEmit("تم حذف القيد.")
            }.onFailure { err ->
                _snackbarMessage.tryEmit(err.localizedMessage ?: "تعذر حذف القيد.")
            }
        }
    }

    fun parseFromArabicText(text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) {
            _parseDraftState.value = AiTaskState.Error("اكتب وصف العملية أولاً مثل: صرفت 150 ريال غداء عمل.")
            return
        }
        viewModelScope.launch {
            _parseDraftState.value = AiTaskState.Loading
            try {
                val draft = aiService.parseTransactionFromText(clean, currentCurrency())
                _parseDraftState.value = AiTaskState.Success(draft)
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "Text parse timed out", e)
                _parseDraftState.value = AiTaskState.Error("انتهت مهلة التحليل الذكي. حاول مرة أخرى.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Text parse failed", e)
                _parseDraftState.value = AiTaskState.Error(e.localizedMessage ?: "تعذر تحليل النص بالذكاء الاصطناعي.")
            }
        }
    }

    fun parseFromReceiptBitmap(bitmap: Bitmap) {
        viewModelScope.launch {
            _parseDraftState.value = AiTaskState.Loading
            try {
                val draft = aiService.parseTransactionFromReceipt(bitmap, currentCurrency())
                _parseDraftState.value = AiTaskState.Success(draft)
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "Receipt parse timed out", e)
                _parseDraftState.value = AiTaskState.Error("انتهت مهلة قراءة الفاتورة. حاول بصورة أوضح.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Receipt parse failed", e)
                _parseDraftState.value = AiTaskState.Error(e.localizedMessage ?: "تعذر قراءة بيانات الفاتورة.")
            }
        }
    }

    fun generateAiReport() {
        viewModelScope.launch {
            _reportAiState.value = AiTaskState.Loading
            try {
                val settings = currentSettings()
                val period = selectedPeriod.value
                val filtered = filterByPeriod(currentTransactions(), period)
                val summary = computeSummary(filtered, allTransactions = currentTransactions())
                val report = aiService.generateFinancialReportStream(
                    summary = summary,
                    recentTransactions = filtered,
                    currency = settings?.currencyOption ?: CurrencyOption.SAR,
                    periodLabel = period.labelAr,
                    businessName = settings?.businessName,
                    monthlyBudget = settings?.monthlyBudget,
                    onChunk = { partial ->
                        _reportAiState.value = AiTaskState.Streaming(partial)
                    }
                )
                if (report.isNotBlank()) {
                    _reportAiState.value = AiTaskState.Success(report)
                } else {
                    _reportAiState.value = AiTaskState.Error("لم يرجع المساعد تقريراً. حاول مجدداً.")
                }
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "AI report timed out", e)
                _reportAiState.value = AiTaskState.Error("انتهت مهلة إنشاء التقرير. يرجى إعادة المحاولة.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "AI report failed", e)
                _reportAiState.value = AiTaskState.Error(e.localizedMessage ?: "تعذر إنشاء التقرير المالي الذكي.")
            }
        }
    }

    fun sendAdvisorMessage(rawMessage: String) {
        val message = rawMessage.trim()
        if (message.isEmpty() || _advisorStreamingState.value is AiTaskState.Loading || _advisorStreamingState.value is AiTaskState.Streaming) {
            return
        }
        viewModelScope.launch {
            val historySnapshot = (chatMessagesState.value as? UiState.Success)?.data.orEmpty()
            _advisorStreamingState.value = AiTaskState.Loading

            val saveUserResult = repository.addChatMessage(currentUserId, "USER", message)
            if (saveUserResult.isFailure) {
                _advisorStreamingState.value = AiTaskState.Error("تعذر إرسال الرسالة، تحقق من الاتصال.")
                return@launch
            }

            try {
                val settings = currentSettings()
                val txList = currentTransactions()
                val summary = computeSummary(txList, allTransactions = txList)
                val reply = aiService.sendAdvisorMessageStream(
                    userMessage = message,
                    history = historySnapshot,
                    summary = summary,
                    transactions = txList,
                    currency = settings?.currencyOption ?: CurrencyOption.SAR,
                    businessName = settings?.businessName,
                    monthlyBudget = settings?.monthlyBudget,
                    onChunk = { partial ->
                        _advisorStreamingState.value = AiTaskState.Streaming(partial)
                    }
                )
                if (reply.isNotBlank()) {
                    repository.addChatMessage(currentUserId, "ASSISTANT", reply)
                    _advisorStreamingState.value = AiTaskState.Idle
                } else {
                    _advisorStreamingState.value = AiTaskState.Error("لم يصل رد من المستشار. حاول مرة أخرى.")
                }
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "Advisor timed out", e)
                _advisorStreamingState.value = AiTaskState.Error("انتهت مهلة الرد. يرجى المحاولة مرة أخرى.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Advisor failed", e)
                _advisorStreamingState.value = AiTaskState.Error(e.localizedMessage ?: "حدث خطأ أثناء التواصل مع المستشار الذكي.")
            }
        }
    }

    fun clearAdvisorError() {
        if (_advisorStreamingState.value is AiTaskState.Error) {
            _advisorStreamingState.value = AiTaskState.Idle
        }
    }

    fun clearChatHistory() {
        viewModelScope.launch {
            val ids = (chatMessagesState.value as? UiState.Success)?.data.orEmpty().map { it.id }
            val result = repository.clearChatHistory(currentUserId, ids)
            result.onSuccess {
                _snackbarMessage.tryEmit("تم مسح سجل المحادثة.")
            }.onFailure { err ->
                _snackbarMessage.tryEmit(err.localizedMessage ?: "تعذر مسح المحادثة.")
            }
        }
    }

    fun filterByPeriod(items: List<TransactionItem>, period: ReportPeriod): List<TransactionItem> {
        if (period == ReportPeriod.ALL) return items
        val cal = Calendar.getInstance()
        cal.set(Calendar.HOUR_OF_DAY, 0)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        when (period) {
            ReportPeriod.WEEK -> cal.add(Calendar.DAY_OF_YEAR, -6)
            ReportPeriod.MONTH -> cal.set(Calendar.DAY_OF_MONTH, 1)
            ReportPeriod.YEAR -> cal.set(Calendar.DAY_OF_YEAR, 1)
            ReportPeriod.ALL -> return items
        }
        val threshold = cal.timeInMillis
        return items.filter { it.transactionDateMillis >= threshold }
    }

    private fun computeSummary(
        items: List<TransactionItem>,
        allTransactions: List<TransactionItem>
    ): FinancialSummary {
        var totalIncome = 0.0
        var totalExpenses = 0.0
        var totalTax = 0.0
        val expMap = mutableMapOf<TransactionCategory, Double>()
        val incMap = mutableMapOf<TransactionCategory, Double>()

        items.forEach { tx ->
            totalTax += tx.taxAmount ?: 0.0
            if (tx.typeEnum == TransactionType.INCOME) {
                totalIncome += tx.amount
                incMap[tx.categoryEnum] = (incMap[tx.categoryEnum] ?: 0.0) + tx.amount
            } else {
                totalExpenses += tx.amount
                expMap[tx.categoryEnum] = (expMap[tx.categoryEnum] ?: 0.0) + tx.amount
            }
        }

        // Last 6 months cash flow series
        val monthFormat = SimpleDateFormat("MMM", Locale("ar"))
        val series = mutableListOf<MonthlyFlowPoint>()
        for (offset in 5 downTo 0) {
            val startCal = Calendar.getInstance().apply {
                set(Calendar.DAY_OF_MONTH, 1)
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
                add(Calendar.MONTH, -offset)
            }
            val endCal = (startCal.clone() as Calendar).apply {
                add(Calendar.MONTH, 1)
            }
            val monthItems = allTransactions.filter {
                it.transactionDateMillis in startCal.timeInMillis until endCal.timeInMillis
            }
            val mIncome = monthItems.filter { it.typeEnum == TransactionType.INCOME }.sumOf { it.amount }
            val mExpense = monthItems.filter { it.typeEnum == TransactionType.EXPENSE }.sumOf { it.amount }
            series.add(MonthlyFlowPoint(monthFormat.format(startCal.time), mIncome, mExpense))
        }

        return FinancialSummary(
            totalIncome = totalIncome,
            totalExpenses = totalExpenses,
            netBalance = totalIncome - totalExpenses,
            totalTax = totalTax,
            transactionCount = items.size,
            expensesByCategory = expMap,
            incomeByCategory = incMap,
            monthlySeries = series
        )
    }
}
