package com.urujlabs.trackermap.work

import com.urujlabs.trackermap.core.insight.CrowdReport
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Talks to the optional community server (see docs/BACKEND.md). Only used after the person opts in and
 * sets a server. Reports carry app, version, tracker domains, companies, a coarse size bucket and
 * countries; never IPs, times, URLs or anything about the person.
 */
class CrowdClient(baseUrl: String) {
    private val base = baseUrl.trimEnd('/')

    init {
        require(base.startsWith("https://")) { "The community server must use https" }
    }

    fun upload(reports: List<CrowdReport>) {
        if (reports.isEmpty()) return
        val body = reports.joinToString(",", "[", "]") { it.toJson() }
        post("$base/v1/reports", body)
    }

    /** Raw JSON score for an app, e.g. before installing it. Null if the server has no data. */
    fun score(pkg: String): String? = get("$base/v1/apps/" + URLEncoder.encode(pkg, "UTF-8"))

    private fun post(url: String, json: String) {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"; c.doOutput = true; c.connectTimeout = 10_000; c.readTimeout = 15_000
            c.setRequestProperty("Content-Type", "application/json")
            c.outputStream.use { it.write(json.toByteArray()) }
            c.responseCode
        } finally {
            c.disconnect()
        }
    }

    private fun get(url: String): String? {
        val c = URL(url).openConnection() as HttpURLConnection
        return try {
            c.connectTimeout = 10_000; c.readTimeout = 15_000
            if (c.responseCode == 200) c.inputStream.bufferedReader().readText() else null
        } finally {
            c.disconnect()
        }
    }
}
