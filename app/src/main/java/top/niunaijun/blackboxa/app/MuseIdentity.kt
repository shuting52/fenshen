package top.niunaijun.blackboxa.app

import android.content.Context
import androidx.core.content.edit
import org.json.JSONObject
import top.niunaijun.blackbox.core.env.BEnvironment
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.File
import java.io.FileInputStream
import java.util.concurrent.Executors

/**
 * 自动认账号：读 Muse 分身数据目录里的明文身份，不用手动关联。
 *
 * Muse App 把 profile 明文存在 app_light_prefs/<进程名>/<abraUserId>:aura_user_profile
 * （profile_name / profile_username / profile_picture_url / email_address_prefill），
 * meta_account_id 明文存在同目录的 device:meta_token_storage。
 * 格式是 LightSharedPreferences 二进制：[0x01][int32 条目数]，每条 [类型字节][writeUTF key][value]，
 * 字符串类型字节 5、value 也是 writeUTF。2026-12-11 两轮取证确认。
 *
 * 额度和邀请码仍只放 Muse 进程内存、读不到，那部分走叠号导出文件（DiehaoUsage）。
 * 扫描只在后台线程做、结果缓存；没登录的分身扫不到任何东西，卡片保持干净。
 */
object MuseIdentity {

    data class Identity(
        val abraUserId: String?,
        val metaAccountId: String?,
        val name: String?,
        val username: String?,
        val email: String?,
        val avatarUrl: String?
    ) {
        val isEmpty: Boolean
            get() = abraUserId.isNullOrBlank() && metaAccountId.isNullOrBlank() &&
                name.isNullOrBlank() && username.isNullOrBlank() &&
                email.isNullOrBlank() && avatarUrl.isNullOrBlank()
    }

    private const val PREFS_NAME = "MuseIdentity"
    private const val FRESH_MS = 30 * 60 * 1000L        // 认出身份：30 分钟内不重扫
    private const val EMPTY_FRESH_MS = 5 * 60 * 1000L   // 没扫到：5 分钟内不重扫

    private val executor = Executors.newSingleThreadExecutor()

    private fun cacheKey(spaceId: Int, realUserId: Int, packageName: String) =
        "id|$spaceId|$realUserId|$packageName"

    /** 缓存里的身份（没扫过返回 null；扫过但没登录返回 isEmpty 的 Identity）。主线程读，只做显示。 */
    fun cached(context: Context, spaceId: Int, realUserId: Int, packageName: String): Identity? {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(cacheKey(spaceId, realUserId, packageName), null) ?: return null
        return try {
            val o = JSONObject(raw)
            Identity(
                abraUserId = o.optString("abra").takeIf { it.isNotEmpty() },
                metaAccountId = o.optString("meta").takeIf { it.isNotEmpty() },
                name = o.optString("name").takeIf { it.isNotEmpty() },
                username = o.optString("username").takeIf { it.isNotEmpty() },
                email = o.optString("email").takeIf { it.isNotEmpty() },
                avatarUrl = o.optString("avatar").takeIf { it.isNotEmpty() }
            )
        } catch (e: Exception) {
            null
        }
    }

    private fun cacheTime(context: Context, key: String): Long {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(key, null) ?: return 0L
        return try {
            JSONObject(raw).optLong("ts", 0L)
        } catch (e: Exception) {
            0L
        }
    }

    /**
     * 后台扫一个分身的身份。缓存还新鲜就跳过（force 除外）。
     * 身份变了才回调 onChanged（后台线程，调用方自己回主线程刷新列表）。
     */
    fun scanAsync(
        context: Context, spaceId: Int, realUserId: Int, packageName: String,
        force: Boolean = false, onChanged: (() -> Unit)? = null
    ) {
        val appContext = context.applicationContext
        val key = cacheKey(spaceId, realUserId, packageName)
        if (!force) {
            val cur = cached(appContext, spaceId, realUserId, packageName)
            if (cur != null) {
                val age = System.currentTimeMillis() - cacheTime(appContext, key)
                if (age < if (cur.isEmpty) EMPTY_FRESH_MS else FRESH_MS) return
            }
        }
        executor.execute {
            val found = try {
                scan(realUserId, packageName)
            } catch (t: Throwable) {
                CrashLog.bread("MuseIdentity scan failed: ${t.message}")
                Identity(null, null, null, null, null, null)
            }
            val before = cached(appContext, spaceId, realUserId, packageName)
            val o = JSONObject()
                .put("abra", found.abraUserId ?: "")
                .put("meta", found.metaAccountId ?: "")
                .put("name", found.name ?: "")
                .put("username", found.username ?: "")
                .put("email", found.email ?: "")
                .put("avatar", found.avatarUrl ?: "")
                .put("ts", System.currentTimeMillis())
            appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit {
                putString(key, o.toString())
            }
            if (before != found) onChanged?.invoke()
        }
    }

