package com.finance.finance

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import org.jetbrains.compose.ui.tooling.preview.Preview
import com.finance.graphql.GetCreditCardsDebtQuery
import com.finance.graphql.SaveUnbilledExpensesMutation
import com.finance.graphql.LogsSubscription
import com.finance.graphql.apolloClient

// ── Colour tokens ─────────────────────────────────────────────────────────────
private val BgDeep       = Color(0xFF0D1117)
private val BgCard       = Color(0xFF161B22)
private val BgHighlight  = Color(0xFF1F2D1F)
private val BgLog        = Color(0xFF0D1117)
private val Accent       = Color(0xFF58A6FF)
private val AccentGreen  = Color(0xFF3FB950)
private val AccentRed    = Color(0xFFF85149)
private val AccentYellow = Color(0xFFD29922)
private val TextPrimary  = Color(0xFFE6EDF3)
private val TextMuted    = Color(0xFF8B949E)
private val Divider      = Color(0xFF30363D)

private fun logColor(level: String?): Color = when (level?.uppercase()) {
    "ERROR" -> AccentRed
    "WARN"  -> AccentYellow
    "INFO"  -> Accent
    else    -> TextMuted
}

// ── Entry point ───────────────────────────────────────────────────────────────
@Composable
@Preview
fun App() {
    MaterialTheme(
        colorScheme = darkColorScheme(
            background   = BgDeep,
            surface      = BgCard,
            primary      = Accent,
            onBackground = TextPrimary,
            onSurface    = TextPrimary,
        )
    ) {
        val scope = rememberCoroutineScope()

        var isLoading     by remember { mutableStateOf(true) }
        var errorMessage  by remember { mutableStateOf<String?>(null) }
        var debtData      by remember { mutableStateOf<GetCreditCardsDebtQuery.GetCreditCardsDebt?>(null) }
        var retryTrigger  by remember { mutableStateOf(0) }
        var isSaving      by remember { mutableStateOf(false) }
        var saveError     by remember { mutableStateOf<String?>(null) }
        var savedExpenses by remember { mutableStateOf<List<SaveUnbilledExpensesMutation.SaveUnbilledExpense>>(emptyList()) }
        var logs          by remember { mutableStateOf<List<LogsSubscription.ExpenseLogs>>(emptyList()) }

        LaunchedEffect(retryTrigger) {
            isLoading    = true
            errorMessage = null
            try {
                val response  = apolloClient.query(GetCreditCardsDebtQuery()).execute()
                val exception = response.exception
                val data      = response.data
                when {
                    exception != null -> {
                        exception.printStackTrace()
                        errorMessage = buildString {
                            append("Error: ${exception.message}\n")
                            append("Type: ${exception::class.simpleName}\n")
                            exception.cause?.let {
                                append("Cause: ${it.message}\n")
                                append("Cause Type: ${it::class.simpleName}\n")
                            }
                            append("\nStack trace:\n")
                            append(exception.stackTraceToString())
                        }
                    }
                    data == null -> errorMessage = "No data returned"
                    else         -> debtData = data.getCreditCardsDebt
                }
            } catch (e: Exception) {
                e.printStackTrace()
                errorMessage = "Unexpected error: ${e.message}\n${e.stackTraceToString()}"
            }
            isLoading = false
        }

        val onSave: () -> Unit = {
            scope.launch {
                isSaving      = true
                saveError     = null
                savedExpenses = emptyList()
                logs          = emptyList()

                // Channel used as a one-shot signal: the subscription coroutine sends
                // a Unit as soon as the first response arrives (meaning the WS handshake
                // is complete and the server is streaming). We await that before firing
                // the mutation so no early log messages are missed.
                val ready = Channel<Unit>(capacity = 1)

                val subscriptionJob = launch {
                    try {
                        val signalled = false
                        apolloClient
                            .subscription(LogsSubscription())
                            .toFlow()
                            .collect { response ->
                                if (!signalled) {
                                    ready.trySend(Unit)
                                }
                                response.data?.expenseLogs?.let { log ->
                                    logs = logs + log
                                }
                            }
                    } catch (_: Exception) {
                        // Cancelled normally once mutation finishes
                    }
                }

                // Wait until the subscription is confirmed ready, with a 5s safety timeout
                // so we don't block forever if the WS connection fails
                try {
                    kotlinx.coroutines.withTimeout(5_000) { ready.receive() }
                } catch (_: Exception) {
                    // Timed out — proceed anyway rather than blocking the mutation
                }

                try {
                    val response  = apolloClient.mutation(SaveUnbilledExpensesMutation()).execute()
                    val exception = response.exception
                    val data      = response.data
                    when {
                        exception != null -> {
                            exception.printStackTrace()
                            saveError = "Save failed: ${exception.message}"
                        }
                        data == null -> saveError = "Save returned no data"
                        else -> {
                            savedExpenses = data.saveUnbilledExpenses
                            retryTrigger++
                        }
                    }
                } catch (e: Exception) {
                    e.printStackTrace()
                    saveError = "Unexpected save error: ${e.message}"
                } finally {
                    subscriptionJob.cancel()
                    isSaving = false
                }
            }
        }

        Box(modifier = Modifier.fillMaxSize().background(BgDeep)) {
            when {
                isLoading            -> LoadingView()
                errorMessage != null -> ErrorView(errorMessage!!) { retryTrigger++ }
                debtData     != null -> DebtDashboard(
                    data          = debtData!!,
                    onRefresh     = { retryTrigger++ },
                    onSave        = onSave,
                    isSaving      = isSaving,
                    saveError     = saveError,
                    savedExpenses = savedExpenses,
                    logs          = logs
                )
                else -> Text("No data", color = TextMuted, modifier = Modifier.align(Alignment.Center))
            }
        }
    }
}

