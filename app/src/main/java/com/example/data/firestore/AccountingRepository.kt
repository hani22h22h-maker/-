package com.example.data.firestore

import com.example.data.model.ChatMessage
import com.example.data.model.CurrencyOption
import com.example.data.model.EntrySource
import com.example.data.model.PaymentMethod
import com.example.data.model.TransactionCategory
import com.example.data.model.TransactionItem
import com.example.data.model.TransactionType
import com.example.data.model.UserSettings
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

class AccountingRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth
) {
    private fun requireUserId(expectedUserId: String? = null): String {
        val uid = auth.currentUser?.uid
            ?: throw IllegalStateException("يرجى تسجيل الدخول بحساب Google أولاً.")
        if (expectedUserId != null) {
            check(uid == expectedUserId) { "تغيّر الحساب المسجّل؛ تم إيقاف العملية." }
        }
        return uid
    }

    fun observeUserSettings(userId: String): Flow<UserSettings?> = flow {
        val uid = requireUserId(userId)
        val path = "users/$uid"
        emitAll(
            db.collection("users").document(uid)
                .snapshots()
                .map { snapshot ->
                    if (!snapshot.exists()) null
                    else snapshot.toObject(
                        UserSettings::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    logStreamErrorIfActive(uid, error, OperationType.GET, path)
                    throw error
                }
        )
    }

    suspend fun ensureUserSettings(
        userId: String,
        displayName: String
    ): Result<Unit> {
        var path = "users/$userId"
        return try {
            val uid = requireUserId(userId)
            val docRef = db.collection("users").document(uid)
            path = docRef.path
            val snapshot = docRef.get().await()
            if (!snapshot.exists()) {
                val safeName = displayName.trim().ifBlank { "مستخدم محاسبي" }.take(100)
                val payload = mapOf(
                    "userId" to uid,
                    "displayName" to safeName,
                    "currency" to CurrencyOption.SAR.code,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                docRef.set(payload).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun updateUserSettings(
        userId: String,
        displayName: String,
        currency: CurrencyOption,
        businessName: String?,
        monthlyBudget: Double?
    ): Result<Unit> {
        var path = "users/$userId"
        return try {
            val uid = requireUserId(userId)
            val docRef = db.collection("users").document(uid)
            path = docRef.path
            val safeName = displayName.trim().ifBlank { "مستخدم محاسبي" }.take(100)
            val safeBusiness = businessName?.trim()?.take(100)?.takeIf { it.isNotEmpty() }
            val safeBudget = monthlyBudget?.takeIf { it >= 0.0 && it <= 1_000_000_000.0 }

            val snapshot = docRef.get().await()
            if (!snapshot.exists()) {
                @Suppress("UNCHECKED_CAST")
                val createPayload = mapOf(
                    "userId" to uid,
                    "displayName" to safeName,
                    "currency" to currency.code,
                    "businessName" to safeBusiness,
                    "monthlyBudget" to safeBudget,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                ).filterValues { it != null } as Map<String, Any>
                docRef.set(createPayload).await()
            } else {
                val updatePayload = mutableMapOf<String, Any>(
                    "displayName" to safeName,
                    "currency" to currency.code,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                if (safeBusiness != null) updatePayload["businessName"] = safeBusiness
                else updatePayload["businessName"] = FieldValue.delete()
                if (safeBudget != null) updatePayload["monthlyBudget"] = safeBudget
                else updatePayload["monthlyBudget"] = FieldValue.delete()

                docRef.update(updatePayload).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    fun observeTransactions(userId: String): Flow<List<TransactionItem>> = flow {
        val uid = requireUserId(userId)
        val path = "users/$uid/transactions"
        emitAll(
            db.collection("users").document(uid).collection("transactions")
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        TransactionItem::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).sortedWith(
                        compareByDescending<TransactionItem> { it.transactionDateMillis }
                            .thenByDescending { it.createdAt?.seconds ?: 0L }
                    )
                }
                .catch { error ->
                    logStreamErrorIfActive(uid, error, OperationType.LIST, path)
                    throw error
                }
        )
    }

    suspend fun addTransaction(
        userId: String,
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
    ): Result<String> {
        var path = "users/$userId/transactions"
        return try {
            val uid = requireUserId(userId)
            val cleanTitle = title.trim().take(160)
            require(cleanTitle.isNotEmpty()) { "يرجى إدخال وصف العملية." }
            require(amount >= 0.01 && amount <= 100_000_000.0) { "المبلغ يجب أن يكون أكبر من صفر." }
            val cleanTax = taxAmount?.takeIf { it >= 0.0 && it <= 100_000_000.0 }
            val cleanParty = partyName?.trim()?.take(120)?.takeIf { it.isNotEmpty() }
            val cleanInvoice = invoiceNumber?.trim()?.take(64)?.takeIf { it.isNotEmpty() }
            val cleanNotes = notes?.trim()?.take(500)?.takeIf { it.isNotEmpty() }
            val safeDate = transactionDateMillis.coerceIn(1L, 4_102_444_800_000L)

            val docRef = db.collection("users").document(uid).collection("transactions").document()
            path = docRef.path

            @Suppress("UNCHECKED_CAST")
            val payload = mapOf(
                "userId" to uid,
                "title" to cleanTitle,
                "amount" to amount,
                "taxAmount" to cleanTax,
                "type" to type.name,
                "category" to category.name,
                "paymentMethod" to paymentMethod.name,
                "partyName" to cleanParty,
                "invoiceNumber" to cleanInvoice,
                "notes" to cleanNotes,
                "entrySource" to entrySource.name,
                "transactionDateMillis" to safeDate,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            ).filterValues { it != null } as Map<String, Any>

            docRef.set(payload).await()
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun updateTransaction(
        userId: String,
        transactionId: String,
        title: String,
        amount: Double,
        taxAmount: Double?,
        type: TransactionType,
        category: TransactionCategory,
        paymentMethod: PaymentMethod,
        partyName: String?,
        invoiceNumber: String?,
        notes: String?,
        transactionDateMillis: Long
    ): Result<Unit> {
        var path = "users/$userId/transactions/$transactionId"
        return try {
            val uid = requireUserId(userId)
            require(transactionId.isNotBlank()) { "معرّف القيد مفقود." }
            val cleanTitle = title.trim().take(160)
            require(cleanTitle.isNotEmpty()) { "يرجى إدخال وصف العملية." }
            require(amount >= 0.01 && amount <= 100_000_000.0) { "المبلغ يجب أن يكون أكبر من صفر." }
            val cleanTax = taxAmount?.takeIf { it >= 0.0 && it <= 100_000_000.0 }
            val cleanParty = partyName?.trim()?.take(120)?.takeIf { it.isNotEmpty() }
            val cleanInvoice = invoiceNumber?.trim()?.take(64)?.takeIf { it.isNotEmpty() }
            val cleanNotes = notes?.trim()?.take(500)?.takeIf { it.isNotEmpty() }
            val safeDate = transactionDateMillis.coerceIn(1L, 4_102_444_800_000L)

            val docRef = db.collection("users").document(uid)
                .collection("transactions").document(transactionId)
            path = docRef.path

            val updatePayload = mutableMapOf<String, Any>(
                "title" to cleanTitle,
                "amount" to amount,
                "type" to type.name,
                "category" to category.name,
                "paymentMethod" to paymentMethod.name,
                "transactionDateMillis" to safeDate,
                "updatedAt" to FieldValue.serverTimestamp()
            )
            if (cleanTax != null) updatePayload["taxAmount"] = cleanTax
            else updatePayload["taxAmount"] = FieldValue.delete()
            if (cleanParty != null) updatePayload["partyName"] = cleanParty
            else updatePayload["partyName"] = FieldValue.delete()
            if (cleanInvoice != null) updatePayload["invoiceNumber"] = cleanInvoice
            else updatePayload["invoiceNumber"] = FieldValue.delete()
            if (cleanNotes != null) updatePayload["notes"] = cleanNotes
            else updatePayload["notes"] = FieldValue.delete()

            docRef.update(updatePayload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun deleteTransaction(userId: String, transactionId: String): Result<Unit> {
        var path = "users/$userId/transactions/$transactionId"
        return try {
            val uid = requireUserId(userId)
            require(transactionId.isNotBlank()) { "معرّف القيد مفقود." }
            val docRef = db.collection("users").document(uid)
                .collection("transactions").document(transactionId)
            path = docRef.path
            docRef.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    fun observeChatMessages(userId: String): Flow<List<ChatMessage>> = flow {
        val uid = requireUserId(userId)
        val path = "users/$uid/chat_messages"
        emitAll(
            db.collection("users").document(uid).collection("chat_messages")
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        ChatMessage::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).sortedBy { it.createdAt?.seconds ?: Long.MAX_VALUE }
                        .thenByIfNeeded()
                }
                .catch { error ->
                    logStreamErrorIfActive(uid, error, OperationType.LIST, path)
                    throw error
                }
        )
    }

    private fun List<ChatMessage>.thenByIfNeeded(): List<ChatMessage> =
        sortedWith(
            compareBy<ChatMessage> { it.createdAt?.seconds ?: Long.MAX_VALUE }
                .thenBy { it.createdAt?.nanoseconds ?: Int.MAX_VALUE }
        )

    suspend fun addChatMessage(userId: String, role: String, content: String): Result<Unit> {
        var path = "users/$userId/chat_messages"
        return try {
            val uid = requireUserId(userId)
            val safeRole = if (role.equals("USER", ignoreCase = true)) "USER" else "ASSISTANT"
            val safeContent = content.trim().take(8000)
            require(safeContent.isNotEmpty()) { "نص الرسالة فارغ." }
            val docRef = db.collection("users").document(uid).collection("chat_messages").document()
            path = docRef.path
            val payload = mapOf(
                "userId" to uid,
                "role" to safeRole,
                "content" to safeContent,
                "createdAt" to FieldValue.serverTimestamp()
            )
            docRef.set(payload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun clearChatHistory(userId: String, messageIds: List<String>): Result<Unit> {
        val path = "users/$userId/chat_messages"
        return try {
            val uid = requireUserId(userId)
            if (messageIds.isEmpty()) return Result.success(Unit)
            val collection = db.collection("users").document(uid).collection("chat_messages")
            messageIds.chunked(400).forEach { chunk ->
                val batch = db.batch()
                chunk.forEach { msgId ->
                    if (msgId.isNotBlank()) batch.delete(collection.document(msgId))
                }
                batch.commit().await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    private fun logStreamErrorIfActive(
        uid: String,
        error: Throwable,
        operationType: OperationType,
        path: String
    ) {
        val firestoreError = generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()
        if (firestoreError == null && error is CancellationException) return
        val exceptionToLog = firestoreError ?: (error as? Exception)
        if (exceptionToLog != null && auth.currentUser?.uid == uid) {
            handleFirestoreError(exceptionToLog, operationType, path)
        }
    }
}
