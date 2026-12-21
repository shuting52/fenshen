package top.niunaijun.blackboxa.view.apps

import android.content.Context
import android.graphics.Point
import android.widget.EditText
import android.os.Bundle
import android.text.TextUtils
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.widget.PopupMenu
import androidx.core.os.bundleOf
import androidx.fragment.app.Fragment
import androidx.lifecycle.ViewModelProvider
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.ItemTouchHelper
import cbfg.rvadapter.RVAdapter
import com.afollestad.materialdialogs.MaterialDialog
import com.afollestad.materialdialogs.customview.customView
import com.afollestad.materialdialogs.input.input
import top.niunaijun.blackbox.BlackBoxCore
import top.niunaijun.blackbox.core.env.BEnvironment
import top.niunaijun.blackboxa.R
import androidx.appcompat.app.AlertDialog
import androidx.core.content.edit
import top.niunaijun.blackboxa.app.AppManager
import top.niunaijun.blackboxa.app.CloneSpace
import top.niunaijun.blackboxa.app.DiehaoUsage
import top.niunaijun.blackboxa.app.InviteCode
import top.niunaijun.blackboxa.app.MuseIdentity
import top.niunaijun.blackboxa.app.CrashLog
import top.niunaijun.blackboxa.app.CloneEscape
import top.niunaijun.blackboxa.bean.AppInfo
import top.niunaijun.blackboxa.databinding.FragmentAppsBinding
import top.niunaijun.blackboxa.util.InjectionUtil
import top.niunaijun.blackboxa.util.ShortcutUtil
import top.niunaijun.blackboxa.util.inflate
import top.niunaijun.blackboxa.util.toast
import top.niunaijun.blackboxa.view.base.LoadingActivity
import top.niunaijun.blackboxa.view.main.MainActivity
import top.niunaijun.blackboxa.view.sakuga.SakugaFX
import java.text.SimpleDateFormat
import java.util.*
import kotlin.math.abs


/**
 *
 * @Description:
 * @Author: wukaicheng
 * @CreateDate: 2021/4/29 22:21
 */
class AppsFragment : Fragment() {

    var userID: Int = 0

    private lateinit var viewModel: AppsViewModel

    private lateinit var mAdapter: RVAdapter<AppInfo>

    private lateinit var appsAdapter: AppsAdapter

    private val viewBinding: FragmentAppsBinding by inflate()

    private var popupMenu: PopupMenu? = null

    private var hotfixPackage: String? = null

    private var hotfixUserId: Int = 0

