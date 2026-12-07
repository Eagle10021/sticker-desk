package io.github.eagle10021.stickerlauncher

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Base64
import org.json.JSONObject

/**
 * Takes a layout sent from a computer over adb (tools/import-pixel-layout.py). Only senders
 * holding the DUMP permission, which adb's shell has and ordinary apps cannot get, may send it.
 */
class ImportLayout : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val text = runCatching { String(Base64.decode(intent.getStringExtra("layout64"), Base64.DEFAULT)) }.getOrNull()
        val result = runCatching { (Store.live ?: Store(context)).importLayout(JSONObject(text!!)) }
        resultData = if (result.isSuccess) "imported" else "failed: ${result.exceptionOrNull()?.message}"
    }
}
