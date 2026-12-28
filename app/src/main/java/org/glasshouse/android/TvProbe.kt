package org.glasshouse.android

import android.webkit.CookieManager
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import javax.net.ssl.SSLException

/**
 * Asks a TV's server whether it is there, and what it is. A TV that is off or
 * asleep drops packets rather than refusing them, so a WebView pointed at it
 * waits out the system's TCP timeout (minutes) on a blank page; these give up
 * in seconds. All of them block: call them off the main thread.
 */
object TvProbe {

    enum class Reach { ANSWERS, NO_ANSWER, UNTRUSTED_CERT }

    /**
     * What /api/stats says about the TV itself. [name] is the TV's own, such
     * as "LG C2 OLED", for naming a TV found on the network; [model] is LG's
     * model number, such as "OLED42C24LA".
     */
    data class Identity(
        val mac: String,
        val wakeOnLan: Boolean?,
        val name: String? = null,
        val model: String? = null,
    )

    /**
     * What is on screen: the input or app, SDR or an HDR format, and picture
     * mode; and the volume, for the card's quick controls. [volume] is null
     * where the level is not known, and [volumeKeys] false where nothing here
     * can change it.
     */
    data class Showing(
        val source: String?,
        val range: String?,
        val picture: String?,
        val volume: Int? = null,
        val volumeKeys: Boolean = false,
        val muted: Boolean = false,
    )

    /**
     * The server's power state. A TV can answer while dark: Active Standby
     * finishing panel maintenance, Always-on, Always Ready, or Screen off.
     * [label] is the server's name for the state.
     */
    data class Power(val on: Boolean, val label: String)

    /** [signIn] marks a TV with a password, where this phone has not signed in. */
    data class Status(
        val reach: Reach,
        val identity: Identity?,
        val power: Power?,
        val showing: Showing?,
        val signIn: Boolean = false,
    )

    /** What a control answers in place of the server's reason where the TV's password is needed. */
    const val SIGN_IN = "sign-in"

    /**
     * The cookies the dashboard's page has for an address. Signing in on a TV
     * with a password leaves one there, so the app's own requests are signed in
     * by the same page. A phone whose WebView is missing or updating has none.
     */
    internal var cookies: (String) -> String? = { url ->
        try { CookieManager.getInstance().getCookie(url) } catch (e: RuntimeException) { null }
    }

    private const val TIMEOUT_MS = 4000

    /** powerOn waits on the TV before it replies. */
    private const val CONTROL_TIMEOUT_MS = 15_000

    /** Any HTTP answer counts, even a 401 for a wrong token. */
    fun check(link: TvLink): Reach {
        val conn = open("${link.origin}/api/caps", TIMEOUT_MS) ?: return Reach.NO_ANSWER
        return try {
            conn.responseCode
            Reach.ANSWERS
        } catch (e: SSLException) {
            // A self-signed certificate behind a reverse proxy, typically.
            Reach.UNTRUSTED_CERT
        } catch (e: IOException) {
            Reach.NO_ANSWER
        } finally {
            conn.disconnect()
        }
    }

    /** Whether the TV answers and, when it does, what it says about itself. */
    fun status(link: TvLink): Status {
        val reach = check(link)
        if (reach != Reach.ANSWERS) return Status(reach, null, null, null)
        var signIn = false
        val stats = stats(link) { signIn = true }
        return Status(reach, stats?.let(::identityOf), stats?.let(::powerOf), stats?.let(::showingOf), signIn)
    }

    /**
     * The MAC address of the interface the TV is using, and its Wake-on-LAN
     * setting. Null when the TV does not answer, the token is wrong, or the
     * server is too old to report a MAC.
     */
    fun identify(link: TvLink): Identity? = stats(link)?.let(::identityOf)

    /**
     * Asks the server to bring the TV out of standby: its own powerOn, which
     * covers Active Standby, Always-on and Screen off. Null on success, or the
     * server's reason, such as power actions being off in its config.
     */
    fun powerOn(link: TvLink): String? = control(link, "powerOn")

    /** The remote's power key: standby, or Active Standby while the panel is cared for. */
    fun powerOff(link: TvLink): String? = control(link, "powerOff")

    /** One step of the remote's volume key, which also reaches a receiver on ARC. */
    fun volumeStep(link: TvLink, up: Boolean): String? = control(link, "volumeStep", if (up) 1 else -1)

    fun mute(link: TvLink, muted: Boolean): String? = control(link, "mute", muted)

