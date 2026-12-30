package com.example.data.ai

import android.graphics.Bitmap
import android.util.Log
import com.example.data.model.ChatMessage
import com.example.data.model.CurrencyOption
import com.example.data.model.EntrySource
import com.example.data.model.FinancialSummary
import com.example.data.model.ParsedTransactionDraft
import com.example.data.model.PaymentMethod
import com.example.data.model.TransactionCategory
import com.example.data.model.TransactionItem
import com.example.data.model.TransactionType
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.util.Locale

private const val TAG = "AccountingAiService"
private const val PRIMARY_MODEL = "gemini-4-hydrogen"
private const val FALLBACK_MODEL = "gemini-3.5-flash-lite"
private const val PRIMARY_TIMEOUT_MS = 25_000L
private const val FALLBACK_TIMEOUT_MS = 35_000L

private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
    "unavailable",
    "overloaded",
    "high demand",
    "resource exhausted",
    "resource_exhausted",
    "quota",
    "rate limit",
    "too many requests",
    "deadline exceeded",
)

private const val ADVISOR_SYSTEM_PROMPT = """
أنت "محاسبي الذكي"، محاسب قانوني ومستشار مالي خبير تتحدث اللغة العربية بوضوح واختصار واحترافية (تفهم اللهجات العربية والفصحى وترد بعربية واضحة وسلسة).
مهمتك:
- تحليل الإيرادات والمصاريف والضرائب والتدفق النقدي اعتماداً على ملخص الدفتر المحاسبي المرفق.
- تقديم نصائح عملية وقابلة للتنفيذ لخفض التكاليف وتحسين هامش الربح.
- مساعدة المستخدم في تصنيف القيود المحاسبية (مدين/دائن، مصروف تشغيلي، إيراد، ضريبة).
- استخدام نقاط مرتبة وواضحة وتنسيق سهل القراءة على الهاتف بدون حشو طويل.
- عدم اختلاق أرقام غير موجودة في البيانات المرفقة؛ وإذا لم توجد قيود كافية فاطلب من المستخدم تسجيل عملياته أولاً.
"""

private const val PARSER_SYSTEM_PROMPT = """
أنت محلل فواتير وقيود محاسبية دقيق. استخرج بيانات العملية المالية من النص العربي أو صورة الفاتورة/الإيصال بدقة تامة.
- حدد type بدقة: INCOME (مبيعات، قبض، راتب، إيراد) أو EXPENSE (شراء، دفع، فاتورة، إيجار، مصروف).
- اختر أقرب category من القيم المسموحة فقط.
- إذا وُجدت ضريبة قيمة مضافة VAT فأعدها في taxAmount وإلا فاتركها فارغة.
- استخرج اسم المتجر أو العميل في partyName ورقم الفاتورة إن ظهر في invoiceNumber.
- اكتب title عربياً مختصراً وواضحاً (مثال: "فاتورة كهرباء"، "مبيعات نقدية"، "غداء عمل").
"""

class AccountingAiService {

    private val transactionSchema = Schema.obj(
        properties = mapOf(
            "title" to Schema.string(description = "عنوان عربي مختصر وواضح للقيد المحاسبي"),
            "amount" to Schema.double(description = "إجمالي مبلغ العملية كرقم موجب"),
            "taxAmount" to Schema.double(description = "مبلغ الضريبة إن وجد", nullable = true),
            "type" to Schema.enumeration(
                values = TransactionType.entries.map { it.name },
                description = "نوع العملية: إيراد أو مصروف"
            ),
            "category" to Schema.enumeration(
                values = TransactionCategory.entries.map { it.name },
                description = "التصنيف المحاسبي المناسب"
            ),
            "paymentMethod" to Schema.enumeration(
                values = PaymentMethod.entries.map { it.name },
                description = "طريقة الدفع"
            ),
            "partyName" to Schema.string(description = "اسم المورد أو المتجر أو العميل", nullable = true),
            "invoiceNumber" to Schema.string(description = "رقم الفاتورة أو الإيصال إن ظهر", nullable = true),
            "notes" to Schema.string(description = "ملاحظات مختصرة عن القيد أو الأصناف", nullable = true),
            "confidenceNote" to Schema.string(description = "ملاحظة قصيرة بالعربية عما تم استخراجه", nullable = true)
        ),
        optionalProperties = listOf("taxAmount", "partyName", "invoiceNumber", "notes", "confidenceNote")
    )

