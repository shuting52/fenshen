package top.niunaijun.blackbox.xposed;

import android.content.ContentProvider;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.ProviderInfo;
import android.net.Uri;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.os.RemoteException;

import java.io.BufferedReader;
import java.io.FileNotFoundException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import black.android.app.BRActivityThread;
import io.github.libxposed.service.HookedProcess;
import io.github.libxposed.service.IHotReloadCallback;
import io.github.libxposed.service.IXposedScopeCallback;
import io.github.libxposed.service.IXposedService;
import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.app.BActivityThread;
import top.niunaijun.blackbox.utils.Slog;

/**
 * libxposed service（io.github.libxposed.service.IXposedService）的 BlackBox 服务端，
 * 按模块包名实例化，补齐模块 App 自身一侧：界面进程通过它读作用域、推
 * RemotePreferences，被 Hook 进程在 XposedInterfaceImpl 里读同一份存储
 * （见 XposedRemoteStore）。
 * <p>
 * 与真实 LSPosed 的差异：作用域申请自动批准（用户已在分身模块管理里启用模块，
 * 不再弹确认）；热重载不支持，明确回调 HOT_RELOAD_UNSUPPORTED，配置变更后
 * 靠重启目标应用生效；getRunningTargets 返回空列表。
 */
public class XposedServiceImpl extends IXposedService.Stub {
    private static final String TAG = "LibXposedService";

    // 上游 IXposedService.aidl 的 const long，本地 aidl 编译器不支持，定义在这里
    public static final long PROP_CAP_SYSTEM = 1L;
    public static final long PROP_CAP_REMOTE = 1L << 1;
    public static final long PROP_RT_API_PROTECTION = 1L << 2;

    private static final ConcurrentHashMap<String, XposedServiceImpl> sServices =
            new ConcurrentHashMap<>();

    private final String mModulePackage;
    private final String mModuleSourceDir;

    private XposedServiceImpl(String modulePackage, String moduleSourceDir) {
        mModulePackage = modulePackage;
        mModuleSourceDir = moduleSourceDir;
    }

    private static XposedServiceImpl getOrCreate(String modulePackage, String moduleSourceDir) {
        XposedServiceImpl service = sServices.get(modulePackage);
        if (service == null) {
            service = new XposedServiceImpl(modulePackage, moduleSourceDir);
            XposedServiceImpl existing = sServices.putIfAbsent(modulePackage, service);
            if (existing != null) {
                service = existing;
            }
        }
        return service;
    }

