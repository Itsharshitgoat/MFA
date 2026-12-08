package ai.muse.app.util;

import android.Manifest;
import androidx.activity.ComponentActivity;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class PermissionCoordinatorTest {

    @Test
    public void grantedPermissionsInvokeCallbacksInOrder() {
        ActivityController<ComponentActivity> controller =
                Robolectric.buildActivity(ComponentActivity.class).create();
        ComponentActivity activity = controller.get();
        PermissionCoordinator coordinator = new PermissionCoordinator(activity);
        controller.start().resume();

        Shadows.shadowOf(activity.getApplication()).grantPermissions(
                Manifest.permission.CAMERA,
                Manifest.permission.RECORD_AUDIO
        );

        List<String> events = new ArrayList<>();
        coordinator.requestIfNeeded(
                new String[]{Manifest.permission.CAMERA},
                granted -> {
                    assertTrue(granted);
                    events.add("camera");
                }
        );
        coordinator.requestIfNeeded(
                new String[]{Manifest.permission.RECORD_AUDIO},
                granted -> {
                    assertTrue(granted);
                    events.add("audio");
                }
        );

        assertEquals(Arrays.asList("camera", "audio"), events);
    }
}
