package ai.muse.app.web;

import android.Manifest;
import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.net.Uri;
import android.os.Message;
import android.webkit.GeolocationPermissions;
import android.webkit.PermissionRequest;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebView;
import android.widget.Toast;
import androidx.activity.ComponentActivity;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;
import androidx.core.content.FileProvider;
import ai.muse.app.R;
import ai.muse.app.ui.OAuthPopupDialog;
import ai.muse.app.util.PermissionCoordinator;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * Handles file uploads, camera capture, runtime WebRTC/media & geolocation permissions,
 * and OAuth popup windows on demand.
 */
public class MuseWebChromeClient extends WebChromeClient {

    public interface ProgressListener {
        void onProgressChanged(int progress);
    }

    private final ComponentActivity activity;
    private final PermissionCoordinator permissionCoordinator;
    private final ProgressListener progressListener;
    private final ActivityResultLauncher<Intent> fileChooserLauncher;
    private final ActivityResultLauncher<Uri> cameraCaptureLauncher;

    private ValueCallback<Uri[]> pendingFileCallback;
    private Uri pendingCameraOutputUri;

    public MuseWebChromeClient(
            ComponentActivity activity,
            PermissionCoordinator permissionCoordinator,
            ProgressListener progressListener) {
        this.activity = activity;
        this.permissionCoordinator = permissionCoordinator;
        this.progressListener = progressListener;

        this.fileChooserLauncher = activity.registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(),
                result -> {
                    ValueCallback<Uri[]> callback = pendingFileCallback;
                    pendingFileCallback = null;
                    if (callback == null) {
                        return;
                    }
                    if (result.getResultCode() != Activity.RESULT_OK || result.getData() == null) {
                        callback.onReceiveValue(null);
                        return;
                    }
                    callback.onReceiveValue(extractSelectedUris(result.getData()));
                }
        );

