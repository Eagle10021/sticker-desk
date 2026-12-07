package io.github.eagle10021.stickerlauncher

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory

/** An installed icon pack of the common kind (Nova, ADW, Go) and the icons it assigns to apps. */
class IconPack(private val context: Context, val packageName: String) {
    private val resources = context.packageManager.getResourcesForApplication(packageName)
    private val byComponent = HashMap<String, String>()
    private val byPackage = HashMap<String, String>()

    init { runCatching { read() } }

    private fun read() {
        val id = resources.getIdentifier("appfilter", "xml", packageName)
        val parser = if (id != 0) resources.getXml(id)
        else XmlPullParserFactory.newInstance().newPullParser().apply { setInput(resources.assets.open("appfilter.xml"), null) }
        while (parser.next() != XmlPullParser.END_DOCUMENT) {
            if (parser.eventType != XmlPullParser.START_TAG || parser.name != "item") continue
            val component = parser.getAttributeValue(null, "component") ?: continue
            val drawable = parser.getAttributeValue(null, "drawable") ?: continue
            // Written as ComponentInfo{package/Class}; the package alone is a fallback for other activities.
            val inner = component.substringAfter("{", "").substringBefore("}")
            if (inner.isEmpty()) continue
            byComponent[inner] = drawable
            byPackage.putIfAbsent(inner.substringBefore('/'), drawable)
        }
    }

    val size: Int get() = byComponent.size

    /** The pack's icon for the app, or null when it has none. */
    fun icon(component: ComponentName): Drawable? {
        val name = byComponent[component.flattenToString()] ?: byComponent[component.packageName + "/" + component.className.removePrefix(component.packageName)]
            ?: byPackage[component.packageName] ?: return null
        val id = resources.getIdentifier(name, "drawable", packageName).takeIf { it != 0 } ?: resources.getIdentifier(name, "mipmap", packageName)
        if (id == 0) return null
        return runCatching { resources.getDrawableForDensity(id, 640, null) ?: resources.getDrawable(id, null) }.getOrNull()
    }

    companion object {
        private val actions = listOf("org.adw.launcher.THEMES", "com.novalauncher.THEME", "com.gau.go.launcherex.theme", "com.fede.launcher.THEME_ICONPACK")

        /** Installed packs as package to label. */
        fun installed(context: Context): List<Pair<String, String>> {
            val pm = context.packageManager
            return actions.flatMap { pm.queryIntentActivities(Intent(it), PackageManager.GET_META_DATA) }
                .map { it.activityInfo.packageName to it.loadLabel(pm).toString() }
                .distinctBy { it.first }
                .sortedBy { it.second.lowercase() }
        }
    }
}