    private val patchPicker =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            val pkg = hotfixPackage
            if (uri != null && pkg != null) {
                // 结果在 onStart 事务分发期间回调，这里不能同步操作 FragmentManager（showLoading），
                // 拷贝完成后由 resultLiveData 弹 toast
                viewModel.saveHotfixPatch(hotfixUserId, pkg, uri)
            }
        }

    /** 正在打开的分身（打开成功后挂逃生通知）。 */
    private var pendingLaunch: AppInfo? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        viewModel =
            ViewModelProvider(this, InjectionUtil.getAppsFactory()).get(AppsViewModel::class.java)
        userID = requireArguments().getInt("userID", 0)
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {

        CrashLog.bread("AppsFragment onCreateView userId=$userID")
        viewBinding.stateView.showEmpty()

        appsAdapter = AppsAdapter(userID)
        appsAdapter.onSelectionChanged = { updateBatchBar() }
        mAdapter =
            RVAdapter<AppInfo>(requireContext(), appsAdapter).bind(viewBinding.recyclerView)

        viewBinding.recyclerView.adapter = mAdapter
        applyLayoutMode()

        val touchCallBack = AppsTouchCallBack({ from, to ->
            // 手动拖了就回到手动顺序，所见即所存
            setSortMode("manual")
            onItemMove(from, to)
            viewModel.updateSortLiveData.postValue(true)
        }, { layoutModePref() == "list" })

        val itemTouchHelper = ItemTouchHelper(touchCallBack)
        itemTouchHelper.attachToRecyclerView(viewBinding.recyclerView)

        mAdapter.setItemClickListener { _, data, position ->
            if (appsAdapter.selectMode) {
                toggleSelection(data, position)
            } else {
                showLoading()
                pendingLaunch = data
                viewModel.launchApk(data.packageName, data.userId)
            }
        }

        viewBinding.batchDelete.setOnClickListener { deleteSelected() }
        viewBinding.batchCancel.setOnClickListener { exitSelectionMode() }


        interceptTouch()
        setOnLongClick()
        return viewBinding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        initData()
    }

    override fun onStart() {
        super.onStart()
        CrashLog.bread("AppsFragment onStart userId=$userID")
        viewModel.getInstalledApps(userID)
    }

    /**
     * 拖拽优化
     */
    private fun interceptTouch() {
        val point = Point()
        viewBinding.recyclerView.setOnTouchListener { v, e ->
            when (e.action) {
                MotionEvent.ACTION_UP -> {
                    if (!isMove(point, e)) {
                        popupMenu?.show()
                    }
                    popupMenu = null
                    point.set(0, 0)
                }

                MotionEvent.ACTION_MOVE -> {
                    if (point.x == 0 && point.y == 0) {
                        point.x = e.rawX.toInt()
                        point.y = e.rawY.toInt()
                    }
                    isDownAndUp(point, e)

                    if (isMove(point, e)) {
                        popupMenu?.dismiss()
                    }
                }
            }
            return@setOnTouchListener false
        }
    }

    private fun isMove(point: Point, e: MotionEvent): Boolean {
        val max = 40

        val x = point.x
        val y = point.y

        val xU = abs(x - e.rawX)
        val yU = abs(y - e.rawY)
        return xU > max || yU > max
    }

    private fun isDownAndUp(point: Point, e: MotionEvent) {
        if (this::appsAdapter.isInitialized && appsAdapter.selectMode) return
        val min = 10
        val y = point.y
        val yU = y - e.rawY

        if (abs(yU) > min) {
            (requireActivity() as MainActivity).showFloatButton(yU < 0)
        }
    }

    private fun onItemMove(fromPosition:Int, toPosition:Int){
        if (fromPosition < toPosition) {
            for (i in fromPosition until toPosition) {
                Collections.swap(mAdapter.getItems(), i, i + 1)
            }
        } else {
            for (i in fromPosition downTo toPosition + 1) {
                Collections.swap(mAdapter.getItems(), i, i - 1)
            }
        }
        mAdapter.notifyItemMoved(fromPosition, toPosition)
    }

    /** 批量删除：长按一个分身进多选，再点别的分身勾上，底部一键删 */
    private fun enterSelectionMode(first: AppInfo, anchor: View? = null) {
        appsAdapter.selectMode = true
        appsAdapter.selected.add(appsAdapter.selectionKey(first))
        mAdapter.notifyDataSetChanged()
        viewBinding.batchBar.visibility = View.VISIBLE
        (requireActivity() as MainActivity).showFloatButton(false)
        updateBatchBar()
        // 进多选：一道斩击 + 唰
        if (anchor != null) {
            SakugaFX.slashAtCenter(anchor)
            SakugaFX.sfxAt(
                anchor, SakugaFX.SFX_ZUZA,
                anchor.width / 2f, anchor.height / 2f - 24f,
                sizeSp = 18f, dotted = true
            )
        }
    }

    private fun exitSelectionMode() {
        appsAdapter.selectMode = false
        appsAdapter.selected.clear()
        mAdapter.notifyDataSetChanged()
        viewBinding.batchBar.visibility = View.GONE
        (requireActivity() as MainActivity).showFloatButton(true)
    }

    private fun toggleSelection(data: AppInfo, position: Int) {
        val key = appsAdapter.selectionKey(data)
        val nowSelected = if (!appsAdapter.selected.remove(key)) {
            appsAdapter.selected.add(key)
            true
        } else {
            false
        }
        mAdapter.notifyItemChanged(position)
        updateBatchBar()
        // 勾上：水晶碎片飞起来 + 唰
        if (nowSelected) {
            val holder = viewBinding.recyclerView.findViewHolderForAdapterPosition(position)
            val itemView = holder?.itemView
            if (itemView != null) {
                SakugaFX.shardsAt(itemView, itemView.width / 2f, itemView.height / 2f)
                SakugaFX.sfxAt(
                    itemView, SakugaFX.SFX_ZUZA,
                    itemView.width / 2f, itemView.height / 2f - 24f,
                    sizeSp = 18f, dotted = true
                )
            }
        }
    }

    private fun updateBatchBar() {
        viewBinding.batchDelete.text =
            getString(R.string.delete_selected, appsAdapter.selected.size.toString())
    }

    private fun deleteSelected() {
        val items = mAdapter.getItems()
            .filter { appsAdapter.selected.contains(appsAdapter.selectionKey(it)) }
        if (items.isEmpty()) {
            exitSelectionMode()
            return
        }
        MaterialDialog(requireContext()).show {
            title(R.string.batch_delete_title)
            message(text = getString(R.string.batch_delete_hint, items.size.toString()))
            positiveButton(R.string.done) {
                exitSelectionMode()
                showLoading(getString(R.string.batch_deleting))
                viewModel.unInstallBatch(items, userID)
            }
            negativeButton(R.string.cancel)
        }
    }

    private fun setOnLongClick() {
        mAdapter.setItemLongClickListener { view, data, position ->
            if (appsAdapter.selectMode) {
                toggleSelection(data, position)
                return@setItemLongClickListener
            }
            popupMenu = PopupMenu(requireContext(),view).also {
                it.inflate(R.menu.app_menu)
                // 设置邀请码只给 Muse 分身（2.3.36 的教训：Muse 专属入口别往所有应用上挂）
                it.menu.findItem(R.id.app_set_invite).isVisible =
                    InviteCode.isMuseClone(data.packageName, data.name)
                it.menu.findItem(R.id.app_link_usage).isVisible =
                    InviteCode.isMuseClone(data.packageName, data.name)
                it.setOnMenuItemClickListener { item ->
                    when (item.itemId) {
                        R.id.app_remove -> {
                            if (data.isXpModule) {
                                toast(R.string.uninstall_module_toast)
                            } else {
                                unInstallApk(data)
                            }
                        }

                        R.id.app_clear -> {
                            clearApk(data)
                        }

                        R.id.app_stop -> {
                            stopApk(data)
                        }

                        R.id.app_hotfix -> {
                            showHotfixDialog(data)
                        }

                        R.id.app_shortcut -> {
                            ShortcutUtil.createShortcut(requireContext(), data.userId, data)
                        }

                        R.id.app_rename -> {
                            showRenameDialog(data)
                        }

                        R.id.app_set_invite -> {
                            showInviteDialog(data)
                        }

                        R.id.app_link_usage -> {
                            showLinkUsageDialog(data)
                        }

                        R.id.app_batch_delete -> {
                            enterSelectionMode(data, view)
                        }

                    }
                    return@setOnMenuItemClickListener true
                }
                it.show()
            }
        }
    }
    private fun initData() {
        viewBinding.stateView.showLoading()
        // 进页就拉一次叠号导出的数据（1 小时节流），拉到了就刷新卡片
        DiehaoUsage.fetch(requireContext(), force = false) { ok ->
            if (ok) activity?.runOnUiThread { if (isAdded) viewModel.getInstalledApps(userID) }
        }
        viewModel.getInstalledApps(userID)
        viewModel.appsLiveData.observe(viewLifecycleOwner) {

            if (it != null) {
                mAdapter.setItems(sortedCopy(it))
                writeTaskLabels(it)
                // 自动认账号：后台扫每个 Muse 分身的明文身份，认出来就刷新卡片（缓存新鲜自动跳过）
                context?.let { ctx ->
                    for (info in it) {
                        if (InviteCode.isMuseClone(info.packageName, info.name)) {
                            MuseIdentity.scanAsync(ctx, userID, info.userId, info.packageName) {
                                activity?.runOnUiThread {
                                    if (isAdded) viewModel.getInstalledApps(userID)
                                }
                            }
                        }
                    }
                }
                if (it.isEmpty()) {
                    viewBinding.stateView.showEmpty()
                } else {
                    viewBinding.stateView.showContent()
                }
            }
        }

        viewModel.resultLiveData.observe(viewLifecycleOwner) {
            // null = 没结果（onStop 清掉的），直接跳过；"" = 装失败的结果，照常关加载框、刷新
            if (it == null) return@observe
            // 空消息也算一次结果：先关加载框、刷新列表；有文字才弹提示（安装失败不弹窗）
            hideLoading()
            if (!TextUtils.isEmpty(it)) {
                requireContext().toast(it)
            }
            viewModel.getInstalledApps(userID)
            scanUser()
        }

        viewModel.launchLiveData.observe(viewLifecycleOwner) {
            it?.run {
                hideLoading()
                if (!it) {
                    toast(R.string.start_fail)
                    pendingLaunch = null
                } else {
                    // 分身打开了：挂一条逃生通知，卡住了点一下就能回首页。
                    pendingLaunch?.let { info ->
                        CloneEscape.show(requireContext(), info.packageName, info.userId, info.name)
                    }
                    pendingLaunch = null
                }
            }
        }

        viewModel.updateSortLiveData.observe(viewLifecycleOwner) {
            if (this::mAdapter.isInitialized) {
                viewModel.updateApkOrder(userID, mAdapter.getItems())
            }
        }
    }

    override fun onStop() {
        super.onStop()
        viewModel.resultLiveData.value = null
        viewModel.launchLiveData.value = null
    }

    private fun unInstallApk(info: AppInfo) {
        MaterialDialog(requireContext()).show {
            title(R.string.uninstall_app)
            message(text = getString(R.string.uninstall_app_hint, info.name))
            positiveButton(R.string.done) {
                showLoading()
                viewModel.unInstall(info.packageName, userID, info.userId)
            }
            negativeButton(R.string.cancel)
        }
    }

    /**
     * 强行停止软件
     * @param info AppInfo
     */
    private fun stopApk(info: AppInfo) {
        MaterialDialog(requireContext()).show {
            title(R.string.app_stop)
            message(text = getString(R.string.app_stop_hint,info.name))
            positiveButton(R.string.done) {
                BlackBoxCore.get().stopPackage(info.packageName, info.userId)
                toast(getString(R.string.is_stop,info.name))
            }
            negativeButton(R.string.cancel)
        }
    }

    /**
     * 清除软件数据
     * @param info AppInfo
     */
    private fun clearApk(info: AppInfo) {
        MaterialDialog(requireContext()).show {
            title(R.string.app_clear)
            message(text = getString(R.string.app_clear_hint,info.name))
            positiveButton(R.string.done) {
                showLoading()
                viewModel.clearApkData(info.packageName, info.userId)
            }
            negativeButton(R.string.cancel)
        }
    }

    /** 分身自定义改名：输入框留空 = 恢复自动名（Muse / Muse1、Muse2……） */
    private fun showRenameDialog(info: AppInfo) {
        MaterialDialog(requireContext()).show {
            title(R.string.app_rename)
            input(hintRes = R.string.app_rename, prefill = info.name) { _, input ->
                CloneSpace.setCustomAppName(userID, info.userId, info.packageName, input.toString())
                viewModel.getInstalledApps(userID)
            }
            positiveButton(R.string.done)
            negativeButton(R.string.cancel)
        }
    }

    /** 刷新当前页的分身列表（给 ⋮ 菜单的“刷新额度”用）。 */
    fun refreshApps() {
        if (!isAdded) return
        viewModel.getInstalledApps(userID)
    }

    // 显示设置（⋮ 里：风格/排序/布局/尺寸），全局记住
    // 布局：list 列表 / grid3 / grid4 / grid5 宫格；旧版 ListMode 布尔自动迁移
    private fun layoutModePref(): String {
        val saved = AppManager.mRemarkSharedPreferences.getString("LayoutMode", null)
        if (!saved.isNullOrBlank()) return saved
        return if (AppManager.mRemarkSharedPreferences.getBoolean("ListMode", true)) "list" else "grid4"
    }

    private fun cardStylePref(): String =
        AppManager.mRemarkSharedPreferences.getString("CardStyle", "sakuga") ?: "sakuga"

    private fun iconSizePref(): String =
        AppManager.mRemarkSharedPreferences.getString("IconSize", "medium") ?: "medium"

    private fun displaySignature(): String =
        layoutModePref() + "|" + cardStylePref() + "|" + iconSizePref()

    private var appliedSignature: String = ""

    fun applyLayoutMode() {
        val mode = layoutModePref()
        appsAdapter.listMode = mode == "list"
        appsAdapter.cardStyle = cardStylePref()
        appsAdapter.iconSize = iconSizePref()
        viewBinding.recyclerView.layoutManager = when (mode) {
            "grid3" -> GridLayoutManager(requireContext(), 3)
            "grid5" -> GridLayoutManager(requireContext(), 5)
            "grid4" -> GridLayoutManager(requireContext(), 4)
            else -> LinearLayoutManager(requireContext())
        }
        // 换布局要重建 ViewHolder，先摘下再挂回
        viewBinding.recyclerView.adapter = null
        viewBinding.recyclerView.adapter = mAdapter
        appliedSignature = displaySignature()
    }

    override fun onResume() {
        super.onResume()
        if (this::appsAdapter.isInitialized && appliedSignature != displaySignature()) {
            applyLayoutMode()
        }
    }

    /** 风格：漫画 / 简洁 / 深色卡片。 */
    fun showStyleDialog() {
        if (!isAdded) return
        val modes = listOf("sakuga", "plain", "dark")
        val labels = arrayOf(
            getString(R.string.style_sakuga),
            getString(R.string.style_plain),
            getString(R.string.style_dark)
        )
        val checked = modes.indexOf(cardStylePref()).let { if (it < 0) 0 else it }
        AlertDialog.Builder(requireContext())
            .setTitle(R.string.display_style)
            .setSingleChoiceItems(labels, checked) { dialog, which ->
                AppManager.mRemarkSharedPreferences.edit { putString("CardStyle", modes[which]) }
                applyLayoutMode()
                dialog.dismiss()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    /** 布局：列表 / 宫格 3 列 / 4 列 / 5 列。 */
    fun showLayoutDialog() {
        if (!isAdded) return
        val modes = listOf("list", "grid3", "grid4", "grid5")
        val labels = arrayOf(
            getString(R.string.layout_list),
            getString(R.string.layout_grid3),
            getString(R.string.layout_grid4),
            getString(R.string.layout_grid5)
        )
        val checked = modes.indexOf(layoutModePref()).let { if (it < 0) 0 else it }
        AlertDialog.Builder(requireContext())
            .setTitle(R.string.display_layout)
            .setSingleChoiceItems(labels, checked) { dialog, which ->
                AppManager.mRemarkSharedPreferences.edit { putString("LayoutMode", modes[which]) }
                applyLayoutMode()
                dialog.dismiss()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    /** 尺寸：图标和名字 小 / 中 / 大。 */
    fun showSizeDialog() {
        if (!isAdded) return
        val modes = listOf("small", "medium", "large")
        val labels = arrayOf(
            getString(R.string.size_small),
            getString(R.string.size_medium),
            getString(R.string.size_large)
        )
        val checked = modes.indexOf(iconSizePref()).let { if (it < 0) 1 else it }
        AlertDialog.Builder(requireContext())
            .setTitle(R.string.display_size)
            .setSingleChoiceItems(labels, checked) { dialog, which ->
                AppManager.mRemarkSharedPreferences.edit { putString("IconSize", modes[which]) }
                applyLayoutMode()
                dialog.dismiss()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    /** 后台任务卡标题：把每个分身的账号/名字写给 Bcore，任务卡显“淑婷分身·账号”不再是 [B1003]Muse。 */
    private fun writeTaskLabels(items: List<AppInfo>) {
        val ctx = context ?: return
        try {
            val editor = ctx.getSharedPreferences("TaskLabels", Context.MODE_PRIVATE).edit()
            for (info in items) {
                val isMuse = InviteCode.isMuseClone(info.packageName, info.name)
                val identity = if (isMuse)
                    MuseIdentity.cached(ctx, userID, info.userId, info.packageName) else null
                val account = if (isMuse)
                    DiehaoUsage.resolveAccount(ctx, userID, info.userId, info.packageName, identity)
                else null
                val title = identity?.email ?: identity?.username ?: identity?.name
                    ?: account?.emailMasked?.takeIf { it.isNotBlank() } ?: info.name
                editor.putString("${info.userId}|${info.packageName}", title)
            }
            editor.apply()
        } catch (e: Exception) {
        }
    }

    // 排列：手动顺序（拖拽保存的）/ 按用量 / 按账号 / 按名字，按空间记住
    private fun sortMode(): String =
        AppManager.mRemarkSharedPreferences.getString("SortMode|$userID", "manual") ?: "manual"

    private fun setSortMode(mode: String) {
        AppManager.mRemarkSharedPreferences.edit { putString("SortMode|$userID", mode) }
    }

    private fun sortedCopy(items: List<AppInfo>): List<AppInfo> {
        val mode = sortMode()
        if (mode == "manual" || items.size < 2) return items
        val ctx = context ?: return items
        fun identityOf(info: AppInfo) =
            if (InviteCode.isMuseClone(info.packageName, info.name))
                MuseIdentity.cached(ctx, userID, info.userId, info.packageName) else null
        return when (mode) {
            "usage" -> {
                val key = items.associateWith { info ->
                    DiehaoUsage.resolveAccount(ctx, userID, info.userId, info.packageName, identityOf(info))
                        ?.usedPct?.takeIf { it >= 0 } ?: Int.MAX_VALUE
                }
                items.sortedWith(
                    compareBy<AppInfo> { key[it] }.thenBy { it.name.toLowerCase() }
                )
            }
            "account" -> {
                val key = items.associateWith { info ->
                    val id = identityOf(info)
                    val k = id?.email ?: id?.username ?: id?.name
                        ?: DiehaoUsage.resolveAccount(ctx, userID, info.userId, info.packageName, id)
                            ?.emailMasked
                    if (k.isNullOrBlank()) "\uFFFF" else k.toLowerCase()
                }
                items.sortedWith(
                    compareBy<AppInfo> { key[it] }.thenBy { it.name.toLowerCase() }
                )
            }
            "name" -> items.sortedBy { it.name.toLowerCase() }
            else -> items
        }
    }

    /** 排列方式：右上角 ⋮ 里选，按空间记住。 */
    fun showSortDialog() {
        if (!isAdded) return
        val modes = listOf("manual", "usage", "account", "name")
        val labels = arrayOf(
            getString(R.string.sort_manual),
            getString(R.string.sort_by_usage),
            getString(R.string.sort_by_account),
            getString(R.string.sort_by_name)
        )
        val checked = modes.indexOf(sortMode()).let { if (it < 0) 0 else it }
        AlertDialog.Builder(requireContext())
            .setTitle(R.string.sort_apps)
            .setSingleChoiceItems(labels, checked) { dialog, which ->
                setSortMode(modes[which])
                viewModel.getInstalledApps(userID)
                dialog.dismiss()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    /** 强制重扫本页 Muse 分身的账号身份（给 ⋮ 菜单的“刷新额度”用，刚登录完立刻认）。 */
    fun rescanIdentities() {
        if (!isAdded) return
        val ctx = context ?: return
        for (info in mAdapter.getItems()) {
            if (InviteCode.isMuseClone(info.packageName, info.name)) {
                MuseIdentity.scanAsync(ctx, userID, info.userId, info.packageName, force = true) {
                    activity?.runOnUiThread { if (isAdded) viewModel.getInstalledApps(userID) }
                }
            }
        }
    }

    /** 关联叠号账号：从 diehao-usage.json 的账号里挑一个绑到这个分身上，额度和邀请码就自动显了。 */
    private fun showLinkUsageDialog(info: AppInfo) {
        val accounts = DiehaoUsage.getAccounts(requireContext())
        if (accounts.isEmpty()) {
            toast(R.string.usage_fetching)
            DiehaoUsage.fetch(requireContext(), force = true) { ok ->
                activity?.runOnUiThread {
                    if (!isAdded) return@runOnUiThread
                    if (ok) showLinkUsageDialog(info) else toast(R.string.usage_refresh_failed)
                }
            }
            return
        }
        val current = DiehaoUsage.getLinkedSha256(requireContext(), userID, info.userId, info.packageName)
        val labels = ArrayList<String>()
        labels.add(getString(R.string.link_usage_none))
        for (a in accounts) {
            val used = if (a.usedPct >= 0) "已用 ${a.usedPct}%" else ""
            labels.add(if (used.isEmpty()) a.emailMasked else "${a.emailMasked} · $used")
        }
        val checked = accounts.indexOfFirst { it.emailSha256 == current }.let { if (it < 0) 0 else it + 1 }
        AlertDialog.Builder(requireContext())
            .setTitle(R.string.link_usage_title)
            .setSingleChoiceItems(labels.toTypedArray(), checked) { dialog, which ->
                val sha = if (which == 0) null else accounts[which - 1].emailSha256
                DiehaoUsage.setLinkedSha256(requireContext(), userID, info.userId, info.packageName, sha)
                // 顺手把这个账号的 meta id 绑上：同账号的其它分身以后自动认，不用一个个绑
                if (sha != null) {
                    MuseIdentity.cached(requireContext(), userID, info.userId, info.packageName)
                        ?.metaAccountId?.let { meta ->
                            DiehaoUsage.setMetaBindSha(requireContext(), meta, sha)
                        }
                }
                viewModel.getInstalledApps(userID)
                dialog.dismiss()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    /** 邀请码设置：码 + 剩余次数，只设一次就留住；留空不改已存的（照搬叠号 0.2.24）。 */
    private fun showInviteDialog(info: AppInfo) {
        val current = InviteCode.getInvite(userID, info.userId, info.packageName)
        MaterialDialog(requireContext()).show {
            title(R.string.app_set_invite)
            message(R.string.invite_dialog_hint)
            customView(R.layout.dialog_invite)
            val codeInput = findViewById<EditText>(R.id.invite_code_input)
            val remainingInput = findViewById<EditText>(R.id.invite_remaining_input)
            codeInput.setText(current.code ?: "")
            current.remaining?.let { remainingInput.setText(it.toString()) }
            positiveButton(R.string.done) {
                val code = codeInput.text.toString()
                val remaining = remainingInput.text.toString().trim().toIntOrNull()
                InviteCode.setInvite(userID, info.userId, info.packageName, code, remaining)
                viewModel.getInstalledApps(userID)
            }
            negativeButton(R.string.cancel)
        }
    }

    /**
     * 热修复配置：选择补丁 dex/apk/jar，重启分身后生效
     * @param info AppInfo
     */
    private fun showHotfixDialog(info: AppInfo) {
        hotfixPackage = info.packageName
        hotfixUserId = info.userId
        val patch = BEnvironment.getHotfixPatchFile(info.userId, info.packageName)
        val message = if (patch.isFile) {
            val time =
                SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(patch.lastModified()))
            getString(R.string.hotfix_dialog_hint_exist, patch.name, "${patch.length() / 1024} KB", time)
        } else {
            getString(R.string.hotfix_dialog_hint_none)
        }
        MaterialDialog(requireContext()).show {
            title(R.string.hotfix_dialog_title)
            message(text = message)
            positiveButton(R.string.hotfix_pick) { pickHotfixPatch() }
            negativeButton(R.string.hotfix_clear) {
                viewModel.clearHotfixPatch(info.userId, info.packageName)
            }
        }
    }

    private fun pickHotfixPatch() {
        if (hotfixPackage == null) return
        try {
            patchPicker.launch(arrayOf("*/*"))
        } catch (e: Exception) {
            toast(R.string.hotfix_pick_fail)
        }
    }


    fun installApk(source: String, count: Int = 1) {
        showLoading(getString(R.string.creating_clone))
        viewModel.install(source, userID, count)
    }


    private fun scanUser() {
        (requireActivity() as MainActivity).scanUser()
    }

    private fun showLoading(text: String? = null) {
        if(requireActivity() is LoadingActivity){
            (requireActivity() as LoadingActivity).showLoading(text)
        }
    }


    private fun hideLoading() {
        if(requireActivity() is LoadingActivity){
            (requireActivity() as LoadingActivity).hideLoading()
        }
    }


    companion object{
        fun newInstance(userID:Int): AppsFragment {
            val fragment = AppsFragment()
            val bundle = bundleOf("userID" to userID)
            fragment.arguments = bundle
            return fragment
        }
    }



}