// ── Loading ───────────────────────────────────────────────────────────────────
@Composable
private fun BoxScope.LoadingView() {
    Column(
        modifier = Modifier.align(Alignment.Center),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        CircularProgressIndicator(color = Accent)
        Text("Loading transactions…", color = TextMuted, fontSize = 14.sp)
    }
}

// ── Error ─────────────────────────────────────────────────────────────────────
@Composable
private fun ErrorView(message: String, onRetry: () -> Unit) {
    Column(
        modifier = Modifier
            .padding(16.dp)
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text     = message,
            color    = AccentRed,
            style    = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(bottom = 16.dp)
        )
        Button(onClick = onRetry, colors = ButtonDefaults.buttonColors(containerColor = AccentRed)) {
            Text("Retry")
        }
    }
}

// ── Main dashboard ────────────────────────────────────────────────────────────
@Composable
private fun DebtDashboard(
    data          : GetCreditCardsDebtQuery.GetCreditCardsDebt,
    onRefresh     : () -> Unit,
    onSave        : () -> Unit,
    isSaving      : Boolean,
    saveError     : String?,
    savedExpenses : List<SaveUnbilledExpensesMutation.SaveUnbilledExpense>,
    logs          : List<LogsSubscription.ExpenseLogs>
) {
    LazyColumn(
        modifier            = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        contentPadding      = PaddingValues(vertical = 20.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment     = Alignment.Top
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text          = data.month,
                        color         = TextMuted,
                        fontSize      = 12.sp,
                        fontWeight    = FontWeight.Medium,
                        letterSpacing = 1.5.sp
                    )
                    Text(
                        text       = formatAmount(data.totalDebt),
                        color      = TextPrimary,
                        fontSize   = 32.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text("Total debt", color = TextMuted, fontSize = 13.sp)
                }
                Text(
                    text     = "↻",
                    color    = Accent,
                    fontSize = 22.sp,
                    modifier = Modifier.clickable { onRefresh() }.padding(4.dp)
                )
            }
            Spacer(Modifier.height(12.dp))

            Button(
                onClick  = onSave,
                enabled  = !isSaving,
                modifier = Modifier.fillMaxWidth(),
                colors   = ButtonDefaults.buttonColors(containerColor = AccentGreen)
            ) {
                if (isSaving) {
                    CircularProgressIndicator(
                        color       = BgDeep,
                        modifier    = Modifier.size(16.dp),
                        strokeWidth = 2.dp
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("Saving…", color = BgDeep, fontWeight = FontWeight.SemiBold)
                } else {
                    Text("Refresh unbilled expenses", color = BgDeep, fontWeight = FontWeight.SemiBold)
                }
            }

            if (saveError != null) {
                Spacer(Modifier.height(8.dp))
                Text(saveError, color = AccentRed, fontSize = 12.sp)
            }

            Spacer(Modifier.height(8.dp))
            HorizontalDivider(color = Divider)
        }

        if (isSaving || logs.isNotEmpty()) {
            item { LogPanel(logs = logs, isSaving = isSaving) }
        }

        if (savedExpenses.isNotEmpty()) {
            item {
                Column(
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(BgHighlight)
                        .padding(vertical = 4.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment     = Alignment.CenterVertically
                    ) {
                        Text("New saved expenses", color = AccentGreen, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                        Text("${savedExpenses.size}", color = AccentGreen, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    }
                    savedExpenses.forEach { expense -> SavedExpenseRow(expense) }
                }
            }
        }

        data.creditCards.forEach { card ->
            item(key = card.creditCard) { CreditCardSection(card) }
        }
    }
}

// ── Log panel ─────────────────────────────────────────────────────────────────
@Composable
private fun LogPanel(
    logs     : List<LogsSubscription.ExpenseLogs>,
    isSaving : Boolean
) {
    val listState = rememberLazyListState()

    LaunchedEffect(logs.size) {
        if (logs.isNotEmpty()) listState.animateScrollToItem(logs.size - 1)
    }

    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(BgLog)
            .fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment     = Alignment.CenterVertically
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment     = Alignment.CenterVertically
            ) {
                if (isSaving) {
                    CircularProgressIndicator(
                        color       = AccentGreen,
                        modifier    = Modifier.size(10.dp),
                        strokeWidth = 2.dp
                    )
                }
                Text(
                    text          = if (isSaving) "Live logs" else "Logs",
                    color         = TextMuted,
                    fontSize      = 11.sp,
                    fontWeight    = FontWeight.Medium,
                    letterSpacing = 1.sp
                )
            }
            Text("${logs.size} messages", color = TextMuted, fontSize = 11.sp)
        }

        HorizontalDivider(color = Divider)

        if (logs.isEmpty()) {
            Text(
                text       = "Waiting for logs…",
                color      = TextMuted,
                fontSize   = 12.sp,
                modifier   = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                fontFamily = FontFamily.Monospace
            )
        } else {
            LazyColumn(
                state          = listState,
                modifier       = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 240.dp),
                contentPadding = PaddingValues(vertical = 4.dp)
            ) {
                items(logs) { log -> LogRow(log) }
            }
        }
    }
}

