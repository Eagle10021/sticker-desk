package io.github.eagle10021.stickerlauncher.capsule

import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

/** The gestures on the capsule that can be given an action, with what each does to begin with. */
enum class Press(val key: String, val title: String, val usual: String) {
    Tap("capsuleTap", "Tap", "open"),
    Double("capsuleDoubleTap", "Double tap", "none"),
    Hold("capsuleHold", "Hold", "quick"),
    Left("capsuleSwipeLeft", "Swipe left", "switch"),
    Right("capsuleSwipeRight", "Swipe right", "switch"),
    Down("capsuleSwipeDown", "Swipe down", "notifications"),
    Up("capsuleSwipeUp", "Swipe up", "dismiss"),
}

/** What a gesture can do. An app is stored as "app:" followed by its component. */
val Deeds = listOf(
    "open" to "Open the card",
    "quick" to "Quick card",
    "switch" to "Switch activity or skip track",
    "dismiss" to "Put away",
    "play" to "Play or pause",
    "next" to "Next track",
    "previous" to "Previous track",
    "source" to "Open the app behind it",
    "torch" to "Flashlight",
    "notifications" to "Notifications",
    "settings" to "Quick settings",
    "screenshot" to "Screenshot",
    "lock" to "Lock the phone",
    "home" to "Home",
    "recents" to "Recent apps",
    "none" to "Nothing",
)

const val APP_DEED = "app:"

/** An app or a contact on the quick card. */
data class Shortcut(val name: String, val component: String = "", val number: String = "") {
    companion object {
        fun read(text: String?): List<Shortcut> = list(text) { Shortcut(it.getString("name"), it.optString("component"), it.optString("number")) }
        fun write(all: List<Shortcut>): String = JSONArray(all.map { JSONObject().put("name", it.name).put("component", it.component).put("number", it.number) }).toString()
    }
}

/** A barcode kept for showing at a counter: typed digits drawn as a barcode, or a chosen picture. */
data class PassCard(val id: String, val name: String, val code: String = "", val art: String = "") {
    companion object {
        fun read(text: String?): List<PassCard> = list(text) { PassCard(it.getString("id"), it.getString("name"), it.optString("code"), it.optString("art")) }
        fun write(all: List<PassCard>): String = JSONArray(all.map { JSONObject().put("id", it.id).put("name", it.name).put("code", it.code).put("art", it.art) }).toString()
    }
}

private fun <T> list(text: String?, make: (JSONObject) -> T): List<T> = runCatching {
    val array = JSONArray(text ?: "[]")
    (0 until array.length()).map { make(array.getJSONObject(it)) }
}.getOrDefault(emptyList())

fun SharedPreferences.deed(press: Press): String = getString(press.key, press.usual) ?: press.usual
