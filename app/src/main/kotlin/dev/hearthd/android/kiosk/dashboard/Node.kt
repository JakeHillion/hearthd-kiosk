package dev.hearthd.android.kiosk.dashboard

import org.json.JSONObject

/** The clusters of one endpoint of a hearthd node, by name, or null when it has none. */
fun JSONObject.clusters(endpoint: Int): JSONObject? =
    optJSONObject("endpoints")?.optJSONObject(endpoint.toString())?.optJSONObject("clusters")

/** A numeric attribute, or null when it is absent or hearthd doesn't know it. */
fun JSONObject.number(attribute: String): Double? =
    (opt(attribute) as? Number)?.toDouble()
