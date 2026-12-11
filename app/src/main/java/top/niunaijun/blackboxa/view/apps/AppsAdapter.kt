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
    val selected: MutableSet<String> = mutableSetOf()
    var onSelectionChanged: (() -> Unit)? = null


    fun selectionKey(item: AppInfo): String = "${item.packageName}|${item.userId}"

    override fun createViewHolder(parent: ViewGroup?, viewType: Int, item: Any): RVHolder<out Any> {
        return AppsVH(inflate(R.layout.item_app,parent))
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
                ContextCompat.getColor(
                    itemView.context,
                    if (InviteCode.isFull(remaining)) R.color.acc else R.color.dim
                )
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

        override fun setContent(item: AppInfo, isSelected: Boolean, payload: Any?) {
            if (!firstBindLogged) {
                firstBindLogged = true
                CrashLog.bread("AppsAdapter first bind ${item.packageName}")
            }
            binding.icon.setImageDrawable(item.icon)
            // 额度 + 邀请码：关联了叠号账号就用导出的数据自动显，标题换成账号邮箱，不再是 Muse1 这种名字；
            // 没关联就只显分身名 + 手填的邀请码（手填为空就不显邀请码行）。
            val isMuse = InviteCode.isMuseClone(item.packageName, item.name)
            val linked = if (isMuse)
                DiehaoUsage.accountFor(itemView.context, spaceId, item.userId, item.packageName) else null
            binding.name.text =
                if (linked != null && linked.emailMasked.isNotBlank()) linked.emailMasked else item.name
            if (isMuse) {
                if (linked != null) {
                    if (linked.usedPct >= 0) {
                        binding.quotaBar.visibility = View.VISIBLE
                        binding.quotaBar.progress = linked.usedPct
                        binding.quotaText.visibility = View.VISIBLE
                        binding.quotaText.text = itemView.context.getString(R.string.quota_used, linked.usedPct)
                    } else {
                        binding.quotaBar.visibility = View.GONE
                        binding.quotaText.visibility = View.GONE
                    }
                    val extra = if (linked.additionalLeft.isNotBlank())
                        itemView.context.getString(R.string.quota_extra, linked.additionalLeft) else ""
                    val line2 = listOf(linked.resetText, extra)
                        .filter { it.isNotBlank() }.joinToString(" · ")
                    if (line2.isNotBlank()) {
                        binding.quotaText2.visibility = View.VISIBLE
                        binding.quotaText2.text = line2
                    } else {
                        binding.quotaText2.visibility = View.GONE
                    }
                    bindInviteLine(linked.inviteCode, linked.inviteRemaining)
                    // 头像角标：异步拉，拉到就贴；复用时用 tag 拦住串位。
                    binding.avatarBadge.visibility = View.GONE
                    if (!linked.avatarUrl.isNullOrBlank()) {
                        binding.avatarBadge.tag = linked.emailSha256
                        Thread {
                            val d = DiehaoUsage.getAvatarBitmap(itemView.context, linked)
                            if (d != null) itemView.post {
                                if (binding.avatarBadge.tag == linked.emailSha256) {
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
                    val invite = InviteCode.getInvite(spaceId, item.userId, item.packageName)
                    bindInviteLine(invite.code, invite.remaining)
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