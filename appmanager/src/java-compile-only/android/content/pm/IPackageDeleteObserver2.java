package android.content.pm;

import android.content.Intent;
import android.os.Binder;
import android.os.IBinder;
import android.os.IInterface;
import android.os.RemoteException;

/**
 * Compile-only framework AIDL stub for {@link com.henry.appmanager.BinderUninstaller}.
 * Passed to javac on classpath and to R8 via --lib so it is NEVER packaged into classes.dex;
 * the real implementation is resolved from Android's bootclasspath at runtime.
 */
public interface IPackageDeleteObserver2 extends IInterface {
    void onUserActionRequired(Intent intent) throws RemoteException;
    void onPackageDeleted(String packageName, int returnCode, String msg) throws RemoteException;

    abstract class Stub extends Binder implements IPackageDeleteObserver2 {
        public Stub() { }

        @Override
        public IBinder asBinder() {
            return this;
        }
    }
}