        this.cameraCaptureLauncher = activity.registerForActivityResult(
                new ActivityResultContracts.TakePicture(),
                success -> {
                    ValueCallback<Uri[]> callback = pendingFileCallback;
                    Uri outputUri = pendingCameraOutputUri;
                    pendingFileCallback = null;
                    pendingCameraOutputUri = null;
                    if (callback == null) {
                        return;
                    }
                    if (Boolean.TRUE.equals(success) && outputUri != null) {
                        callback.onReceiveValue(new Uri[]{outputUri});
                    } else {
                        callback.onReceiveValue(null);
                    }
                }
        );
    }

    @Override
    public void onProgressChanged(WebView view, int newProgress) {
        super.onProgressChanged(view, newProgress);
        if (progressListener != null) {
            progressListener.onProgressChanged(newProgress);
        }
    }

    @Override
    public void onPermissionRequest(PermissionRequest request) {
        Uri origin = request.getOrigin();
        if (!MuseUrls.isMuseHost(origin)) {
            request.deny();
            return;
        }

        List<String> androidPerms = new ArrayList<>();
        List<String> requestedResources = new ArrayList<>();
        for (String res : request.getResources()) {
            if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(res)) {
                androidPerms.add(Manifest.permission.RECORD_AUDIO);
                requestedResources.add(res);
            } else if (PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(res)) {
                androidPerms.add(Manifest.permission.CAMERA);
                requestedResources.add(res);
            }
        }

        if (androidPerms.isEmpty()) {
            request.deny();
            return;
        }

        permissionCoordinator.requestIfNeeded(
                androidPerms.toArray(new String[0]),
                allGranted -> {
                    if (allGranted) {
                        request.grant(requestedResources.toArray(new String[0]));
                    } else {
                        Toast.makeText(
                                activity,
                                R.string.permission_denied_feature,
                                Toast.LENGTH_SHORT
                        ).show();
                        request.deny();
                    }
                }
        );
    }

    @Override
    public void onGeolocationPermissionsShowPrompt(
            String origin, GeolocationPermissions.Callback callback) {
        Uri uri = Uri.parse(origin);
        if (!MuseUrls.isMuseHost(uri)) {
            callback.invoke(origin, false, false);
            return;
        }
        permissionCoordinator.requestIfNeeded(
                new String[]{
                        Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION
                },
                granted -> callback.invoke(origin, granted, granted)
        );
    }

    @Override
    public boolean onCreateWindow(
            WebView view, boolean isDialog, boolean isUserGesture, Message resultMsg) {
        if (resultMsg == null) {
            return false;
        }
        OAuthPopupDialog dialog = new OAuthPopupDialog(activity, resultMsg);
        dialog.show();
        return true;
    }

    @Override
    public boolean onShowFileChooser(
            WebView webView,
            ValueCallback<Uri[]> filePathCallback,
            FileChooserParams fileChooserParams) {
        clearPendingFileCallback();
        pendingFileCallback = filePathCallback;

        String[] acceptTypes = fileChooserParams != null
                ? fileChooserParams.getAcceptTypes()
                : new String[0];
        boolean allowMultiple = fileChooserParams != null
                && fileChooserParams.getMode() == FileChooserParams.MODE_OPEN_MULTIPLE;
        boolean captureEnabled = fileChooserParams != null
                && fileChooserParams.isCaptureEnabled();

        if (captureEnabled) {
            launchCameraWithPermission();
            return true;
        }

        if (acceptsImages(acceptTypes)) {
            showImageOrFileSourceDialog(acceptTypes, allowMultiple);
            return true;
        }

        launchSystemFilePicker(acceptTypes, allowMultiple);
        return true;
    }

    public void clearPendingFileCallback() {
        if (pendingFileCallback != null) {
            pendingFileCallback.onReceiveValue(null);
            pendingFileCallback = null;
        }
    }

    private void showImageOrFileSourceDialog(String[] acceptTypes, boolean allowMultiple) {
        final boolean[] handledChoice = {false};
        CharSequence[] options = new CharSequence[]{"Choose file or photo", "Take photo"};
        new AlertDialog.Builder(activity)
                .setTitle(R.string.choose_file)
                .setItems(options, (dialog, which) -> {
                    handledChoice[0] = true;
                    if (which == 0) {
                        launchSystemFilePicker(acceptTypes, allowMultiple);
                    } else {
                        launchCameraWithPermission();
                    }
                })
                .setOnDismissListener(dialog -> {
                    if (!handledChoice[0]) {
                        clearPendingFileCallback();
                    }
                })
                .show();
    }

    private void launchCameraWithPermission() {
        permissionCoordinator.requestIfNeeded(
                new String[]{Manifest.permission.CAMERA},
                granted -> {
                    if (!granted) {
                        Toast.makeText(
                                activity,
                                R.string.permission_denied_feature,
                                Toast.LENGTH_SHORT
                        ).show();
                        clearPendingFileCallback();
                        return;
                    }
                    try {
                        Uri photoUri = createTempPhotoUri();
                        pendingCameraOutputUri = photoUri;
                        cameraCaptureLauncher.launch(photoUri);
                    } catch (Throwable ignored) {
                        clearPendingFileCallback();
                    }
                }
        );
    }

    private void launchSystemFilePicker(String[] acceptTypes, boolean allowMultiple) {
        try {
            Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, allowMultiple);

            List<String> validMimes = normalizeMimeTypes(acceptTypes);
            if (validMimes.isEmpty()) {
                intent.setType("*/*");
            } else if (validMimes.size() == 1) {
                intent.setType(validMimes.get(0));
            } else {
                intent.setType("*/*");
                intent.putExtra(Intent.EXTRA_MIME_TYPES, validMimes.toArray(new String[0]));
            }

            fileChooserLauncher.launch(
                    Intent.createChooser(intent, activity.getString(R.string.choose_file))
            );
        } catch (Throwable ignored) {
            clearPendingFileCallback();
        }
    }

    private Uri createTempPhotoUri() throws IOException {
        File dir = new File(activity.getCacheDir(), "captures");
        if (!dir.exists() && !dir.mkdirs()) {
            throw new IOException("Cannot create captures directory");
        }
        File file = File.createTempFile("muse_capture_", ".jpg", dir);
        return FileProvider.getUriForFile(
                activity,
                activity.getPackageName() + ".fileprovider",
                file
        );
    }

    private static boolean acceptsImages(String[] acceptTypes) {
        if (acceptTypes == null) {
            return false;
        }
        for (String type : acceptTypes) {
            if (type != null && (type.contains("image") || ".jpg".equalsIgnoreCase(type)
                    || ".jpeg".equalsIgnoreCase(type) || ".png".equalsIgnoreCase(type))) {
                return true;
            }
        }
        return false;
    }

    private static List<String> normalizeMimeTypes(String[] raw) {
        List<String> out = new ArrayList<>();
        if (raw == null) {
            return out;
        }
        for (String entry : raw) {
            if (entry == null) {
                continue;
            }
            for (String part : entry.split(",")) {
                String trimmed = part.trim();
                if (trimmed.contains("/") && !trimmed.isEmpty()) {
                    out.add(trimmed);
                }
            }
        }
        return out;
    }

    private static Uri[] extractSelectedUris(Intent data) {
        ClipData clipData = data.getClipData();
        if (clipData != null && clipData.getItemCount() > 0) {
            Uri[] uris = new Uri[clipData.getItemCount()];
            for (int i = 0; i < clipData.getItemCount(); i++) {
                uris[i] = clipData.getItemAt(i).getUri();
            }
            return uris;
        }
        Uri single = data.getData();
        return single != null ? new Uri[]{single} : null;
    }
}
