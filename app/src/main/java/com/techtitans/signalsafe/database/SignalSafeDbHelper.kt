package com.techtitans.signalsafe.database

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.techtitans.signalsafe.models.DeliveryStatus
import com.techtitans.signalsafe.models.EmergencyContact
import com.techtitans.signalsafe.models.Message

class SignalSafeDbHelper(context: Context) : SQLiteOpenHelper(
    context,
    DATABASE_NAME,
    null,
    DATABASE_VERSION
) {
    companion object {
        private const val DATABASE_NAME = "signalsafe.db"
        private const val DATABASE_VERSION = 1

        private const val TABLE_MESSAGES = "messages"
        private const val TABLE_CONTACTS = "contacts"

        @Volatile
        private var instance: SignalSafeDbHelper? = null

        fun getInstance(context: Context): SignalSafeDbHelper {
            return instance ?: synchronized(this) {
                instance ?: SignalSafeDbHelper(context.applicationContext).also { instance = it }
            }
        }
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE $TABLE_MESSAGES (
                id TEXT PRIMARY KEY,
                sender_id TEXT NOT NULL,
                sender_name TEXT NOT NULL,
                receiver_id TEXT NOT NULL,
                content TEXT NOT NULL,
                timestamp INTEGER NOT NULL,
                is_incoming INTEGER NOT NULL,
                is_sos INTEGER NOT NULL DEFAULT 0,
                status INTEGER NOT NULL DEFAULT 0,
                latitude REAL,
                longitude REAL,
                hop_count INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )

        db.execSQL(
            """
            CREATE TABLE $TABLE_CONTACTS (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                name TEXT NOT NULL,
                device_id TEXT NOT NULL,
                note TEXT DEFAULT ''
            )
            """.trimIndent()
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        db.execSQL("DROP TABLE IF EXISTS $TABLE_MESSAGES")
        db.execSQL("DROP TABLE IF EXISTS $TABLE_CONTACTS")
        onCreate(db)
    }

    fun insertMessage(msg: Message): Boolean {
        val db = writableDatabase
        val cv = ContentValues().apply {
            put("id", msg.id)
            put("sender_id", msg.senderId)
            put("sender_name", msg.senderName)
            put("receiver_id", msg.receiverId)
            put("content", msg.content)
            put("timestamp", msg.timestamp)
            put("is_incoming", if (msg.isIncoming) 1 else 0)
            put("is_sos", if (msg.isSos) 1 else 0)
            put("status", msg.status.code)
            if (msg.latitude != null) put("latitude", msg.latitude) else putNull("latitude")
            if (msg.longitude != null) put("longitude", msg.longitude) else putNull("longitude")
            put("hop_count", msg.hopCount)
        }
        val res = db.insertWithOnConflict(TABLE_MESSAGES, null, cv, SQLiteDatabase.CONFLICT_IGNORE)
        return res != -1L
    }

    fun updateMessageStatus(messageId: String, status: DeliveryStatus) {
        val cv = ContentValues().apply { put("status", status.code) }
        writableDatabase.update(TABLE_MESSAGES, cv, "id = ?", arrayOf(messageId))
    }

    fun getAllMessages(): List<Message> {
        val list = mutableListOf<Message>()
        val cursor = readableDatabase.rawQuery(
            "SELECT * FROM $TABLE_MESSAGES ORDER BY timestamp ASC",
            null
        )
        cursor.use {
            while (it.moveToNext()) {
                val latIdx = it.getColumnIndexOrThrow("latitude")
                val lonIdx = it.getColumnIndexOrThrow("longitude")
                list.add(
                    Message(
                        id = it.getString(it.getColumnIndexOrThrow("id")),
                        senderId = it.getString(it.getColumnIndexOrThrow("sender_id")),
                        senderName = it.getString(it.getColumnIndexOrThrow("sender_name")),
                        receiverId = it.getString(it.getColumnIndexOrThrow("receiver_id")),
                        content = it.getString(it.getColumnIndexOrThrow("content")),
                        timestamp = it.getLong(it.getColumnIndexOrThrow("timestamp")),
                        isIncoming = it.getInt(it.getColumnIndexOrThrow("is_incoming")) == 1,
                        isSos = it.getInt(it.getColumnIndexOrThrow("is_sos")) == 1,
                        status = DeliveryStatus.fromCode(it.getInt(it.getColumnIndexOrThrow("status"))),
                        latitude = if (it.isNull(latIdx)) null else it.getDouble(latIdx),
                        longitude = if (it.isNull(lonIdx)) null else it.getDouble(lonIdx),
                        hopCount = it.getInt(it.getColumnIndexOrThrow("hop_count"))
                    )
                )
            }
        }
        return list
    }

    fun getLatestIncomingMessage(): Message? {
        val cursor = readableDatabase.rawQuery(
            "SELECT * FROM $TABLE_MESSAGES WHERE is_incoming = 1 ORDER BY timestamp DESC LIMIT 1",
            null
        )
        cursor.use {
            if (it.moveToFirst()) {
                val latIdx = it.getColumnIndexOrThrow("latitude")
                val lonIdx = it.getColumnIndexOrThrow("longitude")
                return Message(
                    id = it.getString(it.getColumnIndexOrThrow("id")),
                    senderId = it.getString(it.getColumnIndexOrThrow("sender_id")),
                    senderName = it.getString(it.getColumnIndexOrThrow("sender_name")),
                    receiverId = it.getString(it.getColumnIndexOrThrow("receiver_id")),
                    content = it.getString(it.getColumnIndexOrThrow("content")),
                    timestamp = it.getLong(it.getColumnIndexOrThrow("timestamp")),
                    isIncoming = true,
                    isSos = it.getInt(it.getColumnIndexOrThrow("is_sos")) == 1,
                    status = DeliveryStatus.fromCode(it.getInt(it.getColumnIndexOrThrow("status"))),
                    latitude = if (it.isNull(latIdx)) null else it.getDouble(latIdx),
                    longitude = if (it.isNull(lonIdx)) null else it.getDouble(lonIdx),
                    hopCount = it.getInt(it.getColumnIndexOrThrow("hop_count"))
                )
            }
        }
        return null
    }

    fun clearMessages() {
        writableDatabase.delete(TABLE_MESSAGES, null, null)
    }

    fun insertContact(contact: EmergencyContact): Long {
        val cv = ContentValues().apply {
            put("name", contact.name)
            put("device_id", contact.deviceId)
            put("note", contact.note)
        }
        return writableDatabase.insert(TABLE_CONTACTS, null, cv)
    }

    fun getAllContacts(): List<EmergencyContact> {
        val list = mutableListOf<EmergencyContact>()
        val cursor = readableDatabase.rawQuery(
            "SELECT * FROM $TABLE_CONTACTS ORDER BY name ASC",
            null
        )
        cursor.use {
            while (it.moveToNext()) {
                list.add(
                    EmergencyContact(
                        id = it.getLong(it.getColumnIndexOrThrow("id")),
                        name = it.getString(it.getColumnIndexOrThrow("name")),
                        deviceId = it.getString(it.getColumnIndexOrThrow("device_id")),
                        note = it.getString(it.getColumnIndexOrThrow("note"))
                    )
                )
            }
        }
        return list
    }

    fun deleteContact(id: Long) {
        writableDatabase.delete(TABLE_CONTACTS, "id = ?", arrayOf(id.toString()))
    }
}
