package dev.draftmate;

import android.app.Activity;
import android.content.Intent;
import android.media.projection.MediaProjectionConfig;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Bundle;

/** Invisible screen that shows Android's own "share your screen" question. */
public final class CaptureActivity extends Activity {
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (b != null) return;
        MediaProjectionManager m = (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
        Intent i = Build.VERSION.SDK_INT >= 34 ? m.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay()) : m.createScreenCaptureIntent();
        startActivityForResult(i, 1);
    }
    @Override protected void onActivityResult(int req, int code, Intent data) {
        if (code == RESULT_OK && data != null) startForegroundService(new Intent(this, OverlayService.class).setAction(OverlayService.WATCH).putExtra("code", code).putExtra("consent", data));
        finish();
        overridePendingTransition(0, 0);
    }
}
