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

        override fun setContent(item: AppInfo, isSelected: Boolean, payload: Any?) {
            if (!firstBindLogged) {
                firstBindLogged = true
                CrashLog.bread("AppsAdapter first bind ${item.packageName}")
            }
            binding.icon.setImageDrawable(item.icon)
            binding.name.text = item.name
            // 邀请码行（照搬叠号卡片）：只有 Muse 分身显；点一下复制码；满额只显“邀请已满”。
            if (InviteCode.isMuseClone(item.packageName, item.name)) {
                val invite = InviteCode.getInvite(spaceId, item.userId, item.packageName)
                binding.invite.visibility = View.VISIBLE
                binding.invite.text =
                    InviteCode.displayText(itemView.context, invite.code, invite.remaining)
                binding.invite.setTextColor(
                    ContextCompat.getColor(
                        itemView.context,
                        if (InviteCode.isFull(invite.remaining)) R.color.acc else R.color.dim
                    )
                )
                binding.invite.setOnClickListener {
                    val code = invite.code?.trim()
                    if (!code.isNullOrEmpty() && !InviteCode.isFull(invite.remaining)) {
                        val cm = itemView.context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("invite", code))
                        toast(R.string.invite_copied)
                    }
                }
            } else {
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