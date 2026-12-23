package com.henry.appmanager;

import android.content.Intent;
import android.content.pm.IPackageDeleteObserver2;
import android.content.pm.PackageManager;
import android.content.pm.VersionedPackage;
import android.os.IBinder;
import android.os.Looper;

import java.lang.reflect.Method;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * L3 direct-Binder package deletion helper, executed via {@code app_process} under
 * shell/Shizuku/root UID with MineApp's own APK as {@code CLASSPATH}.
 *
 * <p>Invokes {@code IPackageManager.deletePackageVersioned(VersionedPackage, observer, userId, flags)}
 * directly over Binder, bypassing shell CLI wrappers ({@code pm uninstall}) that some OEM ROMs
 * restrict while keeping {@code DELETE_PACKAGES} allowed on the Binder service.</p>
 *
 * <p>Usage: {@code CLASSPATH=<apk> app_process / com.henry.appmanager.BinderUninstaller <pkg> [flags=4] [userId=0]}</p>
 */
public final class BinderUninstaller {

    /** android.content.pm.PackageManager.DELETE_SYSTEM_APP = 0x00000004 */
    private static final int DEFAULT_DELETE_FLAGS = 0x00000004;
    /** android.content.pm.PackageManager.DELETE_SUCCEEDED = 1 */
    private static final int DELETE_SUCCEEDED = 1;
    private static final long TIMEOUT_SEC = 15L;

    private BinderUninstaller() { }

    public static void main(String[] args) {
        int exitCode = 4;
        try {
            if (args == null || args.length < 1 || args[0] == null || args[0].trim().isEmpty()) {
                System.out.println("BINDER_DELETE_ERR missing_pkg");
                exitCode = 4;
            } else {
                String pkg = args[0].trim();
                int flags = args.length >= 2 ? parseInt(args[1], DEFAULT_DELETE_FLAGS) : DEFAULT_DELETE_FLAGS;
                int userId = args.length >= 3 ? parseInt(args[2], 0) : 0;
                exitCode = runDelete(pkg, flags, userId);
            }
        } catch (Throwable t) {
            Throwable cause = t.getCause() != null ? t.getCause() : t;
            System.out.println("BINDER_DELETE_ERR " + cause.getClass().getName() + ": " + safeMsg(cause.getMessage()));
            exitCode = 4;
        } finally {
            try { System.out.flush(); } catch (Throwable ignored) { }
            try { System.err.flush(); } catch (Throwable ignored) { }
            // Explicitly exit so Binder IPC worker threads never keep app_process alive.
            System.exit(exitCode);
        }
    }

    private static int parseInt(String raw, int fallback) {
        try {
            return Integer.parseInt(raw.trim());
        } catch (Throwable ignored) {
            return fallback;
        }
    }

    private static String safeMsg(String s) {
        if (s == null) return "";
        return s.replace('\r', ' ').replace('\n', ' ').trim();
    }

    private static int runDelete(final String pkg, int flags, int userId) throws Exception {
        if (Looper.getMainLooper() == null) {
            Looper.prepareMainLooper();
        }

        Class<?> smClass = Class.forName("android.os.ServiceManager");
        Method getService = smClass.getMethod("getService", String.class);
        IBinder pmBinder = (IBinder) getService.invoke(null, "package");
        if (pmBinder == null) {
            System.out.println("BINDER_DELETE_ERR null_package_binder");
            return 4;
        }

        Class<?> ipmStub = Class.forName("android.content.pm.IPackageManager$Stub");
        Object ipm = ipmStub.getMethod("asInterface", IBinder.class).invoke(null, pmBinder);
        if (ipm == null) {
            System.out.println("BINDER_DELETE_ERR null_ipm");
            return 4;
        }

        final CountDownLatch latch = new CountDownLatch(1);
        final AtomicInteger codeRef = new AtomicInteger(Integer.MIN_VALUE);
        final AtomicReference<String> msgRef = new AtomicReference<String>("");
        final AtomicReference<String> kindRef = new AtomicReference<String>("timeout");

        IPackageDeleteObserver2.Stub observer = new IPackageDeleteObserver2.Stub() {
            @Override
            public void onUserActionRequired(Intent intent) {
                kindRef.set("user_action");
                msgRef.set(intent == null ? "" : safeMsg(intent.toString()));
                latch.countDown();
            }

            @Override
            public void onPackageDeleted(String packageName, int returnCode, String msg) {
                kindRef.set("deleted");
                codeRef.set(returnCode);
                msgRef.set(safeMsg(msg));
                latch.countDown();
            }
        };

        Method delVersioned = findMethod(ipm.getClass(), "deletePackageVersioned", 4);
        if (delVersioned != null) {
            VersionedPackage vp = new VersionedPackage(pkg, PackageManager.VERSION_CODE_HIGHEST);
            delVersioned.invoke(ipm, vp, observer, Integer.valueOf(userId), Integer.valueOf(flags));
        } else {
            Method delAsUser = findMethod(ipm.getClass(), "deletePackageAsUser", 5);
            if (delAsUser == null) {
                System.out.println("BINDER_DELETE_ERR method_not_found");
                return 4;
            }
            delAsUser.invoke(ipm, pkg, Integer.valueOf(PackageManager.VERSION_CODE_HIGHEST),
                    observer, Integer.valueOf(userId), Integer.valueOf(flags));
        }

        boolean finished = latch.await(TIMEOUT_SEC, TimeUnit.SECONDS);
        if (!finished) {
            System.out.println("BINDER_DELETE_TIMEOUT pkg=" + pkg);
            return 3;
        }

        String kind = kindRef.get();
        if ("user_action".equals(kind)) {
            System.out.println("BINDER_DELETE_USER_ACTION pkg=" + pkg + " intent=" + msgRef.get());
            return 2;
        }

        int rc = codeRef.get();
        if (rc == DELETE_SUCCEEDED) {
            System.out.println("BINDER_DELETE_OK code=" + rc + " pkg=" + pkg);
            return 0;
        }
        System.out.println("BINDER_DELETE_FAIL code=" + rc + " msg=" + msgRef.get() + " pkg=" + pkg);
        return 1;
    }

    private static Method findMethod(Class<?> cls, String name, int paramCount) {
        for (Method m : cls.getMethods()) {
            if (name.equals(m.getName()) && m.getParameterTypes().length == paramCount) {
                return m;
            }
        }
        return null;
    }
}
