package top.niunaijun.blackbox.xposed;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.ParcelFileDescriptor;

import java.io.File;
import java.io.FileNotFoundException;

import top.niunaijun.blackbox.BlackBoxCore;

/**
 * libxposed 远端配置/文件的统一存储，模块界面一侧（XposedServiceImpl）与被 Hook
 * 进程一侧（XposedInterfaceImpl）共用，避免两边命名规则漂移导致配置对不上。
 * <p>
 * 存储落在宿主私有目录：虚拟进程都是宿主进程，BlackBoxCore.getContext() 在每个
 * 进程里都是宿主 Application 的 base context，IO 重定向只改虚拟包名路径、不碰宿主
 * 目录，所以界面进程写入的文件，被 Hook 的目标进程下次启动能读到同一份。
 */
public final class XposedRemoteStore {

    private XposedRemoteStore() {
    }

    public static String sanitizeName(String group) {
        return group == null || group.isEmpty() ? "default" : group.replaceAll("[^a-zA-Z0-9_.-]", "_");
    }

    public static String preferencesName(String modulePackage, String group) {
        return "xposed_remote_" + modulePackage + "_" + sanitizeName(group);
    }

    public static SharedPreferences getPreferences(String modulePackage, String group) {
        return BlackBoxCore.getContext()
                .getSharedPreferences(preferencesName(modulePackage, group), Context.MODE_PRIVATE);
    }

    public static File remoteDir(String modulePackage) {
        return new File(BlackBoxCore.getContext().getApplicationInfo().dataDir,
                "xposed_remote/" + modulePackage);
    }

    public static boolean isValidFileName(String name) {
        return name != null && !name.isEmpty() && !name.contains("/") && !name.contains("\\")
                && !".".equals(name) && !"..".equals(name);
    }

    public static String[] listRemoteFiles(String modulePackage) {
        String[] files = remoteDir(modulePackage).list();
        return files != null ? files : new String[0];
    }

    public static ParcelFileDescriptor openRemoteFile(String modulePackage, String name)
            throws FileNotFoundException {
        if (!isValidFileName(name)) {
            throw new FileNotFoundException("Illegal remote file name: " + name);
        }
        File file = new File(remoteDir(modulePackage), name);
        if (!file.isFile()) {
            throw new FileNotFoundException("Remote file not found: " + name);
        }
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    public static boolean deleteRemoteFile(String modulePackage, String name) {
        if (!isValidFileName(name)) {
            return false;
        }
        File file = new File(remoteDir(modulePackage), name);
        return file.isFile() && file.delete();
    }
}