    private fun createAdvisorModel(modelName: String, level: ThinkingLevel): GenerativeModel =
        Firebase.ai.generativeModel(
            modelName = modelName,
            systemInstruction = content { text(ADVISOR_SYSTEM_PROMPT.trimIndent()) },
            generationConfig = generationConfig {
                thinkingConfig = thinkingConfig { thinkingLevel = level }
            }
        )

    private fun createParserModel(modelName: String, level: ThinkingLevel): GenerativeModel =
        Firebase.ai.generativeModel(
            modelName = modelName,
            systemInstruction = content { text(PARSER_SYSTEM_PROMPT.trimIndent()) },
            generationConfig = generationConfig {
                responseMimeType = "application/json"
                responseSchema = transactionSchema
                maxOutputTokens = 4096
                thinkingConfig = thinkingConfig { thinkingLevel = level }
            }
        )

    private val primaryAdvisorModel by lazy {
        createAdvisorModel(PRIMARY_MODEL, ThinkingLevel.LOW)
    }

    private val fallbackAdvisorModel by lazy {
        createAdvisorModel(FALLBACK_MODEL, ThinkingLevel.MINIMAL)
    }

    private val primaryParserModel by lazy {
        createParserModel(PRIMARY_MODEL, ThinkingLevel.LOW)
    }

