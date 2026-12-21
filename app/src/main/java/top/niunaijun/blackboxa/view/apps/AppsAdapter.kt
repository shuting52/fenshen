package top.niunaijun.blackboxa.view.apps

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import cbfg.rvadapter.RVHolder
import cbfg.rvadapter.RVHolderFactory
import top.niunaijun.blackboxa.R
import top.niunaijun.blackboxa.app.CrashLog
import top.niunaijun.blackboxa.app.DiehaoUsage
import top.niunaijun.blackboxa.app.InviteCode
import top.niunaijun.blackboxa.app.MuseIdentity
import top.niunaijun.blackboxa.bean.AppInfo
import top.niunaijun.blackboxa.databinding.ItemAppBinding
import top.niunaijun.blackboxa.util.toast
import top.niunaijun.blackboxa.view.sakuga.SakugaFX

/**
 *
 * @Description: 软件显示界面适配器
 * @Author: wukaicheng
 * @CreateDate: 2021/4/29 21:52
 */

class AppsAdapter(private val spaceId: Int) : RVHolderFactory() {

    private var firstBindLogged = false

    /** 批量删除：多选模式 + 已选中的分身（包名|用户 id） */
    var selectMode: Boolean = false

    /** 列表行（账号信息看全）还是宫格卡（截断但一屏多） */
    var listMode: Boolean = true

    /** 卡片风格：sakuga 漫画 / plain 简洁 / dark 深色 */
    var cardStyle: String = "sakuga"

    /** 图标尺寸：small / medium / large */
    var iconSize: String = "medium"
    val selected: MutableSet<String> = mutableSetOf()
    var onSelectionChanged: (() -> Unit)? = null


    fun selectionKey(item: AppInfo): String = "${item.packageName}|${item.userId}"

    override fun createViewHolder(parent: ViewGroup?, viewType: Int, item: Any): RVHolder<out Any> {
        // 两个布局 id 完全一致，同一套 binding 都能绑
        return AppsVH(inflate(if (listMode) R.layout.item_app_list else R.layout.item_app, parent))
    }


    inner class AppsVH(itemView:View):RVHolder<AppInfo>(itemView){

        val binding = ItemAppBinding.bind(itemView)

        init {
            // 点按：压扁，松开爆裂 + 咚！
            SakugaFX.attachPress(itemView) { fx, x, y ->
                SakugaFX.burst(fx, x, y)
                SakugaFX.sfx(
                    fx, SakugaFX.SFX_DON, x,
                    y - 48f * itemView.resources.displayMetrics.density
                )
            }
        }

        /** 邀请码行（照搬叠号卡片）：点一下复制码；满额只显“邀请已满”。没数据就不显这一行。 */
        private fun bindInviteLine(code: String?, remaining: Int?) {
            if (code.isNullOrBlank() && remaining == null) {
                binding.invite.visibility = View.GONE
                binding.invite.setOnClickListener(null)
                return
            }
            binding.invite.visibility = View.VISIBLE
            binding.invite.text = InviteCode.displayText(itemView.context, code, remaining)
            binding.invite.setTextColor(
                if (InviteCode.isFull(remaining))
                    ContextCompat.getColor(itemView.context, R.color.acc)
                else if (cardStyle == "dark") android.graphics.Color.parseColor("#B8B3FF")
                else ContextCompat.getColor(itemView.context, R.color.dim)
            )
            binding.invite.setOnClickListener {
                val clean = code?.trim()
                if (!clean.isNullOrEmpty() && !InviteCode.isFull(remaining)) {
                    val cm = itemView.context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("invite", clean))
                    toast(R.string.invite_copied)
                }
            }
        }

        /** 风格 + 尺寸：卡片背景、文字颜色、图标大小、名字字号，按 ⋮ 里的设置套。 */
        private fun applyDisplayStyle() {
            val dark = cardStyle == "dark"
            itemView.setBackgroundResource(
                when (cardStyle) {
                    "plain" -> R.drawable.bg_card_plain
                    "dark" -> R.drawable.bg_card_dark
                    else -> R.drawable.bg_sakuga_card
                }
            )
            val nameColor = if (dark) android.graphics.Color.WHITE
                else ContextCompat.getColor(itemView.context, R.color.primary_text)
            val dimColor = if (dark) android.graphics.Color.parseColor("#B8B3FF")
                else ContextCompat.getColor(itemView.context, R.color.dim)
            binding.name.setTextColor(nameColor)
            binding.quotaText.setTextColor(dimColor)
            binding.quotaText2.setTextColor(dimColor)
            val density = itemView.resources.displayMetrics.density
            val iconDp = when (iconSize) {
                "small" -> 40
                "large" -> if (listMode) 64 else 56
                else -> if (listMode) 52 else 48
            }
            val lp = binding.icon.layoutParams
            lp.width = (iconDp * density).toInt()
            lp.height = (iconDp * density).toInt()
            binding.icon.layoutParams = lp
            binding.name.textSize = when (iconSize) {
                "small" -> if (listMode) 13f else 11f
                "large" -> if (listMode) 17f else 14f
                else -> if (listMode) 15f else 12f
            }
        }

