package ai.muse.app.util;

import android.content.pm.PackageManager;
import androidx.activity.ComponentActivity;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.core.content.ContextCompat;
import java.util.ArrayList;
import java.util.List;

/**
 * Requests Android runtime permissions dynamically only when triggered by Muse features.
 */
public class PermissionCoordinator {

    public interface PermissionCallback {
        void onResult(boolean allGranted);
    }

    private final ComponentActivity activity;
    private final ActivityResultLauncher<String[]> permissionLauncher;
    private PermissionCallback pendingCallback;

    public PermissionCoordinator(ComponentActivity activity) {
        this.activity = activity;
        this.permissionLauncher = activity.registerForActivityResult(
                new ActivityResultContracts.RequestMultiplePermissions(),
                result -> {
                    boolean allGranted = true;
                    for (Boolean granted : result.values()) {
                        if (granted == null || !granted) {
                            allGranted = false;
                            break;
                        }
                    }
                    PermissionCallback cb = pendingCallback;
                    pendingCallback = null;
                    if (cb != null) {
                        cb.onResult(allGranted);
                    }
                }
        );
    }

    public boolean hasAllPermissions(String[] permissions) {
        for (String perm : permissions) {
            if (ContextCompat.checkSelfPermission(activity, perm)
                    != PackageManager.PERMISSION_GRANTED) {
                return false;
            }
        }
        return true;
    }

    public void requestIfNeeded(String[] permissions, PermissionCallback callback) {
        List<String> missing = new ArrayList<>();
        for (String perm : permissions) {
            if (ContextCompat.checkSelfPermission(activity, perm)
                    != PackageManager.PERMISSION_GRANTED) {
                missing.add(perm);
            }
        }
        if (missing.isEmpty()) {
            callback.onResult(true);
            return;
        }
        pendingCallback = callback;
        permissionLauncher.launch(missing.toArray(new String[0]));
    }
}
