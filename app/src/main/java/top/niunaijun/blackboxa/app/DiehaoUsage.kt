package top.niunaijun.blackboxa.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.Drawable
import androidx.core.content.edit
import androidx.core.graphics.drawable.RoundedBitmapDrawableFactory
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * 叠号导出的数据：分身读 diehao-usage.json 自动显示额度和邀请码。
 * 文件由叠号那边写（仓库 shuting52/10-05landezhaole，diehao-usage.json）。
 * 额度和邀请码只放 Muse 进程内存、不落盘（已取证），分身读不到，只能读这个文件。
 * 分身登的是哪个号靠 MuseIdentity 读明文身份自动认（邮箱匹配 / meta id 绑定），
 * 长按菜单手动关联是兜底和纠正入口。
 */
object DiehaoUsage {

    const val DATA_URL =
        "https://raw.githubusercontent.com/shuting52/10-05landezhaole/main/diehao-usage.json"

    private const val FALLBACK_URL =
        "https://raw.githubusercontent.com/shuting52/10-05landezhaole/main/muse-usage.json"

    private const val PREFS_NAME = "DiehaoUsage"
    private const val KEY_CACHE = "cache_json"
    private const val KEY_CACHE_TIME = "cache_time"
    private const val THROTTLE_MS = 60 * 60 * 1000L

    data class Account(
        val emailSha256: String,
        val emailMasked: String,
        val usedPct: Int,
        val resetText: String,
        val additionalUsedPct: Int,
        val additionalLeft: String,
        val inviteCode: String?,
        val inviteRemaining: Int?,
        val avatarUrl: String?
    )

    private fun linkKey(spaceId: Int, realUserId: Int, packageName: String) =
        "MuseAccount|$spaceId|$realUserId|$packageName"

    fun sha256Hex(input: String): String {
        val bytes = java.security.MessageDigest.getInstance("SHA-256")
            .digest(input.trim().toLowerCase().toByteArray(Charsets.UTF_8))
        val sb = StringBuilder()
        for (b in bytes) sb.append(String.format("%02x", b.toInt() and 0xFF))
        return sb.toString()
    }

    fun getLinkedSha256(context: Context, spaceId: Int, realUserId: Int, packageName: String): String? =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(linkKey(spaceId, realUserId, packageName), null)

