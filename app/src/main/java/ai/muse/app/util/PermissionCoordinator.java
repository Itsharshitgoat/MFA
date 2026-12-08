package ai.muse.app.util;

import android.content.pm.PackageManager;
import androidx.activity.ComponentActivity;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.core.content.ContextCompat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;

/**
 * Requests Android runtime permissions dynamically only when triggered by Muse features.
 */
public class PermissionCoordinator {

    public interface PermissionCallback {
        void onResult(boolean allGranted);
    }

    private static final class PendingRequest {
        final String[] permissions;
        final PermissionCallback callback;

        PendingRequest(String[] permissions, PermissionCallback callback) {
            this.permissions = permissions;
            this.callback = callback;
        }
    }

    private final ComponentActivity activity;
    private final ActivityResultLauncher<String[]> permissionLauncher;
    private final Queue<PendingRequest> requestQueue = new ArrayDeque<>();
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
                    dispatchNextQueued();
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
        if (pendingCallback != null) {
            requestQueue.offer(new PendingRequest(permissions, callback));
            return;
        }
        List<String> missing = findMissingPermissions(permissions);
        if (missing.isEmpty()) {
            callback.onResult(true);
            dispatchNextQueued();
            return;
        }
        pendingCallback = callback;
        permissionLauncher.launch(missing.toArray(new String[0]));
    }

    private void dispatchNextQueued() {
        while (pendingCallback == null && !requestQueue.isEmpty()) {
            PendingRequest next = requestQueue.poll();
            if (next == null) {
                break;
            }
            List<String> missing = findMissingPermissions(next.permissions);
            if (missing.isEmpty()) {
                next.callback.onResult(true);
            } else {
                pendingCallback = next.callback;
                permissionLauncher.launch(missing.toArray(new String[0]));
            }
        }
    }

    private List<String> findMissingPermissions(String[] permissions) {
        List<String> missing = new ArrayList<>();
        for (String perm : permissions) {
            if (ContextCompat.checkSelfPermission(activity, perm)
                    != PackageManager.PERMISSION_GRANTED) {
                missing.add(perm);
            }
        }
        return missing;
    }
}
