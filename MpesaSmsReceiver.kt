package com.denitrack.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MpesaSmsReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return

        val messages = Telephony.Sms.Intents.getMessagesFromIntent(intent)
        val fullBody = StringBuilder()
        var senderAddress = ""

        for (sms in messages) {
            senderAddress = sms.originatingAddress ?: ""
            fullBody.append(sms.messageBody)
        }

        val body = fullBody.toString()
        if (!senderAddress.equals("MPESA", ignoreCase = true) && !body.contains("Confirmed. You have received Ksh", ignoreCase = true)) {
            return
        }

        parseAndApplyPayment(context, body)
    }

    companion object {
        fun parseAndApplyPayment(context: Context, smsBody: String): String {
            val receiptRegex = Regex("""^([A-Z0-9]{10})\s+Confirmed\.""", RegexOption.IGNORE_CASE)
            val amountRegex = Regex("""received\s+Ksh\s*([0-9,]+(?:\.[0-9]{1,2})?)""", RegexOption.IGNORE_CASE)
            val senderRegex = Regex("""from\s+([A-Z\s.'-]+?)\s+(0[17]\d{8}|254[17]\d{8})\s+on\b""", RegexOption.IGNORE_CASE)

            val receiptCode = receiptRegex.find(smsBody.trim())?.groupValues?.get(1)?.uppercase() ?: return "Invalid receipt format"
            val amountStr = amountRegex.find(smsBody)?.groupValues?.get(1)?.replace(",", "") ?: return "Amount not found"
            val amount = amountStr.toDoubleOrNull() ?: return "Invalid amount"

            val senderMatch = senderRegex.find(smsBody)
            val senderName = senderMatch?.groupValues?.get(1)?.trim() ?: ""
            val rawPhone = senderMatch?.groupValues?.get(2)?.trim() ?: ""
            val normalizedPhone = normalizeKenyanPhone(rawPhone)

            val prefs = context.getSharedPreferences("DeniTrackPrefs", Context.MODE_PRIVATE)
            val processedCodes = prefs.getStringSet("processed_codes", mutableSetOf())?.toMutableSet() ?: mutableSetOf()

            if (processedCodes.contains(receiptCode)) {
                return "Duplicate receipt $receiptCode ignored"
            }

            val clientsJson = prefs.getString("clients_json", "[]") ?: "[]"
            val clientsArray = JSONArray(clientsJson)
            var matchedIndex = -1

            for (i in 0 until clientsArray.length()) {
                val client = clientsArray.getJSONObject(i)
                val clientPhone = normalizeKenyanPhone(client.optString("phone", ""))
                if (normalizedPhone.isNotEmpty() && clientPhone == normalizedPhone) {
                    matchedIndex = i
                    break
                }
            }

            if (matchedIndex == -1 && senderName.isNotEmpty()) {
                for (i in 0 until clientsArray.length()) {
                    val client = clientsArray.getJSONObject(i)
                    val clientName = client.optString("name", "").trim()
                    if (clientName.equals(senderName, ignoreCase = true) ||
                        senderName.contains(clientName, ignoreCase = true)) {
                        matchedIndex = i
                        break
                    }
                }
            }

            if (matchedIndex == -1) {
                return "No matching debtor found for $senderName ($normalizedPhone)"
            }

            val client = clientsArray.getJSONObject(matchedIndex)
            val currentPaid = client.optDouble("paid", 0.0)
            client.put("paid", currentPaid + amount)

            val history = client.optJSONArray("payments") ?: JSONArray()
            val tx = JSONObject().apply {
                put("code", receiptCode)
                put("amount", amount)
                put("date", SimpleDateFormat("dd MMM yyyy, HH:mm", Locale.getDefault()).format(Date()))
                put("method", "M-Pesa Auto-SMS")
            }
            history.put(tx)
            client.put("payments", history)

            clientsArray.put(matchedIndex, client)
            processedCodes.add(receiptCode)

            prefs.edit()
                .putString("clients_json", clientsArray.toString())
                .putStringSet("processed_codes", processedCodes)
                .apply()

            val updateIntent = Intent("com.denitrack.app.LEDGER_UPDATED")
            context.sendBroadcast(updateIntent)

            val clientName = client.optString("name")
            Toast.makeText(context, "DeniTrack: KES $amount credited to $clientName ($receiptCode)", Toast.LENGTH_LONG).show()
            return "Updated $clientName: -KES $amount ($receiptCode)"
        }

        fun normalizeKenyanPhone(phone: String): String {
            val digits = phone.replace(Regex("""\D"""), "")
            return when {
                digits.startsWith("254") && digits.length == 12 -> "0" + digits.substring(3)
                digits.startsWith("7") && digits.length == 9 -> "0$digits"
                digits.startsWith("1") && digits.length == 9 -> "0$digits"
                else -> digits
            }
        }
    }
}