    /**
     * One of the dashboard's controls. Null on success, or the server's
     * reason; empty when the TV gave none.
     */
    private fun control(link: TvLink, action: String, value: Any? = null): String? {
        val conn = open("${link.origin}/api/control${tokenQuery(link)}", CONTROL_TIMEOUT_MS) ?: return ""
        return try {
            conn.requestMethod = "POST"
            conn.doOutput = true
            // The server takes JSON only, and refuses a foreign Origin; none is sent.
            conn.setRequestProperty("Content-Type", "application/json")
            val request = JSONObject().put("action", action)
            if (value != null) request.put("value", value)
            conn.outputStream.use { it.write(request.toString().toByteArray()) }
            val code = conn.responseCode
            if (asksToSignIn(conn)) return SIGN_IN
            val body = (if (code < 400) conn.inputStream else conn.errorStream)
                ?.bufferedReader()?.use { it.readText() }.orEmpty()
            val reply = try { JSONObject(body) } catch (e: JSONException) { null }
            if (code == 200 && reply?.optBoolean("ok") == true) null else reply?.optString("error").orEmpty()
        } catch (e: IOException) {
            ""
        } finally {
            conn.disconnect()
        }
    }

    /**
     * Whether a Glasshouse server answers at [link] with its token: true for
     * a 200 from /api/caps, false for its 401, null for anything else (no
     * answer, or not Glasshouse). The 401 still names it: "bad or missing token".
     */
    fun tokenAccepted(link: TvLink, timeoutMs: Int): Boolean? {
        val conn = open("${link.origin}/api/caps${tokenQuery(link)}", timeoutMs) ?: return null
        return try {
            when (conn.responseCode) {
                200 -> JSONObject(conn.inputStream.bufferedReader().use { it.readText() }).optBoolean("ok")
                    .takeIf { it }
                401 -> conn.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                    .takeIf { it.contains("token") }?.let { false }
                else -> null
            }
        } catch (e: IOException) {
            null
        } catch (e: JSONException) {
            null
        } finally {
            conn.disconnect()
        }
    }

    /** A server with a password says so on every 401, whatever token was sent. */
    private fun asksToSignIn(conn: HttpURLConnection) =
        conn.responseCode == 401 && conn.getHeaderField("X-Glasshouse-Sign-In") != null

    private fun stats(link: TvLink, onSignIn: () -> Unit = {}): JSONObject? {
        val conn = open("${link.origin}/api/stats${tokenQuery(link)}", TIMEOUT_MS) ?: return null
        return try {
            if (asksToSignIn(conn)) onSignIn()
            if (conn.responseCode != 200) return null
            JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
        } catch (e: IOException) {
            null
        } catch (e: JSONException) {
            null
        } finally {
            conn.disconnect()
        }
    }

    private fun identityOf(stats: JSONObject): Identity? {
        val mac = WakeOnLan.normaliseMac(stats.optString("mac")) ?: return null
        val device = stats.optJSONObject("device")
        return Identity(
            mac = mac,
            wakeOnLan = if (stats.has("wakeOnLan")) stats.optBoolean("wakeOnLan") else null,
            name = device?.optString("name").orEmpty().ifEmpty { null },
            model = device?.optString("model").orEmpty().ifEmpty { null },
        )
    }

    private fun showingOf(stats: JSONObject): Showing? {
        val picture = stats.optJSONObject("picture")
        val showing = Showing(
            source = stats.optString("app_name").ifEmpty { null },
            range = picture?.optString("dynamicRange").orEmpty().ifEmpty { null },
            picture = picture?.optString("mode").orEmpty().ifEmpty { null },
            volume = volumeOf(stats.opt("volume"), stats.opt("sound_system_volume")),
            // A server from before volume_control says none by a volume of null.
            volumeKeys = when (stats.optString("volume_control")) {
                "none" -> false
                "" -> !stats.isNull("volume")
                else -> true
            },
            muted = stats.optBoolean("muted"),
        )
        return showing.takeIf { it.source != null || it.range != null || it.picture != null }
    }

    /**
     * The level to show: a sound system's own over ARC where the server
     * follows it, else the TV's. Not the TV's in its place while the sound
     * system has yet to say: that count is not what is heard.
     */
    internal fun volumeOf(tv: Any?, system: Any?): Int? = ((system ?: tv) as? Number)?.toInt()

    private fun powerOf(stats: JSONObject): Power? {
        val p = stats.optJSONObject("powerState") ?: return null
        val on = p.optBoolean("systemOn") && p.optBoolean("screenOn")
        return Power(on, p.optString("label"))
    }

    private fun tokenQuery(link: TvLink) =
        if (link.token.isEmpty()) "" else "?k=" + URLEncoder.encode(link.token, "UTF-8")

    private fun open(url: String, timeoutMs: Int): HttpURLConnection? = try {
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = timeoutMs
            readTimeout = timeoutMs
            instanceFollowRedirects = false
            cookies(url)?.takeIf { it.isNotEmpty() }?.let { setRequestProperty("Cookie", it) }
        }
    } catch (e: IOException) {
        null
    }
}
