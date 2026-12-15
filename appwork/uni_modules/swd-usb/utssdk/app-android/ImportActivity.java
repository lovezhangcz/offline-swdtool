package uts.sdk.modules.swdUsb;

import android.app.Activity;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.widget.Toast;
import java.io.InputStream;

/** Keep the granting Activity alive until the content stream has been consumed. */
public class ImportActivity extends Activity {
    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        startImport(saved);
    }

    protected void startImport(Bundle saved) {
        Intent intent = getIntent();
        String action = intent.getAction();
        Uri uri = null;
        if (Intent.ACTION_VIEW.equals(action)) uri = intent.getData();
        if (Intent.ACTION_SEND.equals(action)) {
            Object stream = intent.getParcelableExtra(Intent.EXTRA_STREAM);
            if (stream instanceof Uri) uri = (Uri)stream;
            if (uri == null && intent.getClipData() != null && intent.getClipData().getItemCount() > 0)
                uri = intent.getClipData().getItemAt(0).getUri();
        }
        receive(uri, true);
    }

    protected void receive(Uri uri, boolean external) {
        SwdHost host = SwdHost.HOST;
        if (!host.beginImport()) {
            Toast.makeText(this, "当前操作尚未结束，请稍后重新选择", Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        new Thread(() -> {
            try {
                if (uri == null || !"content".equals(uri.getScheme()))
                    throw new java.io.IOException("未获得文件访问权限，请先保存到手机再选择");
                String name = null;
                try (Cursor c = getContentResolver().query(uri,
                        new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
                    if (c != null && c.moveToFirst()) name = c.getString(0);
                }
                if (name == null || name.isEmpty()) name = uri.getLastPathSegment();
                Firmware firmware;
                try (InputStream input = getContentResolver().openInputStream(uri)) {
                    firmware = Firmware.read(name, input);
                }
                host.finishImport(firmware, "");
            } catch (Exception e) {
                String reason = e instanceof java.io.IOException ? e.getMessage() : null;
                host.finishImport(null, reason == null ? "无法读取文件，请先保存到手机再选择" : reason);
            }
            runOnUiThread(() -> {
                if (external) {
                    Intent launch = getPackageManager().getLaunchIntentForPackage(getPackageName());
                    if (launch != null) startActivity(launch);
                }
                finish();
            });
        }, "swd-file").start();
    }
}
