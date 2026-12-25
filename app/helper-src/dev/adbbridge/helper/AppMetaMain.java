package dev.adbbridge.helper;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.Looper;
import android.util.Base64;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * Lightweight target-side helper executed via `app_process` under ordinary ADB shell UID (no root).
 *
 * Commands:
 *   list                       -> APP\t<pkg>\t<isSys:0|1>\t<verCode>\t<verNameB64>\t<labelB64>\t<apkPathB64>
 *   icons <sizePx> <pkg1> ...  -> ICON\t<pkg>\t<webpB64>
 */
public final class AppMetaMain {

    private AppMetaMain() {}

    public static void main(String[] args) {
        try {
            if (args == null || args.length == 0) {
                System.exit(2);
                return;
            }
            prepareLooper();
            Context ctx = obtainSystemContext();
            if (ctx == null) {
                System.err.println("Failed to obtain system context");
                System.exit(3);
                return;
            }
            PackageManager pm = ctx.getPackageManager();
            String mode = args[0];
            if ("list".equals(mode)) {
                runList(pm);
            } else if ("icons".equals(mode)) {
                int size = 96;
                int startIdx = 1;
                if (args.length > 1) {
                    try {
                        size = Math.max(32, Math.min(192, Integer.parseInt(args[1])));
                        startIdx = 2;
                    } catch (NumberFormatException ignored) {
                        size = 96;
                        startIdx = 1;
                    }
                }
                runIcons(pm, size, args, startIdx);
            } else {
                System.exit(2);
                return;
            }
            System.out.flush();
            System.exit(0);
        } catch (Throwable t) {
            System.err.println("AppMetaMain error: " + t.getClass().getSimpleName() + ": " + t.getMessage());
            System.exit(1);
        }
    }

    private static void prepareLooper() {
        try {
            if (Looper.getMainLooper() == null) {
                Looper.prepareMainLooper();
            }
        } catch (Throwable ignored) {
            try {
                Looper.prepare();
            } catch (Throwable ignored2) {
            }
        }
    }

    private static Context obtainSystemContext() throws Exception {
        Class<?> atCls = Class.forName("android.app.ActivityThread");
        Object at = atCls.getMethod("systemMain").invoke(null);
        if (at == null) return null;
        return (Context) atCls.getMethod("getSystemContext").invoke(at);
    }

    private static void runList(PackageManager pm) {
        List<PackageInfo> packages = pm.getInstalledPackages(0);
        StringBuilder sb = new StringBuilder(16384);
        for (PackageInfo pi : packages) {
            ApplicationInfo ai = pi.applicationInfo;
            if (ai == null || pi.packageName == null || pi.packageName.isEmpty()) continue;
            boolean isSystem = (ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
            long versionCode = readVersionCode(pi);
            String versionName = pi.versionName != null ? pi.versionName : "";
            String label = "";
            try {
                CharSequence cs = pm.getApplicationLabel(ai);
                if (cs != null) label = cs.toString().trim();
            } catch (Throwable ignored) {
            }
            String apkPath = ai.sourceDir != null ? ai.sourceDir : "";
            sb.setLength(0);
            sb.append("APP\t")
                .append(pi.packageName).append('\t')
                .append(isSystem ? '1' : '0').append('\t')
                .append(versionCode).append('\t')
                .append(b64(versionName)).append('\t')
                .append(b64(label)).append('\t')
                .append(b64(apkPath));
            System.out.println(sb.toString());
        }
    }

    @SuppressWarnings("deprecation")
    private static long readVersionCode(PackageInfo pi) {
        if (Build.VERSION.SDK_INT >= 28) {
            return pi.getLongVersionCode();
        }
        return pi.versionCode;
    }

    @SuppressWarnings("deprecation")
    private static void runIcons(PackageManager pm, int sizePx, String[] args, int startIdx) {
        Bitmap.CompressFormat fmt = Build.VERSION.SDK_INT >= 30
            ? Bitmap.CompressFormat.WEBP_LOSSY
            : Bitmap.CompressFormat.WEBP;
        ByteArrayOutputStream baos = new ByteArrayOutputStream(4096);
        for (int i = startIdx; i < args.length; i++) {
            String pkg = args[i];
            if (pkg == null || pkg.isEmpty()) continue;
            Bitmap bmp = null;
            try {
                Drawable d = pm.getApplicationIcon(pkg);
                if (d == null) continue;
                bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888);
                Canvas canvas = new Canvas(bmp);
                d.setBounds(0, 0, sizePx, sizePx);
                d.draw(canvas);
                baos.reset();
                if (!bmp.compress(fmt, 85, baos)) {
                    baos.reset();
                    bmp.compress(Bitmap.CompressFormat.PNG, 90, baos);
                }
                if (baos.size() > 0) {
                    String encoded = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP);
                    System.out.println("ICON\t" + pkg + "\t" + encoded);
                }
            } catch (Throwable ignored) {
                // Skip individual broken/overlay packages without aborting batch
            } finally {
                if (bmp != null) {
                    bmp.recycle();
                }
            }
        }
    }

    private static String b64(String text) {
        if (text == null || text.isEmpty()) return "";
        return Base64.encodeToString(text.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
    }
}