    fun setLinkedSha256(context: Context, spaceId: Int, realUserId: Int, packageName: String, sha256: String?) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit {
            if (sha256 == null) remove(linkKey(spaceId, realUserId, packageName))
            else putString(linkKey(spaceId, realUserId, packageName), sha256)
        }
    }

    // 解析过的账号表只缓存一份，列表滚动时不再反复解析 JSON。
    @Volatile
    private var cachedAccounts: List<Account>? = null

    @Volatile
    private var cachedJson: String? = null

    /** 当前缓存里的账号表（没拉到过就是空）。主线程读，只做显示。 */
    fun getAccounts(context: Context): List<Account> {
        val json = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_CACHE, null) ?: return emptyList()
        if (json == cachedJson && cachedAccounts != null) return cachedAccounts!!
        return try {
            val parsed = parseAccounts(json)
            cachedJson = json
            cachedAccounts = parsed
            parsed
        } catch (e: Exception) {
            CrashLog.bread("DiehaoUsage parse cache failed: ${e.message}")
            emptyList()
        }
    }

    fun accountFor(context: Context, spaceId: Int, realUserId: Int, packageName: String): Account? {
        val sha = getLinkedSha256(context, spaceId, realUserId, packageName) ?: return null
        return accountBySha(context, sha)
    }

    fun accountBySha(context: Context, sha256: String): Account? =
        getAccounts(context).firstOrNull { it.emailSha256 == sha256 }

    /** 身份里读到的邮箱直接匹配叠号账号，不用手动关联。 */
    fun accountByEmail(context: Context, email: String): Account? =
        accountBySha(context, sha256Hex(email))

    // meta_account_id -> emailSha256 绑定：手动关联过一次的账号，
    // 同账号的其它分身靠 meta id 自动认，不用一个个绑。
    private fun metaBindKey(metaAccountId: String) = "metaBind|$metaAccountId"

    fun getMetaBindSha(context: Context, metaAccountId: String): String? =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(metaBindKey(metaAccountId), null)

    fun setMetaBindSha(context: Context, metaAccountId: String, sha256: String) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit {
            putString(metaBindKey(metaAccountId), sha256)
        }
    }

    /** 这个分身对应叠号哪个账号：手动关联优先，其次身份邮箱自动匹配，其次 meta id 绑定。 */
    fun resolveAccount(
        context: Context, spaceId: Int, realUserId: Int, packageName: String,
        identity: MuseIdentity.Identity?
    ): Account? =
        accountFor(context, spaceId, realUserId, packageName)
            ?: identity?.email?.let { accountByEmail(context, it) }
            ?: identity?.metaAccountId?.let { meta ->
                getMetaBindSha(context, meta)?.let { accountBySha(context, it) }
            }

    /**
     * 拉取并缓存。force=true 跳过 1 小时节流。onDone 在后台线程回调，
     * 调用方自己回到主线程再刷新列表。
     */
    fun fetch(context: Context, force: Boolean, onDone: ((Boolean) -> Unit)? = null) {
        Thread {
            var ok = false
            try {
                val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                val last = prefs.getLong(KEY_CACHE_TIME, 0)
                if (!force && System.currentTimeMillis() - last < THROTTLE_MS &&
                    prefs.contains(KEY_CACHE)
                ) {
                    onDone?.invoke(true)
                    return@Thread
                }
                val json = httpGet(DATA_URL) ?: httpGet(FALLBACK_URL)
                if (json != null) {
                    parseAccounts(json) // 先验一下格式，坏文件不进缓存
                    prefs.edit {
                        putString(KEY_CACHE, json)
                        putLong(KEY_CACHE_TIME, System.currentTimeMillis())
                    }
                    ok = true
                }
            } catch (e: Exception) {
                CrashLog.bread("DiehaoUsage fetch failed: ${e.message}")
            }
            onDone?.invoke(ok)
        }.start()
    }

    private fun httpGet(url: String): String? {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20000
            readTimeout = 20000
            setRequestProperty("User-Agent", "Shuting-Fenshen")
        }
        return try {
            if (conn.responseCode != 200) return null
            conn.inputStream.bufferedReader().use { it.readText() }
        } catch (e: Exception) {
            null
        } finally {
            conn.disconnect()
        }
    }

    /** diehao-usage.json：{"accounts":[...]}；老 muse-usage.json：顶层单账号字段，包成一个账号。 */
    fun parseAccounts(json: String): List<Account> {
        val root = JSONObject(json)
        val arr: JSONArray? = root.optJSONArray("accounts")
        if (arr != null) {
            val out = ArrayList<Account>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                out.add(
                    Account(
                        emailSha256 = o.optString("emailSha256"),
                        emailMasked = o.optString("emailMasked"),
                        usedPct = o.optInt("usedPct", -1),
                        resetText = o.optString("resetText"),
                        additionalUsedPct = o.optInt("additionalUsedPct", -1),
                        additionalLeft = o.optString("additionalLeft"),
                        inviteCode = o.optString("inviteCode").takeIf { it.isNotEmpty() },
                        inviteRemaining = if (o.has("inviteRemaining") && !o.isNull("inviteRemaining")) o.optInt("inviteRemaining") else null,
                        avatarUrl = o.optString("avatarUrl").takeIf { it.isNotEmpty() }
                    )
                )
            }
            return out
        }
        // 老格式兜底：单账号
        if (!root.has("weekly_used_pct")) return emptyList()
        return listOf(
            Account(
                emailSha256 = "",
                emailMasked = "",
                usedPct = root.optInt("weekly_used_pct", -1),
                resetText = root.optString("reset_text"),
                additionalUsedPct = root.optInt("additional_used_pct", -1),
                additionalLeft = root.optString("additional_left"),
                inviteCode = null,
                inviteRemaining = null,
                avatarUrl = null
            )
        )
    }

    /** 头像：远程拉一次就存 cacheDir，下次直接读盘；失败返回 null，调用方留默认图标。 */
    fun getAvatarBitmap(context: Context, account: Account): Drawable? =
        getAvatarBitmapForUrl(context, "muse_avatar_${account.emailSha256}", account.avatarUrl)

    fun getAvatarBitmapForUrl(context: Context, cacheKey: String, avatarUrl: String?): Drawable? {
        val url = avatarUrl?.takeIf { it.isNotBlank() } ?: return null
        val file = File(context.cacheDir, "$cacheKey.jpg")
        try {
            var bmp: Bitmap? = null
            if (file.exists()) {
                bmp = BitmapFactory.decodeFile(file.absolutePath)
            } else {
                val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 10000
                    readTimeout = 10000
                }
                if (conn.responseCode == 200) {
                    val bytes = conn.inputStream.use { it.readBytes() }
                    val raw = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                    if (raw != null) {
                        val small = Bitmap.createScaledBitmap(
                            raw,
                            256, (256f * raw.height / raw.width).toInt().coerceAtLeast(1),
                            true
                        )
                        FileOutputStream(file).use { small.compress(Bitmap.CompressFormat.JPEG, 85, it) }
                        bmp = small
                    }
                }
                conn.disconnect()
            }
            if (bmp == null) return null
            return RoundedBitmapDrawableFactory.create(context.resources, bmp).apply {
                isCircular = true
            }
        } catch (e: Exception) {
            return null
        }
    }
}
