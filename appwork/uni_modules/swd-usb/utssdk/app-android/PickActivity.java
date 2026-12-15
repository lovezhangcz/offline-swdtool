package uts.sdk.modules.swdUsb;

import android.content.Intent;
import android.os.Bundle;
import android.widget.Toast;

public final class PickActivity extends ImportActivity {
    @Override protected void startImport(Bundle saved) {
        if (saved != null) return;
        Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
        try {
            startActivityForResult(picker, 1);
        } catch (android.content.ActivityNotFoundException e) {
            Toast.makeText(this, "未找到系统文件选择器", Toast.LENGTH_LONG).show();
            finish();
        }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == 1 && result == RESULT_OK && data != null) receive(data.getData(), false);
        else finish();
    }
}
