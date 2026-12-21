package top.niunaijun.blackbox.utils.compat;


import android.app.Activity;
import android.app.ActivityManager;
import android.app.WallpaperManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.res.TypedArray;
import android.graphics.Bitmap;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.view.WindowManager;

import black.android.app.BRActivity;
import black.com.android.internal.BRRstyleable;
import top.niunaijun.blackbox.app.BActivityThread;
import top.niunaijun.blackbox.utils.DrawableUtils;

/**
 * Created by Milk on 3/31/21.
 * * ∧＿∧
 * (`･ω･∥
 * 丶　つ０
 * しーＪ
 * 此处无Bug
 */
public class ActivityCompat {

    /** 诊断：分身里按返回键退出的定位日志，写进宿主崩溃日志文件。 */
    private static void bread(String msg) {
        try {
            Context host = top.niunaijun.blackbox.BlackBoxCore.getContext();
            if (host == null) return;
            java.io.File dir = host.getExternalFilesDir(null);
            if (dir == null) return;
            java.io.File f = new java.io.File(dir, "fenshen-crash.log");
            if (f.length() > 256 * 1024) f.delete();
            String ts = new java.text.SimpleDateFormat("HH:mm:ss.SSS", java.util.Locale.getDefault())
                    .format(new java.util.Date());
            java.io.FileWriter w = new java.io.FileWriter(f, true);
            w.write(ts + " " + msg + "\n");
            w.close();
        } catch (Throwable ignore) {
        }
    }

