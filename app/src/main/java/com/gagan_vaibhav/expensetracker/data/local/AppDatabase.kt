package dev.spikeysanju.expensetracker.data.local

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import dev.spikeysanju.expensetracker.data.local.dao.InvestmentDao
import dev.spikeysanju.expensetracker.model.ChatMessage
import dev.spikeysanju.expensetracker.model.InvestmentSession
import dev.spikeysanju.expensetracker.model.Transaction

@Database(
    entities = [
        Transaction::class,
        ChatMessage::class,
        InvestmentSession::class
    ],
    version = 2,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {

    abstract fun getTransactionDao(): TransactionDao
    abstract fun investmentDao(): InvestmentDao   // ← now resolved via import above

    companion object {
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS investment_sessions (
                        id TEXT PRIMARY KEY NOT NULL,
                        investedAmount REAL NOT NULL,
                        riskAppetite TEXT NOT NULL,
                        goalName TEXT NOT NULL,
                        durationMonths INTEGER NOT NULL,
                        meanReturnPct TEXT NOT NULL,
                        varPct TEXT NOT NULL,
                        allocationSummary TEXT NOT NULL,
                        createdAt INTEGER NOT NULL,
                        messageCount INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                database.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS investment_chat_messages (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        sessionId TEXT NOT NULL,
                        role TEXT NOT NULL,
                        content TEXT NOT NULL,
                        timestamp INTEGER NOT NULL,
                        isError INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
            }
        }
    }
}