    /**
     * 虚拟应用绑定完成后调用：若该应用声明了 libxposed 的 XposedProvider
     * （authority 为 &lt;包名&gt;.XposedService），把本模块的 IXposedService
     * binder 投递过去。按包名判断、不按 user 判断，模块界面装在哪个空间都能收到。
     * 投递在后台线程做，失败只打日志，绝不影响目标应用启动。
     */
    public static void deliverIfModuleApp(final String packageName,
                                          final ApplicationInfo appInfo,
                                          List<ProviderInfo> providers,
                                          final Context appContext) {
        try {
            if (packageName == null || providers == null) {
                return;
            }
            final String authority = packageName + IXposedService.AUTHORITY_SUFFIX;
            boolean found = false;
            for (ProviderInfo provider : providers) {
                if (provider != null && authority.equals(provider.authority)) {
                    found = true;
                    break;
                }
            }
            if (!found) {
                return;
            }
            final XposedServiceImpl service = getOrCreate(packageName,
                    appInfo != null ? appInfo.sourceDir : null);
            Thread thread = new Thread(() -> {
                for (int attempt = 0; attempt < 2; attempt++) {
                    if (deliverOnce(authority, service, appContext)) {
                        Slog.i(TAG, "Delivered IXposedService binder to " + packageName);
                        return;
                    }
                    try {
                        Thread.sleep(500);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                }
                Slog.w(TAG, "Failed to deliver IXposedService binder to " + packageName);
            }, "xposed-service-deliver");
            thread.setDaemon(true);
            thread.start();
        } catch (Throwable t) {
            Slog.e(TAG, "deliverIfModuleApp failed for " + packageName, t);
        }
    }

    private static boolean deliverOnce(String authority, XposedServiceImpl service,
                                       Context appContext) {
        Bundle extras = new Bundle();
        extras.putBinder("binder", service);
        // 优先直调本进程已安装的 provider 实例，绕开虚拟 PMS/AMS 的解析
        try {
            Map<?, ?> localProviders = BRActivityThread.get(BlackBoxCore.mainThread())
                    .mLocalProvidersByName();
            Object provider = localProviders != null ? localProviders.get(authority) : null;
            if (provider instanceof ContentProvider) {
                ((ContentProvider) provider).call(IXposedService.SEND_BINDER, null, extras);
                return true;
            }
        } catch (Throwable t) {
            Slog.w(TAG, "Local provider delivery failed for " + authority, t);
        }
        // 回落到上游协议的标准投递方式
        try {
            if (appContext != null) {
                Bundle retryExtras = new Bundle();
                retryExtras.putBinder("binder", service);
                appContext.getContentResolver().call(
                        Uri.parse("content://" + authority),
                        IXposedService.SEND_BINDER, null, retryExtras);
                return true;
            }
        } catch (Throwable t) {
            Slog.w(TAG, "ContentResolver delivery failed for " + authority, t);
        }
        return false;
    }

    @Override
    public int getApiVersion() {
        return IXposedService.LIB_API;
    }

    @Override
    public String getFrameworkName() {
        return "BlackBox";
    }

    @Override
    public String getFrameworkVersion() {
        try {
            PackageInfo pi = BlackBoxCore.getPackageManager()
                    .getPackageInfo(BlackBoxCore.getHostPkg(), 0);
            return pi.versionName;
        } catch (Throwable t) {
            return "unknown";
        }
    }

    @Override
    public long getFrameworkVersionCode() {
        try {
            PackageInfo pi = BlackBoxCore.getPackageManager()
                    .getPackageInfo(BlackBoxCore.getHostPkg(), 0);
            return pi.versionCode;
        } catch (Throwable t) {
            return 0;
        }
    }

    @Override
    public long getFrameworkProperties() {
        return PROP_CAP_REMOTE;
    }

    @Override
    public List<String> getScope() {
        // 分身里启用的模块会注入所有虚拟应用；优先返回模块 scope.list 与容器内
        // 已安装应用的交集，查不到就回落 scope.list 全文，不返回空导致模块
        // 判定自己不在作用域
        List<String> declared = readDeclaredScope();
        if (declared.isEmpty()) {
            return declared;
        }
        try {
            Set<String> installed = new HashSet<>();
            int[] userIds = {BActivityThread.getUserId(), 0};
            for (int userId : userIds) {
                List<ApplicationInfo> apps = BlackBoxCore.getBPackageManager()
                        .getInstalledApplications(0, userId);
                if (apps != null) {
                    for (ApplicationInfo app : apps) {
                        if (app != null && app.packageName != null) {
                            installed.add(app.packageName);
                        }
                    }
                }
            }
            List<String> scope = new ArrayList<>();
            for (String pkg : declared) {
                if (installed.contains(pkg)) {
                    scope.add(pkg);
                }
            }
            if (!scope.isEmpty()) {
                return scope;
            }
        } catch (Throwable t) {
            Slog.w(TAG, "getScope intersection failed for " + mModulePackage, t);
        }
        return declared;
    }

    private List<String> readDeclaredScope() {
        if (mModuleSourceDir == null) {
            return Collections.emptyList();
        }
        ZipFile zipFile = null;
        try {
            zipFile = new ZipFile(mModuleSourceDir);
            ZipEntry entry = zipFile.getEntry("META-INF/xposed/scope.list");
            if (entry == null) {
                return Collections.emptyList();
            }
            List<String> scope = new ArrayList<>();
            try (InputStream is = zipFile.getInputStream(entry);
                 BufferedReader reader = new BufferedReader(
                         new InputStreamReader(is, StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    line = line.trim();
                    if (!line.isEmpty() && !line.startsWith("#")) {
                        scope.add(line);
                    }
                }
            }
            return scope;
        } catch (Throwable t) {
            Slog.w(TAG, "readDeclaredScope failed for " + mModulePackage, t);
            return Collections.emptyList();
        } finally {
            if (zipFile != null) {
                try {
                    zipFile.close();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    @Override
    public void requestScope(List<String> packages, IXposedScopeCallback callback) {
        // 用户已在分身模块管理里启用模块，自动批准，不再弹确认
        if (callback == null) {
            return;
        }
        try {
            callback.onScopeRequestApproved(packages != null
                    ? new ArrayList<>(packages) : Collections.<String>emptyList());
        } catch (RemoteException e) {
            Slog.w(TAG, "onScopeRequestApproved callback failed for " + mModulePackage, e);
        }
    }

    @Override
    public void removeScope(List<String> packages) {
        // 只记录，不真把模块禁用：模块启停由分身模块管理说了算
        Slog.i(TAG, "removeScope ignored for " + mModulePackage + ": " + packages);
    }

    @Override
    public List<HookedProcess> getRunningTargets() {
        return Collections.emptyList();
    }

    @Override
    public void hotReloadModule(long targetId, Bundle data, IHotReloadCallback callback) {
        if (callback == null) {
            return;
        }
        try {
            callback.onHotReloadResult(IXposedService.HOT_RELOAD_UNSUPPORTED,
                    "分身不支持热重载，请重启目标应用后生效");
        } catch (RemoteException e) {
            Slog.w(TAG, "onHotReloadResult callback failed for " + mModulePackage, e);
        }
    }

    @Override
    public Bundle requestRemotePreferences(String group) {
        SharedPreferences prefs = XposedRemoteStore.getPreferences(mModulePackage, group);
        HashMap<String, Object> map = new HashMap<>();
        for (Map.Entry<String, ?> entry : prefs.getAll().entrySet()) {
            Object value = entry.getValue();
            if (value instanceof Set) {
                value = new HashSet<>((Set<?>) value);
            }
            map.put(entry.getKey(), value);
        }
        Bundle bundle = new Bundle();
        bundle.putSerializable("map", map);
        return bundle;
    }

    @Override
    public void updateRemotePreferences(String group, Bundle diff) {
        if (diff == null) {
            return;
        }
        SharedPreferences prefs = XposedRemoteStore.getPreferences(mModulePackage, group);
        SharedPreferences.Editor editor = prefs.edit();
        if (diff.getBoolean("clear", false)) {
            editor.clear();
        }
        Object delete = diff.getSerializable("delete");
        if (delete instanceof Set) {
            for (Object key : (Set<?>) delete) {
                if (key instanceof String) {
                    editor.remove((String) key);
                }
            }
        }
        Object put = diff.getSerializable("put");
        if (put instanceof Map) {
            for (Map.Entry<?, ?> entry : ((Map<?, ?>) put).entrySet()) {
                if (!(entry.getKey() instanceof String)) {
                    continue;
                }
                String key = (String) entry.getKey();
                Object value = entry.getValue();
                if (value == null) {
                    editor.remove(key);
                } else if (value instanceof Boolean) {
                    editor.putBoolean(key, (Boolean) value);
                } else if (value instanceof String) {
                    editor.putString(key, (String) value);
                } else if (value instanceof Integer) {
                    editor.putInt(key, (Integer) value);
                } else if (value instanceof Long) {
                    editor.putLong(key, (Long) value);
                } else if (value instanceof Float) {
                    editor.putFloat(key, (Float) value);
                } else if (value instanceof Set) {
                    Set<String> strings = new HashSet<>();
                    for (Object item : (Set<?>) value) {
                        if (item instanceof String) {
                            strings.add((String) item);
                        }
                    }
                    editor.putStringSet(key, strings);
                } else {
                    Slog.w(TAG, "updateRemotePreferences unsupported value type for key "
                            + key + ": " + value.getClass().getName());
                }
            }
        }
        // commit 同步落盘：目标应用紧接着重启时必须读到新配置
        editor.commit();
    }

    @Override
    public void deleteRemotePreferences(String group) {
        XposedRemoteStore.getPreferences(mModulePackage, group).edit().clear().commit();
    }

    @Override
    public String[] listRemoteFiles() {
        return XposedRemoteStore.listRemoteFiles(mModulePackage);
    }

    @Override
    public ParcelFileDescriptor openRemoteFile(String name) {
        try {
            return XposedRemoteStore.openRemoteFile(mModulePackage, name);
        } catch (FileNotFoundException e) {
            // AIDL 接口只声明 RemoteException，文件不存在用运行时异常报告
            throw new IllegalArgumentException(e.getMessage(), e);
        }
    }

    @Override
    public boolean deleteRemoteFile(String name) {
        return XposedRemoteStore.deleteRemoteFile(mModulePackage, name);
    }
}