    public static void fix(Activity activity) {
        bread("guest activity " + activity.getClass().getName()
                + " taskRoot=" + activity.isTaskRoot()
                + " user=" + BActivityThread.getUserId());
        // 诊断：目标页顶部卡片错位，记录 guest 窗口边距/配置数值
        try {
            final android.view.View decor = activity.getWindow().getDecorView();
            decor.postDelayed(new Runnable() {
                @Override
                public void run() {
                    try {
                        android.content.res.Configuration cfg =
                                activity.getResources().getConfiguration();
                        StringBuilder sb = new StringBuilder("guest window ");
                        sb.append(activity.getClass().getSimpleName());
                        sb.append(" decor=").append(decor.getWidth()).append("x").append(decor.getHeight());
                        sb.append(" densityDpi=").append(cfg.densityDpi);
                        sb.append(" fontScale=").append(cfg.fontScale);
                        sb.append(" screenDp=").append(cfg.screenWidthDp).append("x").append(cfg.screenHeightDp);
                        sb.append(" smallestDp=").append(cfg.smallestScreenWidthDp);
                        sb.append(" targetSdk=").append(activity.getApplicationInfo().targetSdkVersion);
                        sb.append(" flags=0x").append(Integer.toHexString(
                                activity.getWindow().getAttributes().flags));
                        sb.append(" sysUiVis=0x").append(Integer.toHexString(decor.getSystemUiVisibility()));
                        sb.append(" fitsSysWin=").append(decor.getFitsSystemWindows());
                        if (Build.VERSION.SDK_INT >= 23) {
                            android.view.WindowInsets in = decor.getRootWindowInsets();
                            if (in != null) {
                                sb.append(" insets L").append(in.getSystemWindowInsetLeft())
                                        .append(" T").append(in.getSystemWindowInsetTop())
                                        .append(" R").append(in.getSystemWindowInsetRight())
                                        .append(" B").append(in.getSystemWindowInsetBottom());
                                if (Build.VERSION.SDK_INT >= 28 && in.getDisplayCutout() != null) {
                                    sb.append(" cutoutT=").append(in.getDisplayCutout().getSafeInsetTop());
                                }
                            } else {
                                sb.append(" insets=null");
                            }
                        }
                        bread(sb.toString());
                    } catch (Throwable ignore) {
                    }
                }
            }, 1000);
        } catch (Throwable ignore) {
        }
        try {
            activity.getWindow().getDecorView().setOnKeyListener(new android.view.View.OnKeyListener() {
                @Override
                public boolean onKey(android.view.View v, int keyCode, android.view.KeyEvent event) {
                    if (keyCode == android.view.KeyEvent.KEYCODE_BACK
                            && event.getAction() == android.view.KeyEvent.ACTION_DOWN) {
                        bread("guest BACK in " + activity.getClass().getName()
                                + " taskRoot=" + activity.isTaskRoot());
                    }
                    return false;
                }
            });
        } catch (Throwable ignore) {
        }
        // mContentResolver
        BRActivity.get(activity).mActivityInfo();

        // Muse 分身顶部多一条写着 Muse 的杠：主 App 没有，是分身里冒出来的标题栏。
        // 只对 Muse 包隐藏平台/支持库 ActionBar，并记日志确认杠的来源。
        try {
            if ("com.facebook.aura".equals(BActivityThread.getAppPackageName())) {
                StringBuilder ab = new StringBuilder("guest actionbar ");
                android.app.ActionBar platformBar = activity.getActionBar();
                ab.append("platform=").append(platformBar != null);
                if (platformBar != null) {
                    ab.append(" showing=").append(platformBar.isShowing());
                    platformBar.hide();
                }
                try {
                    java.lang.reflect.Method m = activity.getClass().getMethod("getSupportActionBar");
                    Object supportBar = m.invoke(activity);
                    ab.append(" support=").append(supportBar != null);
                    if (supportBar != null) {
                        supportBar.getClass().getMethod("hide").invoke(supportBar);
                    }
                } catch (Throwable ignore) {
                    ab.append(" support=none");
                }
                bread(ab.toString());
                // fix() 在 onCreate 之前跑，标题栏可能还没建出来，延迟再藏一次
                activity.getWindow().getDecorView().postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            android.app.ActionBar bar = activity.getActionBar();
                            if (bar != null && bar.isShowing()) bar.hide();
                            try {
                                java.lang.reflect.Method m2 =
                                        activity.getClass().getMethod("getSupportActionBar");
                                Object sb2 = m2.invoke(activity);
                                if (sb2 != null) {
                                    sb2.getClass().getMethod("hide").invoke(sb2);
                                }
                            } catch (Throwable ignore) {
                            }
                        } catch (Throwable ignore) {
                        }
                    }
                }, 600);
            }
        } catch (Throwable ignore) {
        }

        Context baseContext = activity.getBaseContext();
        try {
            TypedArray typedArray = activity.obtainStyledAttributes((BRRstyleable.get().Window()));
            if (typedArray != null) {
                boolean showWallpaper = typedArray.getBoolean(BRRstyleable.get().Window_windowShowWallpaper(),
                        false);
                if (showWallpaper) {
                    activity.getWindow().setBackgroundDrawable(WallpaperManager.getInstance(activity).getDrawable());
                } else {
                    // 代理 stub 主题 BTheme 的 windowBackground 是透明的，guest 自己没画满的
                    // 区域会透出底下 activity（如 Muse 顶部卡片/头像压在页面上）。
                    // 按 guest 主题的 windowBackground 恢复不透明背景，和真机一致；
                    // guest 主题本身半透明的（弹窗类）不动。
                    boolean translucent = typedArray.getBoolean(
                            BRRstyleable.get().Window_windowIsTranslucent(), false);
                    if (!translucent) {
                        TypedArray bgArray = activity.obtainStyledAttributes(new int[]{
                                android.R.attr.windowBackground,
                                android.R.attr.colorBackground});
                        try {
                            Drawable bg = bgArray.getDrawable(0);
                            if (bg != null) {
                                activity.getWindow().setBackgroundDrawable(bg);
                            } else {
                                int color = bgArray.getColor(1, android.graphics.Color.WHITE);
                                activity.getWindow().setBackgroundDrawable(
                                        new android.graphics.drawable.ColorDrawable(color));
                            }
                        } finally {
                            bgArray.recycle();
                        }
                    }
                }
                boolean fullscreen = typedArray.getBoolean(BRRstyleable.get().Window_windowFullscreen(), false);
                if (fullscreen) {
                    activity.getWindow().addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
                }
                typedArray.recycle();
            }
        } catch (Throwable e) {
            e.printStackTrace();
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            Intent intent = activity.getIntent();
            ApplicationInfo applicationInfo = baseContext.getApplicationInfo();
            PackageManager pm = activity.getPackageManager();
            if (intent != null && activity.isTaskRoot()) {
                try {
                    String label = TaskDescriptionCompat.getTaskDescriptionLabel(
                            BActivityThread.getUserId(), applicationInfo.loadLabel(pm));

                    Bitmap icon = null;
                    Drawable drawable = getActivityIcon(activity);
                    if (drawable != null) {
                        ActivityManager am = (ActivityManager) baseContext.getSystemService(Context.ACTIVITY_SERVICE);
                        int iconSize = am.getLauncherLargeIconSize();
                        icon = DrawableUtils.drawableToBitmap(drawable, iconSize, iconSize);
                    }

                    activity.setTaskDescription(new ActivityManager.TaskDescription(label, icon));
                } catch (Throwable e) {
                    e.printStackTrace();
                }
            }
        }
    }

    private static Drawable getActivityIcon(Activity activity) {
        PackageManager pm = activity.getPackageManager();
        try {
            Drawable icon = pm.getActivityIcon(activity.getComponentName());
            if (icon != null)
                return icon;
        } catch (PackageManager.NameNotFoundException ignore) {
        }

        ApplicationInfo applicationInfo = activity.getApplicationInfo();
        return applicationInfo.loadIcon(pm);
    }
}