package com.tima.mobileassistant

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.telecom.TelecomManager
import android.provider.ContactsContract.CommonDataKinds.Phone as Row

object PhoneCalls {
    /** Blocking, call off the main thread. */
    fun numbers(context: Context): Result<List<Phone>> = runCatching {
        check(allowed(context, Manifest.permission.READ_CONTACTS)) { "Contacts permission is missing. Allow it in the app" }
        val columns = arrayOf(Row.DISPLAY_NAME, Row.NUMBER, Row.NORMALIZED_NUMBER, Row.TYPE, Row.LABEL)
        val cursor = checkNotNull(context.contentResolver.query(Row.CONTENT_URI, columns, null, null, null)) {
            "Couldn't read your contacts. Try again"
        }
        cursor.use {
            // Google, WhatsApp and others each store the same number, often written differently.
            val seen = mutableSetOf<Pair<String, String>>()
            buildList {
                while (it.moveToNext()) {
                    val name = it.getString(0) ?: continue
                    val number = it.getString(1) ?: continue
                    if (!seen.add(name to (it.getString(2) ?: number))) continue
                    add(Phone(name, number, Row.getTypeLabel(context.resources, it.getInt(3), it.getString(4)).toString()))
                }
            }
        }
    }

    @SuppressLint("MissingPermission") // Checked on the first line.
    fun call(context: Context, number: String): Result<Unit> = runCatching {
        check(allowed(context, Manifest.permission.CALL_PHONE)) { "Phone permission is missing. Allow it in the app" }
        check(number.isNotBlank()) { "There is no number to call" }
        if (BuildConfig.DEBUG) return@runCatching
        try {
            context.getSystemService(TelecomManager::class.java).placeCall(Uri.fromParts("tel", number, null), null)
        } catch (_: Exception) {
            // The original exception could contain the number.
            error("The call couldn't be started. Call from the Phone app")
        }
    }

    private fun allowed(context: Context, permission: String) =
        context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
}