        override fun setContent(item: AppInfo, isSelected: Boolean, payload: Any?) {
            if (!firstBindLogged) {
                firstBindLogged = true
                CrashLog.bread("AppsAdapter first bind ${item.packageName}")
            }
            applyDisplayStyle()
            binding.icon.setImageDrawable(item.icon)
            // 自动认账号：读分身数据里的明文身份，认出来标题就显账号信息，不再是 Muse1；
            // 没登录的分身认不出来，只显分身名，什么空行都不显。
            // 额度 + 邀请码走叠号导出文件：手动关联优先，其次邮箱自动匹配，其次 meta id 绑定。
            val isMuse = InviteCode.isMuseClone(item.packageName, item.name)
            val identity = if (isMuse)
                MuseIdentity.cached(itemView.context, spaceId, item.userId, item.packageName) else null
            val account = if (!isMuse) null else
                DiehaoUsage.resolveAccount(itemView.context, spaceId, item.userId, item.packageName, identity)
            binding.name.text = identity?.email ?: identity?.username ?: identity?.name
                ?: account?.emailMasked?.takeIf { it.isNotBlank() } ?: item.name
            if (isMuse) {
                if (account != null) {
                    if (account.usedPct >= 0) {
                        binding.quotaBar.visibility = View.VISIBLE
                        binding.quotaBar.progress = account.usedPct
                        binding.quotaText.visibility = View.VISIBLE
                        binding.quotaText.text = itemView.context.getString(R.string.quota_used, account.usedPct)
                    } else {
                        binding.quotaBar.visibility = View.GONE
                        binding.quotaText.visibility = View.GONE
                    }
                    val extra = if (account.additionalLeft.isNotBlank())
                        itemView.context.getString(R.string.quota_extra, account.additionalLeft) else ""
                    val line2 = listOf(account.resetText, extra)
                        .filter { it.isNotBlank() }.joinToString(" · ")
                    if (line2.isNotBlank()) {
                        binding.quotaText2.visibility = View.VISIBLE
                        binding.quotaText2.text = line2
                    } else {
                        binding.quotaText2.visibility = View.GONE
                    }
                    bindInviteLine(account.inviteCode, account.inviteRemaining)
                } else {
                    binding.quotaBar.visibility = View.GONE
                    binding.quotaText.visibility = View.GONE
                    binding.quotaText2.visibility = View.GONE
                    val invite = InviteCode.getInvite(spaceId, item.userId, item.packageName)
                    bindInviteLine(invite.code, invite.remaining)
                }
                // 头像角标：分身自己的头像优先，其次叠号导出的；异步拉，复用时用 tag 拦串位。
                val avatarUrl = identity?.avatarUrl ?: account?.avatarUrl
                val avatarKey = "muse_avatar_" + (identity?.metaAccountId ?: identity?.abraUserId
                    ?: account?.emailSha256 ?: "")
                binding.avatarBadge.visibility = View.GONE
                if (!avatarUrl.isNullOrBlank()) {
                    binding.avatarBadge.tag = avatarKey
                    Thread {
                        val d = DiehaoUsage.getAvatarBitmapForUrl(itemView.context, avatarKey, avatarUrl)
                        if (d != null) itemView.post {
                            if (binding.avatarBadge.tag == avatarKey) {
                                binding.avatarBadge.setImageDrawable(d)
                                binding.avatarBadge.visibility = View.VISIBLE
                            }
                        }
                    }.start()
                }
            } else {
                binding.quotaBar.visibility = View.GONE
                binding.quotaText.visibility = View.GONE
                binding.quotaText2.visibility = View.GONE
                binding.avatarBadge.visibility = View.GONE
                binding.invite.visibility = View.GONE
                binding.invite.setOnClickListener(null)
            }
            if(item.isXpModule){
                binding.cornerLabel.visibility = View.VISIBLE
            }else{
                binding.cornerLabel.visibility = View.INVISIBLE
            }
            binding.check.visibility = if (selectMode) View.VISIBLE else View.GONE
            binding.check.setOnCheckedChangeListener(null)
            binding.check.isChecked = selected.contains(selectionKey(item))
            binding.check.setOnCheckedChangeListener { _, checked ->
                if (checked) selected.add(selectionKey(item))
                else selected.remove(selectionKey(item))
                // 直接点勾选框：水晶碎片 + 唰
                if (checked) {
                    SakugaFX.shardsAt(binding.check, 14f, 14f)
                    SakugaFX.sfxAt(
                        binding.check, SakugaFX.SFX_ZUZA, 14f, -10f,
                        sizeSp = 18f, dotted = true
                    )
                }
                onSelectionChanged?.invoke()
            }
        }

    }
}