    private val fallbackParserModel by lazy {
        createParserModel(FALLBACK_MODEL, ThinkingLevel.MINIMAL)
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) {
            return true
        }
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase(Locale.ROOT)
            if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
                return false
            }
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { phrase -> phrase in message }
        }
        return false
    }

    private suspend fun <T> runWithFallback(
        primary: GenerativeModel,
        fallback: GenerativeModel,
        block: suspend (GenerativeModel) -> T
    ): T {
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primary) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model timed out after ${PRIMARY_TIMEOUT_MS}ms; falling back", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) {
                throw e
            }
            Log.w(TAG, "Primary model hit transient failure; falling back", e)
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallback) }
    }

    suspend fun parseTransactionFromText(
        userText: String,
        currency: CurrencyOption
    ): ParsedTransactionDraft {
        val prompt = """
            العملة الافتراضية للمستخدم: ${currency.labelAr} (${currency.code}).
            النص: "$userText"
            استخرج القيد المحاسبي بدقة بصيغة JSON وفق المخطط المحدد.
        """.trimIndent()

        val jsonText = runWithFallback(primaryParserModel, fallbackParserModel) { model ->
            val buffer = StringBuilder()
            model.generateContentStream(prompt).collect { chunk ->
                buffer.append(chunk.text.orEmpty())
            }
            buffer.toString()
        }

        if (jsonText.isBlank()) {
            throw IllegalStateException("لم يرجع الذكاء الاصطناعي بيانات قابلة للتحليل.")
        }
        return decodeParsedDraft(jsonText, EntrySource.AI_TEXT)
    }

    suspend fun parseTransactionFromReceipt(
        bitmap: Bitmap,
        currency: CurrencyOption
    ): ParsedTransactionDraft {
        val scaledBitmap = scaleBitmapForAi(bitmap, maxSidePx = 1280)
        val prompt: Content = content {
            image(scaledBitmap)
            text(
                """
                حلل صورة الفاتورة أو الإيصال المرفق واستخرج القيد المحاسبي الكامل (الوصف، المبلغ الإجمالي، الضريبة، اسم المتجر، رقم الفاتورة، التصنيف، طريقة الدفع).
                العملة الافتراضية إذا لم تظهر عملة واضحة: ${currency.labelAr} (${currency.code}).
                """.trimIndent()
            )
        }

        val jsonText = runWithFallback(primaryParserModel, fallbackParserModel) { model ->
            val buffer = StringBuilder()
            model.generateContentStream(prompt).collect { chunk ->
                buffer.append(chunk.text.orEmpty())
            }
            buffer.toString()
        }

        if (jsonText.isBlank()) {
            throw IllegalStateException("تعذر قراءة بيانات الفاتورة من الصورة.")
        }
        return decodeParsedDraft(jsonText, EntrySource.AI_RECEIPT)
    }

    suspend fun generateFinancialReportStream(
        summary: FinancialSummary,
        recentTransactions: List<TransactionItem>,
        currency: CurrencyOption,
        periodLabel: String,
        businessName: String?,
        monthlyBudget: Double?,
        onChunk: (String) -> Unit
    ): String {
        val ledgerContext = buildLedgerContext(
            summary = summary,
            transactions = recentTransactions,
            currency = currency,
            periodLabel = periodLabel,
            businessName = businessName,
            monthlyBudget = monthlyBudget
        )
        val prompt = """
            $ledgerContext

            أعدّ تقريراً مالياً تنفيذياً مختصراً وعملياً باللغة العربية يتضمن:
            1. تقييم الوضع المالي الحالي وهامش الربح.
            2. أبرز نقاط القوة أو البنود التي تستنزف المصاريف.
            3. ثلاث توصيات عملية ومحددة للفترة القادمة.
            4. تنبيه ضريبي أو ميزانية إن وجد.
        """.trimIndent()

        return runWithFallback(primaryAdvisorModel, fallbackAdvisorModel) { model ->
            val buffer = StringBuilder()
            model.generateContentStream(prompt).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    buffer.append(delta)
                    onChunk(buffer.toString())
                }
            }
            buffer.toString()
        }
    }

    suspend fun sendAdvisorMessageStream(
        userMessage: String,
        history: List<ChatMessage>,
        summary: FinancialSummary,
        transactions: List<TransactionItem>,
        currency: CurrencyOption,
        businessName: String?,
        monthlyBudget: Double?,
        onChunk: (String) -> Unit
    ): String {
        val ledgerContext = buildLedgerContext(
            summary = summary,
            transactions = transactions,
            currency = currency,
            periodLabel = "كل الفترات المسجلة",
            businessName = businessName,
            monthlyBudget = monthlyBudget
        )

        val chatHistory = mutableListOf<Content>()
        chatHistory.add(content("user") { text("سياق دفترك المحاسبي الحالي (للمرجعية فقط):\n$ledgerContext") })
        chatHistory.add(content("model") { text("تم الاطلاع على بيانات دفترك المحاسبي. أنا جاهز لمساعدتك في أي استفسار مالي أو قيد محاسبي.") })
        history.takeLast(10).forEach { msg ->
            chatHistory.add(
                content(if (msg.fromUser) "user" else "model") {
                    text(msg.content)
                }
            )
        }

        return runWithFallback(primaryAdvisorModel, fallbackAdvisorModel) { model ->
            val chat = model.startChat(history = chatHistory)
            val buffer = StringBuilder()
            chat.sendMessageStream(userMessage).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    buffer.append(delta)
                    onChunk(buffer.toString())
                }
            }
            buffer.toString()
        }
    }

    private fun decodeParsedDraft(jsonText: String, source: EntrySource): ParsedTransactionDraft {
        val obj = JSONObject(jsonText)
        val type = TransactionType.safeValueOf(obj.optString("type"))
        val category = TransactionCategory.safeValueOf(obj.optString("category"), fallbackType = type)
        val finalCategory = if (category.type == type) category else {
            if (type == TransactionType.INCOME) TransactionCategory.OTHER_INCOME
            else TransactionCategory.OTHER_EXPENSE
        }
        val paymentMethod = PaymentMethod.safeValueOf(obj.optString("paymentMethod"))
        val amountVal = if (obj.has("amount") && !obj.isNull("amount")) obj.optDouble("amount") else Double.NaN
        val taxVal = if (obj.has("taxAmount") && !obj.isNull("taxAmount")) obj.optDouble("taxAmount") else Double.NaN

        return ParsedTransactionDraft(
            title = obj.optString("title", "").trim().ifBlank { finalCategory.labelAr },
            amount = amountVal.takeIf { !it.isNaN() && it > 0.0 },
            taxAmount = taxVal.takeIf { !it.isNaN() && it >= 0.0 },
            type = type,
            category = finalCategory,
            paymentMethod = paymentMethod,
            partyName = obj.optString("partyName", "").takeIf { !obj.isNull("partyName") }?.trim().orEmpty(),
            invoiceNumber = obj.optString("invoiceNumber", "").takeIf { !obj.isNull("invoiceNumber") }?.trim().orEmpty(),
            notes = obj.optString("notes", "").takeIf { !obj.isNull("notes") }?.trim().orEmpty(),
            entrySource = source,
            confidenceNote = obj.optString("confidenceNote", "").takeIf { !obj.isNull("confidenceNote") }?.trim().orEmpty()
        )
    }

    private fun buildLedgerContext(
        summary: FinancialSummary,
        transactions: List<TransactionItem>,
        currency: CurrencyOption,
        periodLabel: String,
        businessName: String?,
        monthlyBudget: Double?
    ): String = buildString {
        if (!businessName.isNullOrBlank()) {
            appendLine("اسم النشاط/الدفتر: $businessName")
        }
        appendLine("الفترة: $periodLabel")
        appendLine("العملة: ${currency.labelAr} (${currency.symbolAr})")
        appendLine("إجمالي الإيرادات: ${String.format(Locale.US, "%.2f", summary.totalIncome)} ${currency.symbolAr}")
        appendLine("إجمالي المصاريف: ${String.format(Locale.US, "%.2f", summary.totalExpenses)} ${currency.symbolAr}")
        appendLine("صافي الرصيد: ${String.format(Locale.US, "%.2f", summary.netBalance)} ${currency.symbolAr}")
        appendLine("هامش الربح: ${String.format(Locale.US, "%.1f", summary.profitMarginPercent)}%")
        appendLine("إجمالي الضرائب المسجلة: ${String.format(Locale.US, "%.2f", summary.totalTax)} ${currency.symbolAr}")
        appendLine("عدد القيود: ${summary.transactionCount}")
        if (monthlyBudget != null && monthlyBudget > 0.0) {
            appendLine("الميزانية الشهرية المستهدفة: ${String.format(Locale.US, "%.2f", monthlyBudget)} ${currency.symbolAr}")
        }
        if (summary.expensesByCategory.isNotEmpty()) {
            appendLine("توزيع المصاريف حسب الفئة:")
            summary.expensesByCategory.entries
                .sortedByDescending { it.value }
                .take(8)
                .forEach { (cat, total) ->
                    appendLine("- ${cat.labelAr}: ${String.format(Locale.US, "%.2f", total)} ${currency.symbolAr}")
                }
        }
        if (summary.incomeByCategory.isNotEmpty()) {
            appendLine("توزيع الإيرادات حسب الفئة:")
            summary.incomeByCategory.entries
                .sortedByDescending { it.value }
                .take(5)
                .forEach { (cat, total) ->
                    appendLine("- ${cat.labelAr}: ${String.format(Locale.US, "%.2f", total)} ${currency.symbolAr}")
                }
        }
        if (transactions.isNotEmpty()) {
            appendLine("أحدث القيود:")
            transactions.take(12).forEach { tx ->
                appendLine("- [${tx.typeEnum.labelAr}] ${tx.title} | ${String.format(Locale.US, "%.2f", tx.amount)} ${currency.symbolAr} | ${tx.categoryEnum.labelAr}")
            }
        }
    }

    private fun scaleBitmapForAi(source: Bitmap, maxSidePx: Int): Bitmap {
        val longest = maxOf(source.width, source.height)
        if (longest <= maxSidePx) return source
        val ratio = maxSidePx.toFloat() / longest.toFloat()
        val targetW = (source.width * ratio).toInt().coerceAtLeast(1)
        val targetH = (source.height * ratio).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(source, targetW, targetH, true)
    }
}
