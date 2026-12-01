package top.niunaijun.blackboxa.app

import android.content.Context
import androidx.core.content.edit
import top.niunaijun.blackboxa.R

/**
 * Muse 分身邀请码：显示规则与存取照搬叠号（0.2.13/0.2.14/0.2.22/0.2.24）。
 * 分身是启动器，没有叠号那种登录着的内置网页，邀请页自动读取搬不过来，
 * 码和剩余次数由用户在长按菜单里设置一次，之后一直留着。
 */
object InviteCode {

    /** Muse 安卓包名（2.3.35 核实过）。只有 Muse 分身才显邀请码。 */
    const val MUSE_PACKAGE = "com.facebook.aura"

    fun isMuseClone(packageName: String, name: String): Boolean =
        packageName == MUSE_PACKAGE || name.startsWith("Muse")

    data class Invite(val code: String?, val remaining: Int?)

    private fun codeKey(spaceId: Int, realUserId: Int, packageName: String) =
        "InviteCode|$spaceId|$realUserId|$packageName"

    private fun remainingKey(spaceId: Int, realUserId: Int, packageName: String) =
        "InviteRemaining|$spaceId|$realUserId|$packageName"

    fun getInvite(spaceId: Int, realUserId: Int, packageName: String): Invite {
        val prefs = AppManager.mRemarkSharedPreferences
        val code = prefs.getString(codeKey(spaceId, realUserId, packageName), null)
        val remaining = prefs.getInt(remainingKey(spaceId, realUserId, packageName), -1)
            .takeIf { it >= 0 }
        return Invite(code, remaining)
    }

    /**
     * 设置一次就留住（叠号 0.2.24 的 set-once 语义）：
     * 码和剩余次数都留空 = 不动已存的值，绝不把已存的码和满额标记清掉；
     * 填了码就存（转大写、去空格），填了剩余次数就存（小于 0 按 0 算）。
     */
    fun setInvite(spaceId: Int, realUserId: Int, packageName: String, code: String?, remaining: Int?) {
        val cleanCode = code?.trim()?.toUpperCase()?.takeIf { it.isNotEmpty() }
        if (cleanCode == null && remaining == null) return
        AppManager.mRemarkSharedPreferences.edit {
            if (cleanCode != null) putString(codeKey(spaceId, realUserId, packageName), cleanCode)
            if (remaining != null) putInt(remainingKey(spaceId, realUserId, packageName), maxOf(0, remaining))
        }
    }

    /** 满额只看剩余次数是不是 0（叠号 0.2.22：满额页没有码，码有没有都算满额）。 */
    fun isFull(remaining: Int?): Boolean = remaining == 0

    /** 显示文案照搬叠号卡片：满额只显“邀请已满”，有码显码和剩余，没码显“—”，不编数。 */
    fun displayText(context: Context, code: String?, remaining: Int?): String {
        return when {
            isFull(remaining) -> context.getString(R.string.invite_full)
            !code.isNullOrBlank() -> context.getString(
                R.string.invite_display, code, remaining?.toString() ?: "—"
            )
            else -> context.getString(R.string.invite_empty)
        }
    }
}