// ── Single log row ────────────────────────────────────────────────────────────
@Composable
private fun LogRow(log: LogsSubscription.ExpenseLogs) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 3.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment     = Alignment.Top
    ) {
        Text(
            text       = log.timestamp.takeLast(12),
            color      = TextMuted,
            fontSize   = 11.sp,
            fontFamily = FontFamily.Monospace,
            modifier   = Modifier.width(80.dp)
        )
        Text(
            text       = log.level.uppercase().take(5).padEnd(5),
            color      = logColor(log.level),
            fontSize   = 11.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            modifier   = Modifier.width(44.dp)
        )
        Column(modifier = Modifier.weight(1f)) {
            if (log.context.isNotBlank()) {
                Text(text = log.context, color = TextMuted, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
            }
            Text(text = log.message, color = TextPrimary, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
        }
    }
}

// ── Saved expense row ─────────────────────────────────────────────────────────
@Composable
private fun SavedExpenseRow(expense: SaveUnbilledExpensesMutation.SaveUnbilledExpense) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment     = Alignment.Top
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(expense.description, color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 2)
            val meta = listOfNotNull(
                expense.location?.takeIf { it.isNotBlank() },
                expense.date,
                installmentLabel(expense.currentInstallment, expense.totalInstallments)
            ).joinToString(" · ")
            if (meta.isNotEmpty()) Text(meta, color = TextMuted, fontSize = 11.sp)
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(formatAmount(expense.monthlyAmount), color = AccentGreen, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            if (expense.totalInstallments > 1) {
                Text("of ${formatAmount(expense.totalAmount)}", color = TextMuted, fontSize = 11.sp)
            }
        }
    }
}