    /** 删分身/删空间时清掉身份缓存，id 复用后新分身不能继承旧账号信息。 */
    fun clearByPrefix(context: Context, prefix: String) {
        try {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs.edit {
                prefs.all.keys.filter { it.startsWith(prefix) }.forEach { remove(it) }
            }
        } catch (t: Throwable) {
            CrashLog.bread("MuseIdentity clear failed: ${t.message}")
        }
    }

    private fun scan(realUserId: Int, packageName: String): Identity {
        val root = File(BEnvironment.getDataDir(packageName, realUserId), "app_light_prefs")
        if (!root.isDirectory) return Identity(null, null, null, null, null, null)
        var profileFile: File? = null
        var metaFile: File? = null
        val subdirs = root.listFiles()?.filter { it.isDirectory } ?: emptyList()
        for (dir in subdirs) {
            val files = dir.listFiles() ?: continue
            for (f in files) {
                if (!f.isFile) continue
                when {
                    // 多账号时每号一份 profile 文件，取最近写的那份（当前登录号刷新最勤）
                    f.name.endsWith(":aura_user_profile") ->
                        if (profileFile == null || f.lastModified() > profileFile!!.lastModified()) {
                            profileFile = f
                        }
                    f.name == "device:meta_token_storage" ->
                        if (metaFile == null || f.lastModified() > metaFile!!.lastModified()) {
                            metaFile = f
                        }
                }
            }
        }
        var abra: String? = null
        var name: String? = null
        var username: String? = null
        var email: String? = null
        var avatar: String? = null
        if (profileFile != null) {
            abra = profileFile.name.removeSuffix(":aura_user_profile").takeIf { it.isNotEmpty() }
            val map = parseLightPrefs(profileFile)
            if (map != null) {
                name = (map["profile_name"] as? String)?.takeIf { it.isNotBlank() }
                    ?: (map["name_prefill"] as? String)?.takeIf { it.isNotBlank() }
                username = (map["profile_username"] as? String)?.takeIf { it.isNotBlank() }
                avatar = (map["profile_picture_url"] as? String)?.takeIf { it.isNotBlank() }
                email = (map["email_address_prefill"] as? String)
                    ?.trim()?.takeIf { it.contains("@") }
            }
        }
        var meta: String? = null
        if (metaFile != null) {
            val map = parseLightPrefs(metaFile)
            meta = (map?.get("meta_account_id") as? String)?.takeIf { it.isNotBlank() }
        }
        return Identity(abra, meta, name, username, email, avatar)
    }

    /** LightSharedPreferences 二进制解析；任何异常都回 null，绝不把扫描变成闪退。 */
    private fun parseLightPrefs(file: File): Map<String, Any?>? {
        if (file.length() <= 0 || file.length() > 4 * 1024 * 1024) return null
        return try {
            DataInputStream(BufferedInputStream(FileInputStream(file))).use { dis ->
                if (dis.readUnsignedByte() != 1) return null
                val count = dis.readInt()
                if (count < 0 || count > 10000) return null
                val map = HashMap<String, Any?>()
                repeat(count) {
                    val type = dis.readUnsignedByte()
                    val key = dis.readUTF()
                    val value: Any? = when (type) {
                        0 -> dis.readBoolean()
                        1 -> dis.readInt()
                        2 -> dis.readLong()
                        3 -> dis.readFloat()
                        4 -> dis.readDouble()
                        5 -> dis.readUTF()
                        6 -> {
                            val n = dis.readInt()
                            val set = HashSet<String>()
                            repeat(n) { set.add(dis.readUTF()) }
                            set
                        }
                        else -> return null
                    }
                    map[key] = value
                }
                map
            }
        } catch (t: Throwable) {
            null
        }
    }
}