// ── Per-card collapsible section ──────────────────────────────────────────────
@Composable
private fun CreditCardSection(card: GetCreditCardsDebtQuery.CreditCard) {
    var expanded by remember { mutableStateOf(true) }

    Column(modifier = Modifier.clip(RoundedCornerShape(12.dp)).background(BgCard)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { expanded = !expanded }
                .padding(horizontal = 16.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment     = Alignment.CenterVertically
        ) {
            Text(card.creditCard, color = TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
            Text(if (expanded) "▲" else "▼", color = TextMuted, fontSize = 11.sp)
        }

        AnimatedVisibility(visible = expanded, enter = expandVertically(), exit = shrinkVertically()) {
            Column {
                card.billedStatements?.let { billed ->
                    CollapsibleStatementSection(
                        label = "${billed.billingPeriodStart} – ${billed.billingPeriodEnd}",
                        total = billed.total,
                        color = Accent
                    ) {
                        billed.transactions.forEach { group ->
                            group.transactions.forEach { tx -> BilledTransactionRow(tx) }
                        }
                    }
                }
                card.unbilledStatements?.let { unbilled ->
                    CollapsibleStatementSection(label = "Unbilled", total = unbilled.total, color = AccentGreen) {
                        unbilled.transactions.forEach { group ->
                            group.transactions.forEach { tx -> UnbilledTransactionRow(tx) }
                        }
                    }
                }
            }
        }
    }
}

// ── Generic collapsible statement header + content ────────────────────────────
@Composable
private fun CollapsibleStatementSection(
    label   : String,
    total   : Double,
    color   : Color,
    content : @Composable ColumnScope.() -> Unit
) {
    var expanded by remember { mutableStateOf(false) }

    HorizontalDivider(color = Divider, modifier = Modifier.padding(horizontal = 16.dp))

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { expanded = !expanded }
            .padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment     = Alignment.CenterVertically
    ) {
        Text(text = label, color = color, fontWeight = FontWeight.Medium, fontSize = 13.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(text = formatAmount(total), color = TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            Text(if (expanded) "▲" else "▼", color = TextMuted, fontSize = 10.sp)
        }
    }

    AnimatedVisibility(visible = expanded, enter = expandVertically(), exit = shrinkVertically()) {
        Column(content = content)
    }
}

// ── Billed transaction row (Transaction1) ─────────────────────────────────────
@Composable
private fun BilledTransactionRow(tx: GetCreditCardsDebtQuery.Transaction1) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment     = Alignment.Top
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(tx.description, color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 2)
            val meta = listOfNotNull(
                tx.location.takeIf { it.isNotBlank() },
                tx.date,
                installmentLabel(tx.currentInstallment, tx.totalInstallments)
            ).joinToString(" · ")
            if (meta.isNotEmpty()) Text(meta, color = TextMuted, fontSize = 11.sp)
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(formatAmount(tx.monthlyAmount), color = TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            if (tx.totalInstallments > 1) Text("of ${formatAmount(tx.totalAmount)}", color = TextMuted, fontSize = 11.sp)
        }
    }
}

// ── Unbilled transaction row (Transaction3) ───────────────────────────────────
@Composable
private fun UnbilledTransactionRow(tx: GetCreditCardsDebtQuery.Transaction3) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment     = Alignment.Top
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(tx.description, color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 2)
            val meta = listOfNotNull(
                tx.location.takeIf { it.isNotBlank() },
                tx.date,
                installmentLabel(tx.currentInstallment, tx.totalInstallments)
            ).joinToString(" · ")
            if (meta.isNotEmpty()) Text(meta, color = TextMuted, fontSize = 11.sp)
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(formatAmount(tx.monthlyAmount), color = TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            if (tx.totalInstallments > 1) Text("of ${formatAmount(tx.totalAmount)}", color = TextMuted, fontSize = 11.sp)
        }
    }
}

// ── Helpers ───────────────────────────────────────────────────────────────────
private fun formatAmount(value: Double): String {
    val sign = if (value < 0) "-" else ""
    val whole = kotlin.math.abs(value).toLong()
    val withSeparators = whole.toString().reversed().chunked(3).joinToString(".").reversed()
    return "${sign}$$withSeparators"
}

private fun installmentLabel(current: Int, total: Int): String? {
    if (total <= 1) return null
    return "installment $current/$total"
}